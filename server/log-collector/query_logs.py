#!/usr/bin/env python3
"""
StarSign 诊断日志 CLI 查询工具（面向 Agent / SSH 快速排查）。

常用示例：
  python3 query_logs.py devices
  python3 query_logs.py crashes --limit 10
  python3 query_logs.py crash-detail <crash_id>
  python3 query_logs.py events --category sign --since 24h --limit 50
  python3 query_logs.py events --category fetch --device 王*明 --grep error
  python3 query_logs.py trace <trace_id>
  python3 query_logs.py tail --lines 40
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import sqlite3
import sys
import time
from pathlib import Path
from typing import Any

DEFAULT_DATA_DIR = Path(os.environ.get("LOG_DATA_DIR", "/var/lib/starsign-logs"))
TZ_CN = dt.timezone(dt.timedelta(hours=8))


def parse_since_ms(expr: str | None) -> int | None:
    if not expr:
        return None
    m = re.fullmatch(r"(\d+)\s*([smhd])", expr.strip().lower())
    if not m:
        raise ValueError(f"Unsupported --since format: {expr} (use e.g. 30m, 6h, 7d)")
    amount = int(m.group(1))
    unit = m.group(2)
    seconds = amount * {"s": 1, "m": 60, "h": 3600, "d": 86400}[unit]
    return int((time.time() - seconds) * 1000)


def format_ts(ts_ms: int) -> str:
    return dt.datetime.fromtimestamp(ts_ms / 1000.0, tz=TZ_CN).strftime("%Y-%m-%d %H:%M:%S")


def open_db(data_dir: Path) -> sqlite3.Connection:
    db_path = data_dir / "index.db"
    if not db_path.exists():
        sys.stderr.write(f"Database not found: {db_path}\n")
        sys.exit(1)
    conn = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    conn.row_factory = sqlite3.Row
    return conn


def cmd_devices(conn: sqlite3.Connection, as_json: bool) -> None:
    rows = conn.execute(
        """
        SELECT d.*,
               (SELECT COUNT(*) FROM crashes c WHERE c.install_id = d.install_id) AS crash_count,
               (SELECT COUNT(*) FROM events e WHERE e.install_id = d.install_id AND e.category = 'sign') AS sign_events,
               (SELECT COUNT(*) FROM events e WHERE e.install_id = d.install_id AND e.category = 'error') AS error_events
        FROM devices d
        ORDER BY d.last_seen_ts DESC
        """
    ).fetchall()
    items = [dict(r) for r in rows]
    if as_json:
        print(json.dumps(items, ensure_ascii=False, indent=2))
        return
    if not items:
        print("(no devices yet)")
        return
    for d in items:
        emu = "EMULATOR" if d["is_emulator"] else "REAL"
        print(
            f"{d['device_label']} [{d['install_id'][:8]}] | {d['manufacturer']} {d['model']} "
            f"| Android {d['android_release']}(API {d['sdk_int']}) | {emu} | v{d['app_version']} "
            f"| last={format_ts(d['last_seen_ts'])} | crashes={d['crash_count']} errors={d['error_events']} sign={d['sign_events']}"
        )


def cmd_crashes(conn: sqlite3.Connection, args: argparse.Namespace) -> None:
    clauses: list[str] = []
    params: list[Any] = []
    if args.device:
        clauses.append("(device_label LIKE ? OR install_id LIKE ?)")
        params.extend([f"%{args.device}%", f"%{args.device}%"])
    since_ms = parse_since_ms(args.since)
    if since_ms is not None:
        clauses.append("ts_ms >= ?")
        params.append(since_ms)
    where = ("WHERE " + " AND ".join(clauses)) if clauses else ""
    rows = conn.execute(
        f"SELECT * FROM crashes {where} ORDER BY ts_ms DESC LIMIT ?",
        [*params, args.limit],
    ).fetchall()
    items = [dict(r) for r in rows]
    if args.json:
        print(json.dumps(items, ensure_ascii=False, indent=2))
        return
    if not items:
        print("(no crashes matched)")
        return
    for c in items:
        print(
            f"{c['time_str']} | id={c['crash_id']} | {c['device_label']} [{c['install_id'][:8]}] "
            f"| v{c['app_version']} | {c['crash_type']} | {c['exception_summary']}\n"
            f"  report: {c['report_path']}"
        )


def cmd_crash_detail(conn: sqlite3.Connection, crash_id: str) -> None:
    row = conn.execute("SELECT report_path FROM crashes WHERE crash_id = ? OR crash_id LIKE ?", (crash_id, f"{crash_id}%")).fetchone()
    if not row:
        sys.stderr.write(f"Crash not found: {crash_id}\n")
        sys.exit(1)
    p = Path(row["report_path"])
    if not p.exists():
        sys.stderr.write(f"Crash report file missing: {p}\n")
        sys.exit(1)
    print(p.read_text(encoding="utf-8"))


def print_events(rows: list[sqlite3.Row], as_json: bool) -> None:
    items = [dict(r) for r in rows]
    if as_json:
        print(json.dumps(items, ensure_ascii=False, indent=2))
        return
    if not items:
        print("(no events matched)")
        return
    for e in items:
        extra = "" if not e["data_json"] or e["data_json"] == "{}" else f" | {e['data_json']}"
        trace_part = f" trace={e['trace_id']}" if e["trace_id"] else ""
        acct_part = f" acct={e['account']}" if e["account"] else ""
        print(
            f"{e['time_str']} [{e['level']}] [{e['device_label']}] "
            f"[{e['category']}/{e['sub_category']}]{trace_part}{acct_part} {e['message']}{extra}"
        )


def cmd_events(conn: sqlite3.Connection, args: argparse.Namespace) -> None:
    clauses: list[str] = []
    params: list[Any] = []
    if args.category:
        clauses.append("category = ?")
        params.append(args.category.lower())
    if args.sub:
        clauses.append("sub_category LIKE ?")
        params.append(f"%{args.sub}%")
    if args.level:
        clauses.append("level = ?")
        params.append(args.level.upper())
    if args.device:
        clauses.append("(device_label LIKE ? OR install_id LIKE ?)")
        params.extend([f"%{args.device}%", f"%{args.device}%"])
    if args.trace:
        clauses.append("trace_id = ?")
        params.append(args.trace)
    if args.grep:
        clauses.append("(message LIKE ? OR data_json LIKE ?)")
        params.extend([f"%{args.grep}%", f"%{args.grep}%"])
    since_ms = parse_since_ms(args.since)
    if since_ms is not None:
        clauses.append("ts_ms >= ?")
        params.append(since_ms)
    where = ("WHERE " + " AND ".join(clauses)) if clauses else ""
    rows = conn.execute(
        f"SELECT * FROM events {where} ORDER BY ts_ms DESC LIMIT ?",
        [*params, args.limit],
    ).fetchall()
    if not args.newest_first:
        rows = list(reversed(rows))
    print_events(rows, args.json)


def cmd_trace(conn: sqlite3.Connection, trace_id: str, as_json: bool) -> None:
    rows = conn.execute(
        "SELECT * FROM events WHERE trace_id = ? ORDER BY ts_ms ASC, id ASC",
        (trace_id,),
    ).fetchall()
    print_events(rows, as_json)


def cmd_tail(conn: sqlite3.Connection, args: argparse.Namespace) -> None:
    clauses: list[str] = []
    params: list[Any] = []
    if args.device:
        clauses.append("(device_label LIKE ? OR install_id LIKE ?)")
        params.extend([f"%{args.device}%", f"%{args.device}%"])
    if not args.include_http:
        clauses.append("category != 'http'")
    where = ("WHERE " + " AND ".join(clauses)) if clauses else ""
    rows = conn.execute(
        f"SELECT * FROM events {where} ORDER BY ts_ms DESC, id DESC LIMIT ?",
        [*params, args.lines],
    ).fetchall()
    print_events(list(reversed(rows)), args.json)


def main() -> None:
    parser = argparse.ArgumentParser(description="StarSign diagnostic log CLI query tool")
    parser.add_argument("--data-dir", type=Path, default=DEFAULT_DATA_DIR)
    parser.add_argument("--json", action="store_true", help="Output JSON")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("devices", help="List known devices")

    p_crashes = sub.add_parser("crashes", help="List recent crashes")
    p_crashes.add_argument("--device")
    p_crashes.add_argument("--since")
    p_crashes.add_argument("--limit", type=int, default=20)

    p_cd = sub.add_parser("crash-detail", help="Print full crash report")
    p_cd.add_argument("crash_id")

    p_events = sub.add_parser("events", help="Query events by filters")
    p_events.add_argument("--category", choices=["crash", "error", "sign", "fetch", "http", "lifecycle", "route_ua", "other"])
    p_events.add_argument("--sub")
    p_events.add_argument("--level")
    p_events.add_argument("--device")
    p_events.add_argument("--trace")
    p_events.add_argument("--grep")
    p_events.add_argument("--since")
    p_events.add_argument("--limit", type=int, default=100)
    p_events.add_argument("--newest-first", action="store_true")

    p_trace = sub.add_parser("trace", help="Show full event timeline for a traceId")
    p_trace.add_argument("trace_id")

    p_tail = sub.add_parser("tail", help="Show latest events across devices")
    p_tail.add_argument("--device")
    p_tail.add_argument("--lines", type=int, default=50)
    p_tail.add_argument("--include-http", action="store_true")

    args = parser.parse_args()
    conn = open_db(args.data_dir)
    try:
        if args.cmd == "devices":
            cmd_devices(conn, args.json)
        elif args.cmd == "crashes":
            cmd_crashes(conn, args)
        elif args.cmd == "crash-detail":
            cmd_crash_detail(conn, args.crash_id)
        elif args.cmd == "events":
            cmd_events(conn, args)
        elif args.cmd == "trace":
            cmd_trace(conn, args.trace_id, args.json)
        elif args.cmd == "tail":
            cmd_tail(conn, args)
    finally:
        conn.close()


if __name__ == "__main__":
    main()
