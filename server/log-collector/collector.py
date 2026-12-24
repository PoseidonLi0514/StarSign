#!/usr/bin/env python3
"""
StarSign 诊断日志接收服务端（零第三方依赖，Python 3.10+ 标准库）。

功能：
- 原生 HTTPS（TLSv1.2+，支持自签 IP 证书）监听指定端口
- X-Upload-Token 鉴权 + 每 IP 限流 + 防 Gzip 炸弹体积校验
- 按 日期 / 设备标识 / 日志大类 自动归档（JSONL + 可读文本 + 独立崩溃报告）
- SQLite 索引（供 CLI / Agent 快速检索）与按 batchId 幂等去重
- 自动清理超期/超容历史目录
"""

from __future__ import annotations

import collections
import datetime as dt
import gzip
import hmac
import io
import json
import os
import re
import shutil
import signal
import sqlite3
import ssl
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

# ====================== 配置项（全部通过环境变量注入） ======================

BIND_HOST = os.environ.get("LOG_BIND_HOST", "0.0.0.0")
BIND_PORT = int(os.environ.get("LOG_BIND_PORT", "52235"))
UPLOAD_TOKEN = os.environ.get("LOG_UPLOAD_TOKEN", "").strip()
TLS_CERT_PATH = os.environ.get("LOG_TLS_CERT", "/etc/starsign-log-collector/server.crt")
TLS_KEY_PATH = os.environ.get("LOG_TLS_KEY", "/etc/starsign-log-collector/server.key")
DATA_DIR = Path(os.environ.get("LOG_DATA_DIR", "/var/lib/starsign-logs"))

MAX_COMPRESSED_BYTES = int(os.environ.get("LOG_MAX_COMPRESSED_BYTES", str(2 * 1024 * 1024)))
MAX_DECOMPRESSED_BYTES = int(os.environ.get("LOG_MAX_DECOMPRESSED_BYTES", str(8 * 1024 * 1024)))
RATE_LIMIT_PER_MIN = int(os.environ.get("LOG_RATE_LIMIT_PER_MIN", "120"))
RETENTION_DAYS = int(os.environ.get("LOG_RETENTION_DAYS", "30"))
MAX_STORAGE_BYTES = int(os.environ.get("LOG_MAX_STORAGE_BYTES", str(2 * 1024 * 1024 * 1024)))

ALLOWED_CATEGORIES = {"crash", "error", "sign", "fetch", "http", "lifecycle", "route_ua", "other"}
READABLE_CATEGORIES = {"sign", "fetch", "error", "lifecycle", "route_ua"}
TZ_CN = dt.timezone(dt.timedelta(hours=8))

SAFE_NAME_RE = re.compile(r"[^\w\-\.\u4e00-\u9fff\*]+")


def now_cn() -> dt.datetime:
    return dt.datetime.now(TZ_CN)


def sanitize_segment(raw: str, fallback: str = "unknown", max_len: int = 48) -> str:
    cleaned = SAFE_NAME_RE.sub("_", (raw or "").strip()).strip("._-")
    if not cleaned:
        cleaned = fallback
    return cleaned[:max_len]


def format_ts_ms(ts_ms: int | float | None) -> str:
    if not ts_ms:
        return now_cn().strftime("%Y-%m-%d %H:%M:%S.%f")[:-3]
    try:
        d = dt.datetime.fromtimestamp(float(ts_ms) / 1000.0, tz=TZ_CN)
        return d.strftime("%Y-%m-%d %H:%M:%S.%f")[:-3]
    except Exception:
        return now_cn().strftime("%Y-%m-%d %H:%M:%S.%f")[:-3]


def date_folder_from_ts_ms(ts_ms: int | float | None) -> str:
    if not ts_ms:
        return now_cn().strftime("%Y-%m-%d")
    try:
        return dt.datetime.fromtimestamp(float(ts_ms) / 1000.0, tz=TZ_CN).strftime("%Y-%m-%d")
    except Exception:
        return now_cn().strftime("%Y-%m-%d")


class RateLimiter:
    def __init__(self, limit_per_minute: int) -> None:
        self._limit = max(1, limit_per_minute)
        self._lock = threading.Lock()
        self._hits: dict[str, collections.deque[float]] = collections.defaultdict(collections.deque)

    def allow(self, client_ip: str) -> bool:
        now = time.monotonic()
        cutoff = now - 60.0
        with self._lock:
            q = self._hits[client_ip]
            while q and q[0] < cutoff:
                q.popleft()
            if len(q) >= self._limit:
                return False
            q.append(now)
            return True


class LogStorage:
    def __init__(self, base_dir: Path) -> None:
        self.base_dir = base_dir
        self.by_date_dir = base_dir / "by-date"
        self.db_path = base_dir / "index.db"
        self._lock = threading.Lock()
        self._last_cleanup = 0.0

        self.by_date_dir.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(str(self.db_path), check_same_thread=False)
        self._conn.execute("PRAGMA journal_mode=WAL;")
        self._conn.execute("PRAGMA synchronous=NORMAL;")
        self._init_schema()

    def _init_schema(self) -> None:
        with self._lock:
            self._conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS devices (
                    install_id TEXT PRIMARY KEY,
                    device_label TEXT NOT NULL,
                    device_alias TEXT NOT NULL,
                    fallback_name TEXT NOT NULL,
                    manufacturer TEXT NOT NULL,
                    brand TEXT NOT NULL,
                    model TEXT NOT NULL,
                    android_release TEXT NOT NULL,
                    sdk_int INTEGER NOT NULL,
                    abis TEXT NOT NULL,
                    is_emulator INTEGER NOT NULL,
                    app_version TEXT NOT NULL,
                    first_seen_ts INTEGER NOT NULL,
                    last_seen_ts INTEGER NOT NULL,
                    env_json TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS batches (
                    batch_id TEXT PRIMARY KEY,
                    install_id TEXT NOT NULL,
                    received_ts INTEGER NOT NULL,
                    event_count INTEGER NOT NULL
                );

                CREATE TABLE IF NOT EXISTS events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts_ms INTEGER NOT NULL,
                    time_str TEXT NOT NULL,
                    date_str TEXT NOT NULL,
                    install_id TEXT NOT NULL,
                    device_label TEXT NOT NULL,
                    session_id TEXT NOT NULL,
                    trace_id TEXT NOT NULL,
                    level TEXT NOT NULL,
                    category TEXT NOT NULL,
                    sub_category TEXT NOT NULL,
                    account TEXT NOT NULL,
                    message TEXT NOT NULL,
                    data_json TEXT NOT NULL
                );

                CREATE INDEX IF NOT EXISTS idx_events_ts ON events(ts_ms DESC);
                CREATE INDEX IF NOT EXISTS idx_events_cat_ts ON events(category, ts_ms DESC);
                CREATE INDEX IF NOT EXISTS idx_events_device_ts ON events(install_id, ts_ms DESC);
                CREATE INDEX IF NOT EXISTS idx_events_trace ON events(trace_id);

                CREATE TABLE IF NOT EXISTS crashes (
                    crash_id TEXT PRIMARY KEY,
                    ts_ms INTEGER NOT NULL,
                    time_str TEXT NOT NULL,
                    date_str TEXT NOT NULL,
                    install_id TEXT NOT NULL,
                    device_label TEXT NOT NULL,
                    app_version TEXT NOT NULL,
                    crash_type TEXT NOT NULL,
                    thread_name TEXT NOT NULL,
                    exception_summary TEXT NOT NULL,
                    report_path TEXT NOT NULL
                );

                CREATE INDEX IF NOT EXISTS idx_crashes_ts ON crashes(ts_ms DESC);
                """
            )
            self._conn.commit()

    def _resolve_device_meta(self, device: dict[str, Any]) -> dict[str, Any]:
        install_id = sanitize_segment(str(device.get("installId") or ""), fallback="unknown", max_len=40)
        alias = str(device.get("deviceAlias") or "").strip()
        fallback_name = str(device.get("fallbackAccountName") or "").strip()
        model = str(device.get("model") or "unknown").strip()
        sdk_int = int(device.get("sdkInt") or 0)
        android_release = str(device.get("androidRelease") or "").strip()
        primary_label = alias or fallback_name or f"{model}_API{sdk_int}"
        safe_label = sanitize_segment(primary_label, fallback=f"{model}_API{sdk_int}", max_len=32)
        short_id = install_id[:8]
        folder_name = f"{safe_label}__API{sdk_int}__{short_id}"
        return {
            "install_id": install_id,
            "device_label": primary_label,
            "device_alias": alias,
            "fallback_name": fallback_name,
            "manufacturer": str(device.get("manufacturer") or ""),
            "brand": str(device.get("brand") or ""),
            "model": model,
            "android_release": android_release,
            "sdk_int": sdk_int,
            "abis": ",".join(device.get("supportedAbis") or []) if isinstance(device.get("supportedAbis"), list) else str(device.get("supportedAbis") or ""),
            "is_emulator": 1 if device.get("isLikelyEmulator") else 0,
            "app_version": str(device.get("appVersion") or ""),
            "folder_name": folder_name,
            "raw_device": device,
        }

    def _upsert_device_locked(self, meta: dict[str, Any], now_ms: int) -> None:
        env_json = json.dumps(meta["raw_device"], ensure_ascii=False)
        self._conn.execute(
            """
            INSERT INTO devices (
                install_id, device_label, device_alias, fallback_name,
                manufacturer, brand, model, android_release, sdk_int,
                abis, is_emulator, app_version, first_seen_ts, last_seen_ts, env_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(install_id) DO UPDATE SET
                device_label=excluded.device_label,
                device_alias=excluded.device_alias,
                fallback_name=excluded.fallback_name,
                manufacturer=excluded.manufacturer,
                brand=excluded.brand,
                model=excluded.model,
                android_release=excluded.android_release,
                sdk_int=excluded.sdk_int,
                abis=excluded.abis,
                is_emulator=excluded.is_emulator,
                app_version=excluded.app_version,
                last_seen_ts=excluded.last_seen_ts,
                env_json=excluded.env_json
            """,
            (
                meta["install_id"],
                meta["device_label"],
                meta["device_alias"],
                meta["fallback_name"],
                meta["manufacturer"],
                meta["brand"],
                meta["model"],
                meta["android_release"],
                meta["sdk_int"],
                meta["abis"],
                meta["is_emulator"],
                meta["app_version"],
                now_ms,
                now_ms,
                env_json,
            ),
        )

    def _ensure_device_dir(self, date_str: str, folder_name: str, raw_device: dict[str, Any]) -> Path:
        device_dir = self.by_date_dir / date_str / folder_name
        device_dir.mkdir(parents=True, exist_ok=True)
        env_file = device_dir / "device_env.json"
        env_file.write_text(json.dumps(raw_device, ensure_ascii=False, indent=2), encoding="utf-8")
        return device_dir

    def _format_readable_line(self, ev: dict[str, Any]) -> str:
        parts = [
            ev["time_str"],
            f"[{ev['level']}]",
            f"[{ev['category']}/{ev['sub_category']}]",
        ]
        if ev["trace_id"]:
            parts.append(f"trace={ev['trace_id']}")
        if ev["account"]:
            parts.append(f"acct={ev['account']}")
        parts.append(ev["message"])
        if ev["data_json"] and ev["data_json"] != "{}":
            parts.append(f"| data={ev['data_json']}")
        return " ".join(parts)

    def ingest_batch(self, payload: dict[str, Any], client_ip: str) -> dict[str, Any]:
        batch_id = sanitize_segment(str(payload.get("batchId") or ""), fallback=f"b_{int(time.time()*1000)}", max_len=64)
        device = payload.get("device") if isinstance(payload.get("device"), dict) else {}
        events = payload.get("events") if isinstance(payload.get("events"), list) else []
        meta = self._resolve_device_meta(device)
        now_ms = int(time.time() * 1000)

        with self._lock:
            existing = self._conn.execute("SELECT event_count FROM batches WHERE batch_id = ?", (batch_id,)).fetchone()
            if existing is not None:
                return {"accepted": True, "duplicate": True, "batchId": batch_id, "count": existing[0]}

            self._upsert_device_locked(meta, now_ms)
            device_dirs_cache: dict[str, Path] = {}
            rows_to_insert: list[tuple[Any, ...]] = []

            for raw_ev in events:
                if not isinstance(raw_ev, dict):
                    continue
                ts_ms = int(raw_ev.get("ts") or now_ms)
                time_str = str(raw_ev.get("time") or format_ts_ms(ts_ms))
                date_str = date_folder_from_ts_ms(ts_ms)
                category = str(raw_ev.get("category") or "other").strip().lower()
                if category not in ALLOWED_CATEGORIES:
                    category = "other"
                sub_category = sanitize_segment(str(raw_ev.get("subCategory") or category), fallback=category, max_len=48)
                level = str(raw_ev.get("level") or "INFO").strip().upper()[:12]
                session_id = str(raw_ev.get("sessionId") or "")[:64]
                trace_id = str(raw_ev.get("traceId") or "")[:64]
                account = str(raw_ev.get("account") or "")[:80]
                message = str(raw_ev.get("message") or "")[:2000]
                data_obj = raw_ev.get("data")
                data_json = json.dumps(data_obj, ensure_ascii=False, separators=(",", ":")) if data_obj is not None else "{}"
                if len(data_json) > 16384:
                    data_json = data_json[:16384] + "...<truncated>"

                ev_norm = {
                    "ts_ms": ts_ms,
                    "time_str": time_str,
                    "date_str": date_str,
                    "install_id": meta["install_id"],
                    "device_label": meta["device_label"],
                    "session_id": session_id,
                    "trace_id": trace_id,
                    "level": level,
                    "category": category,
                    "sub_category": sub_category,
                    "account": account,
                    "message": message,
                    "data_json": data_json,
                }
                rows_to_insert.append(
                    (
                        ts_ms,
                        time_str,
                        date_str,
                        meta["install_id"],
                        meta["device_label"],
                        session_id,
                        trace_id,
                        level,
                        category,
                        sub_category,
                        account,
                        message,
                        data_json,
                    )
                )

                device_dir = device_dirs_cache.get(date_str)
                if device_dir is None:
                    device_dir = self._ensure_device_dir(date_str, meta["folder_name"], {**meta["raw_device"], "_lastClientIp": client_ip})
                    device_dirs_cache[date_str] = device_dir

                cat_dir = device_dir / category
                cat_dir.mkdir(parents=True, exist_ok=True)
                record_line = json.dumps(
                    {
                        "ts": ts_ms,
                        "time": time_str,
                        "level": level,
                        "category": category,
                        "subCategory": sub_category,
                        "sessionId": session_id,
                        "traceId": trace_id,
                        "account": account,
                        "message": message,
                        "data": data_obj,
                    },
                    ensure_ascii=False,
                    separators=(",", ":"),
                )
                with (cat_dir / f"{category}.jsonl").open("a", encoding="utf-8") as f:
                    f.write(record_line + "\n")

                readable = self._format_readable_line(ev_norm)
                if category in READABLE_CATEGORIES or level in ("WARN", "ERROR", "FATAL"):
                    with (cat_dir / f"{category}_readable.log").open("a", encoding="utf-8") as f:
                        f.write(readable + "\n")
                if category != "http" or level in ("WARN", "ERROR", "FATAL"):
                    with (device_dir / "summary.log").open("a", encoding="utf-8") as f:
                        f.write(readable + "\n")

            self._conn.executemany(
                """
                INSERT INTO events (
                    ts_ms, time_str, date_str, install_id, device_label,
                    session_id, trace_id, level, category, sub_category,
                    account, message, data_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                rows_to_insert,
            )
            self._conn.execute(
                "INSERT INTO batches (batch_id, install_id, received_ts, event_count) VALUES (?, ?, ?, ?)",
                (batch_id, meta["install_id"], now_ms, len(rows_to_insert)),
            )
            self._conn.commit()
            self._maybe_cleanup_locked()

        return {"accepted": True, "duplicate": False, "batchId": batch_id, "count": len(rows_to_insert)}

    def ingest_crash(self, payload: dict[str, Any], client_ip: str) -> dict[str, Any]:
        crash_id = sanitize_segment(str(payload.get("crashId") or ""), fallback=f"crash_{int(time.time()*1000)}", max_len=64)
        ts_ms = int(payload.get("ts") or int(time.time() * 1000))
        time_str = str(payload.get("time") or format_ts_ms(ts_ms))
        date_str = date_folder_from_ts_ms(ts_ms)
        device = payload.get("device") if isinstance(payload.get("device"), dict) else {}
        meta = self._resolve_device_meta(device)
        crash_type = str(payload.get("crashType") or "uncaught_exception")[:64]
        thread_name = str(payload.get("threadName") or "unknown")[:64]
        account = str(payload.get("account") or "")[:80]
        summary = str(payload.get("exceptionSummary") or "")[:500]
        stacktrace = str(payload.get("stacktrace") or "")
        memory_info = payload.get("memoryInfo") if isinstance(payload.get("memoryInfo"), dict) else {}
        breadcrumbs = payload.get("breadcrumbs") if isinstance(payload.get("breadcrumbs"), list) else []
        now_ms = int(time.time() * 1000)

        with self._lock:
            existing = self._conn.execute("SELECT report_path FROM crashes WHERE crash_id = ?", (crash_id,)).fetchone()
            if existing is not None:
                return {"accepted": True, "duplicate": True, "crashId": crash_id}

            self._upsert_device_locked(meta, now_ms)
            device_dir = self._ensure_device_dir(date_str, meta["folder_name"], {**meta["raw_device"], "_lastClientIp": client_ip})
            crash_dir = device_dir / "crash"
            crash_dir.mkdir(parents=True, exist_ok=True)

            file_stem = f"{dt.datetime.fromtimestamp(ts_ms/1000.0, tz=TZ_CN).strftime('%H%M%S')}_{crash_id}"
            json_path = crash_dir / f"{file_stem}.json"
            txt_path = crash_dir / f"{file_stem}.txt"

            json_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")

            report_lines = [
                f"=== StarSign Crash Report ({crash_id}) ===",
                f"Time       : {time_str}",
                f"Type       : {crash_type}",
                f"Device     : {meta['device_label']} | {meta['manufacturer']} {meta['model']} | Android {meta['android_release']} (API {meta['sdk_int']})",
                f"Emulator   : {bool(meta['is_emulator'])} | ABIs={meta['abis']}",
                f"AppVersion : {meta['app_version']}",
                f"InstallId  : {meta['install_id']}",
                f"Account    : {account or '<none>'}",
                f"Thread     : {thread_name}",
                f"Memory     : {json.dumps(memory_info, ensure_ascii=False)}",
                f"Summary    : {summary}",
                "",
                "--- Stacktrace ---",
                stacktrace.rstrip(),
                "",
                f"--- Recent Breadcrumbs ({len(breadcrumbs)}) ---",
            ]
            for item in breadcrumbs:
                if isinstance(item, str):
                    report_lines.append(item)
                else:
                    report_lines.append(json.dumps(item, ensure_ascii=False))
            txt_path.write_text("\n".join(report_lines) + "\n", encoding="utf-8")

            summary_line = f"{time_str} [FATAL] [crash/{crash_type}] acct={account or '<none>'} {summary} -> {txt_path.name}"
            with (device_dir / "summary.log").open("a", encoding="utf-8") as f:
                f.write(summary_line + "\n")

            self._conn.execute(
                """
                INSERT INTO crashes (
                    crash_id, ts_ms, time_str, date_str, install_id, device_label,
                    app_version, crash_type, thread_name, exception_summary, report_path
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    crash_id,
                    ts_ms,
                    time_str,
                    date_str,
                    meta["install_id"],
                    meta["device_label"],
                    meta["app_version"],
                    crash_type,
                    thread_name,
                    summary,
                    str(txt_path),
                ),
            )
            self._conn.execute(
                """
                INSERT INTO events (
                    ts_ms, time_str, date_str, install_id, device_label,
                    session_id, trace_id, level, category, sub_category,
                    account, message, data_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'FATAL', 'crash', ?, ?, ?, ?)
                """,
                (
                    ts_ms,
                    time_str,
                    date_str,
                    meta["install_id"],
                    meta["device_label"],
                    str(payload.get("sessionId") or "")[:64],
                    crash_id,
                    sanitize_segment(crash_type, fallback="uncaught", max_len=48),
                    account,
                    summary or "Unhandled crash",
                    json.dumps({"reportPath": str(txt_path), "thread": thread_name}, ensure_ascii=False),
                ),
            )
            self._conn.commit()
            self._maybe_cleanup_locked()

        return {"accepted": True, "duplicate": False, "crashId": crash_id}

    def ingest_snapshot(self, payload: dict[str, Any], client_ip: str) -> dict[str, Any]:
        snapshot_id = sanitize_segment(str(payload.get("snapshotId") or ""), fallback=f"snap_{int(time.time()*1000)}", max_len=64)
        snapshot_type = sanitize_segment(str(payload.get("snapshotType") or "debug"), fallback="debug", max_len=32)
        ts_ms = int(payload.get("ts") or int(time.time() * 1000))
        date_str = date_folder_from_ts_ms(ts_ms)
        device = payload.get("device") if isinstance(payload.get("device"), dict) else {}
        meta = self._resolve_device_meta(device)
        content = str(payload.get("content") or "")
        now_ms = int(time.time() * 1000)

        with self._lock:
            self._upsert_device_locked(meta, now_ms)
            device_dir = self._ensure_device_dir(date_str, meta["folder_name"], {**meta["raw_device"], "_lastClientIp": client_ip})
            snap_dir = device_dir / "snapshots"
            snap_dir.mkdir(parents=True, exist_ok=True)
            file_name = f"{dt.datetime.fromtimestamp(ts_ms/1000.0, tz=TZ_CN).strftime('%H%M%S')}_{snapshot_type}_{snapshot_id}.log"
            (snap_dir / file_name).write_text(content, encoding="utf-8")
            self._conn.commit()
            self._maybe_cleanup_locked()

        return {"accepted": True, "snapshotId": snapshot_id, "file": file_name}

    def _maybe_cleanup_locked(self) -> None:
        now = time.monotonic()
        if now - self._last_cleanup < 1800:
            return
        self._last_cleanup = now
        cutoff_date = (now_cn() - dt.timedelta(days=RETENTION_DAYS)).strftime("%Y-%m-%d")
        if self.by_date_dir.exists():
            for child in sorted(self.by_date_dir.iterdir()):
                if child.is_dir() and child.name < cutoff_date:
                    shutil.rmtree(child, ignore_errors=True)
            # 容量超限时从最旧日期目录开始清理
            date_dirs = sorted([p for p in self.by_date_dir.iterdir() if p.is_dir()], key=lambda p: p.name)
            total_bytes = sum(f.stat().st_size for p in date_dirs for f in p.rglob("*") if f.is_file())
            while total_bytes > MAX_STORAGE_BYTES and len(date_dirs) > 1:
                oldest = date_dirs.pop(0)
                dir_bytes = sum(f.stat().st_size for f in oldest.rglob("*") if f.is_file())
                shutil.rmtree(oldest, ignore_errors=True)
                total_bytes -= dir_bytes
        cutoff_ts = int((time.time() - RETENTION_DAYS * 86400) * 1000)
        self._conn.execute("DELETE FROM events WHERE ts_ms < ?", (cutoff_ts,))
        self._conn.execute("DELETE FROM batches WHERE received_ts < ?", (cutoff_ts,))
        self._conn.execute("DELETE FROM crashes WHERE ts_ms < ?", (cutoff_ts,))
        self._conn.commit()

    def close(self) -> None:
        with self._lock:
            self._conn.close()


def read_limited_body(rfile: io.BufferedIOBase, content_length: int, is_gzip: bool) -> bytes:
    if content_length < 0 or content_length > MAX_COMPRESSED_BYTES:
        raise ValueError("payload_too_large")
    raw = rfile.read(content_length) if content_length > 0 else b""
    if not is_gzip:
        return raw
    with gzip.GzipFile(fileobj=io.BytesIO(raw), mode="rb") as gz:
        out = gz.read(MAX_DECOMPRESSED_BYTES + 1)
    if len(out) > MAX_DECOMPRESSED_BYTES:
        raise ValueError("decompressed_payload_too_large")
    return out


class LogRequestHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    storage: LogStorage
    rate_limiter: RateLimiter
    upload_token: str

    def log_message(self, format: str, *args: Any) -> None:
        # 精简服务端访问日志输出到 journald
        sys.stdout.write(f"{now_cn().strftime('%Y-%m-%d %H:%M:%S')} {self.address_string()} - {format % args}\n")
        sys.stdout.flush()

    def _send_json(self, status: int, body: dict[str, Any]) -> None:
        raw = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(raw)

    def _check_auth(self) -> bool:
        if not self.upload_token:
            return False
        provided = (self.headers.get("X-Upload-Token") or "").strip()
        return hmac.compare_digest(provided, self.upload_token)

    def do_GET(self) -> None:
        if self.path.split("?", 1)[0] == "/v1/health":
            self._send_json(200, {"status": "ok", "time": now_cn().isoformat()})
            return
        self._send_json(404, {"error": "not_found"})

    def do_POST(self) -> None:
        client_ip = self.client_address[0]
        if not self.rate_limiter.allow(client_ip):
            self._send_json(429, {"error": "rate_limited"})
            return
        if not self._check_auth():
            self._send_json(401, {"error": "unauthorized"})
            return

        path = self.path.split("?", 1)[0]
        if path not in ("/v1/logs/batch", "/v1/logs/crash", "/v1/logs/snapshot"):
            self._send_json(404, {"error": "not_found"})
            return

        try:
            content_length = int(self.headers.get("Content-Length", "-1"))
        except ValueError:
            self._send_json(400, {"error": "invalid_content_length"})
            return

        is_gzip = "gzip" in (self.headers.get("Content-Encoding") or "").lower()
        try:
            raw_body = read_limited_body(self.rfile, content_length, is_gzip)
            payload = json.loads(raw_body.decode("utf-8"))
            if not isinstance(payload, dict):
                raise ValueError("json_root_must_be_object")
        except ValueError as e:
            code = 413 if "too_large" in str(e) else 400
            self._send_json(code, {"error": str(e)})
            return
        except Exception as e:
            self._send_json(400, {"error": f"invalid_body: {type(e).__name__}"})
            return

        try:
            if path == "/v1/logs/batch":
                result = self.storage.ingest_batch(payload, client_ip)
            elif path == "/v1/logs/crash":
                result = self.storage.ingest_crash(payload, client_ip)
            else:
                result = self.storage.ingest_snapshot(payload, client_ip)
            self._send_json(200, result)
        except Exception as e:
            self.log_message("ERROR ingesting %s: %r", path, e)
            self._send_json(500, {"error": "internal_error"})


def main() -> None:
    if not UPLOAD_TOKEN:
        sys.stderr.write("FATAL: LOG_UPLOAD_TOKEN is required\n")
        sys.exit(1)

    storage = LogStorage(DATA_DIR)
    LogRequestHandler.storage = storage
    LogRequestHandler.rate_limiter = RateLimiter(RATE_LIMIT_PER_MIN)
    LogRequestHandler.upload_token = UPLOAD_TOKEN

    server = ThreadingHTTPServer((BIND_HOST, BIND_PORT), LogRequestHandler)
    server.daemon_threads = True

    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(certfile=TLS_CERT_PATH, keyfile=TLS_KEY_PATH)
    server.socket = ctx.wrap_socket(server.socket, server_side=True)

    def handle_shutdown(signum: int, _frame: Any) -> None:
        sys.stdout.write(f"Received signal {signum}, shutting down...\n")
        sys.stdout.flush()
        threading.Thread(target=server.shutdown, daemon=True).start()

    signal.signal(signal.SIGTERM, handle_shutdown)
    signal.signal(signal.SIGINT, handle_shutdown)

    sys.stdout.write(f"StarSign log collector listening on https://{BIND_HOST}:{BIND_PORT}, data={DATA_DIR}\n")
    sys.stdout.flush()
    try:
        server.serve_forever()
    finally:
        server.server_close()
        storage.close()


if __name__ == "__main__":
    main()
