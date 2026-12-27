#!/usr/bin/env python3
"""
StarSign 寝室同步 v2 HTTP/1.1 + TLS 入口服务（零第三方依赖，Python 3.10+ 标准库）。

兼容 systemd 配置：
  ExecStart=/usr/bin/python3 -B /opt/starsign-dorm-sync/dorm_server.py

职责：
- 环境变量配置加载与 Fail-Closed 启动检查；
- 加固多线程 HTTP/1.1 + 异步握手 TLS 服务器与优雅停机；
- /v2/* 路由分发、/v1/* 410 UPGRADE_REQUIRED 升级拦截与统一 JSON 响应。
"""

from __future__ import annotations

import datetime as dt
import hmac
import json
import os
import signal
import socketserver
import ssl
import sys
import threading
import time
import urllib.parse
from collections.abc import Callable
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

from dorm_security import (
    ApiError,
    SlidingWindowRateLimiter,
    build_tls_context,
    canonicalize_ip,
    is_ascii_digits,
    now_ms,
    parse_trusted_proxies,
)
from dorm_store import (
    MAX_PENDING_PER_DORM_DEFAULT,
    MAX_TOTAL_DORMS_DEFAULT,
    DormStore,
)

# ====================== 环境变量配置 ======================

BIND_HOST = os.environ.get("DORM_BIND_HOST", "0.0.0.0")
BIND_PORT = int(os.environ.get("DORM_BIND_PORT", "52236"))
APP_TOKEN = os.environ.get("DORM_APP_TOKEN", "").strip()
TLS_CERT_PATH = os.environ.get("DORM_TLS_CERT", "/etc/starsign-dorm-sync/server.crt")
TLS_KEY_PATH = os.environ.get("DORM_TLS_KEY", "/etc/starsign-dorm-sync/server.key")
DB_PATH = Path(os.environ.get("DORM_DB_PATH", "/var/lib/starsign-dorm/dorm.sqlite3"))

MAX_BODY_BYTES = int(os.environ.get("DORM_MAX_BODY_BYTES", str(512 * 1024)))
RATE_LIMIT_PER_MIN = int(os.environ.get("DORM_RATE_LIMIT_PER_MIN", "180"))
CODE_FAIL_LIMIT_PER_MIN = int(os.environ.get("DORM_CODE_FAIL_LIMIT_PER_MIN", "12"))
DORM_CREATE_LIMIT_PER_MIN = int(os.environ.get("DORM_CREATE_LIMIT_PER_MIN", "6"))
REGISTER_LIMIT_PER_MIN = int(os.environ.get("DORM_REGISTER_LIMIT_PER_MIN", "30"))
MAX_TOTAL_DORMS = int(os.environ.get("DORM_MAX_TOTAL_DORMS", str(MAX_TOTAL_DORMS_DEFAULT)))
MAX_PENDING_PER_DORM = int(os.environ.get("DORM_MAX_PENDING_PER_DORM", str(MAX_PENDING_PER_DORM_DEFAULT)))
MAX_WORKERS = int(os.environ.get("DORM_MAX_WORKERS", "64"))
REQUEST_TIMEOUT_SEC = float(os.environ.get("DORM_REQUEST_TIMEOUT_SEC", "10"))
KEEPALIVE_TIMEOUT_SEC = float(os.environ.get("DORM_KEEPALIVE_TIMEOUT_SEC", "15"))
MAX_KEEPALIVE_REQUESTS = int(os.environ.get("DORM_MAX_KEEPALIVE_REQUESTS", "30"))
TRUSTED_PROXIES_RAW = os.environ.get("DORM_TRUSTED_PROXIES", "")

ALLOWED_METHODS = "GET, POST, PUT, PATCH, DELETE"
TZ_CN = dt.timezone(dt.timedelta(hours=8))


class DormHttpServer(ThreadingHTTPServer):
    """加固 HTTP/1.1 服务器：并发信号量上限 + 工作线程异步 TLS 握手防 DoS。"""

    allow_reuse_address = True
    daemon_threads = False
    block_on_close = True
    request_queue_size = 64

    def __init__(
        self,
        server_address: tuple[str, int],
        store: DormStore,
        app_token: str,
        *,
        rate_limit_per_min: int = RATE_LIMIT_PER_MIN,
        code_fail_limit_per_min: int = CODE_FAIL_LIMIT_PER_MIN,
        dorm_create_limit_per_min: int = DORM_CREATE_LIMIT_PER_MIN,
        register_limit_per_min: int = REGISTER_LIMIT_PER_MIN,
        max_workers: int = MAX_WORKERS,
        request_timeout: float = REQUEST_TIMEOUT_SEC,
        keepalive_timeout: float = KEEPALIVE_TIMEOUT_SEC,
        trusted_proxies: str | set[str] | list[str] | None = TRUSTED_PROXIES_RAW,
        ssl_context: ssl.SSLContext | None = None,
    ) -> None:
        super().__init__(server_address, DormRequestHandler)
        if ssl_context is not None:
            # 异步 TLS 握手：accept() 不阻塞主循环，握手放在工作线程并受超时约束
            self.socket = ssl_context.wrap_socket(
                self.socket,
                server_side=True,
                do_handshake_on_connect=False,
            )
        self.store = store
        self.app_token = app_token
        self.request_timeout = request_timeout
        self.keepalive_timeout = keepalive_timeout
        self.trusted_proxies = parse_trusted_proxies(trusted_proxies)
        self.shutting_down = False
        self.general_limiter = SlidingWindowRateLimiter(rate_limit_per_min)
        self.code_fail_limiter = SlidingWindowRateLimiter(code_fail_limit_per_min)
        self.dorm_create_limiter = SlidingWindowRateLimiter(dorm_create_limit_per_min)
        self.register_limiter = SlidingWindowRateLimiter(register_limit_per_min)
        self._worker_sem = threading.BoundedSemaphore(max(1, max_workers))

    def server_bind(self) -> None:
        # 避免 HTTPServer.server_bind() 调用 socket.getfqdn() 在受限地址族沙箱下阻塞
        socketserver.TCPServer.server_bind(self)
        host, port = self.server_address[:2]
        self.server_name = str(host)
        self.server_port = port

    def shutdown(self) -> None:
        self.shutting_down = True
        super().shutdown()

    def process_request(self, request: Any, client_address: Any) -> None:
        if self.shutting_down or not self._worker_sem.acquire(blocking=False):
            if not self.shutting_down:
                sys.stderr.write(f"[WARN] concurrent worker limit reached, dropping {client_address[0]}\n")
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except Exception:
            self._worker_sem.release()
            self.shutdown_request(request)
            raise

    def process_request_thread(self, request: Any, client_address: Any) -> None:
        try:
            try:
                request.settimeout(self.request_timeout)
                if isinstance(request, ssl.SSLSocket):
                    request.do_handshake()
            except BaseException:
                self.shutdown_request(request)
                if not isinstance(sys.exc_info()[1], (ssl.SSLError, TimeoutError, OSError)):
                    raise
                return
            super().process_request_thread(request, client_address)
        finally:
            self._worker_sem.release()


class DormRequestHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server: DormHttpServer

    def setup(self) -> None:
        self.timeout = self.server.request_timeout
        self._requests_handled = 0
        self._awaiting_keepalive_request = False
        self.headers = None  # type: ignore[assignment]
        super().setup()

    def handle_one_request(self) -> None:
        self.headers = None  # type: ignore[assignment]
        self._requests_handled = getattr(self, "_requests_handled", 0) + 1
        is_keepalive_wait = self._requests_handled > 1
        self._awaiting_keepalive_request = is_keepalive_wait
        try:
            self.connection.settimeout(
                self.server.keepalive_timeout if is_keepalive_wait else self.server.request_timeout
            )
        except OSError:
            pass
        try:
            super().handle_one_request()
        finally:
            self._awaiting_keepalive_request = False
            if self.server.shutting_down or self._requests_handled >= MAX_KEEPALIVE_REQUESTS:
                self.close_connection = True
            self.headers = None  # type: ignore[assignment]

    def parse_request(self) -> bool:
        # 已收到新请求行，退出 Keep-Alive 空闲等待并切回严格的单请求读超时
        self._awaiting_keepalive_request = False
        try:
            self.connection.settimeout(self.server.request_timeout)
        except OSError:
            pass
        return super().parse_request()

    def log_error(self, format: str, *args: Any) -> None:
        # 复用的 Keep-Alive 连接空闲到期属于正常关闭，不再向日志刷屏 Request timed out
        if getattr(self, "_awaiting_keepalive_request", False) and format == "Request timed out: %r":
            return
        super().log_error(format, *args)

    def version_string(self) -> str:
        return "StarSign-Dorm/2"

    def log_message(self, format: str, *args: Any) -> None:
        ts = dt.datetime.now(TZ_CN).strftime("%Y-%m-%d %H:%M:%S")
        sys.stderr.write(f"[{ts}] {self._get_client_ip()} {format % args}\n")

    def _is_trusted_proxy(self, ip_str: str) -> bool:
        if not self.server.trusted_proxies:
            return False
        parsed = canonicalize_ip(ip_str)
        if parsed is None:
            return False
        ip_obj, _ = parsed
        return any(ip_obj in net for net in self.server.trusted_proxies)

    def _get_client_ip(self) -> str:
        raw_peer = self.client_address[0]
        parsed_peer = canonicalize_ip(raw_peer)
        peer_ip = parsed_peer[1] if parsed_peer is not None else raw_peer
        if not self._is_trusted_proxy(peer_ip):
            return peer_ip
        headers = getattr(self, "headers", None)
        if headers is None:
            return peer_ip
        xff_values = headers.get_all("X-Forwarded-For") or []
        if xff_values:
            hops: list[str] = []
            for header_val in xff_values:
                for part in header_val.split(","):
                    cleaned = part.strip()
                    if cleaned:
                        hops.append(cleaned)
            for candidate in reversed(hops):
                parsed = canonicalize_ip(candidate)
                if parsed is None:
                    # 遇到非法 hop 时 fail-closed 回退为直连 peer_ip，避免继续向左读取客户端伪造头
                    return peer_ip
                _, canonical = parsed
                if not self._is_trusted_proxy(canonical):
                    return canonical
            return peer_ip
        x_real = (headers.get("X-Real-IP") or "").strip()
        if x_real:
            parsed_real = canonicalize_ip(x_real)
            if parsed_real is not None and not self._is_trusted_proxy(parsed_real[1]):
                return parsed_real[1]
        return peer_ip

    def _send_json(
        self,
        status: int,
        body: dict[str, Any],
        *,
        extra_headers: dict[str, str] | None = None,
        send_body: bool = True,
    ) -> None:
        raw = json.dumps(body, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        if self.server.shutting_down or getattr(self, "_requests_handled", 0) >= MAX_KEEPALIVE_REQUESTS:
            self.close_connection = True
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("Cache-Control", "no-store")
            if extra_headers:
                for key, value in extra_headers.items():
                    self.send_header(key, value)
            if self.close_connection:
                self.send_header("Connection", "close")
            else:
                remaining_keepalive = max(0, MAX_KEEPALIVE_REQUESTS - getattr(self, "_requests_handled", 0))
                self.send_header("Connection", "keep-alive")
                self.send_header(
                    "Keep-Alive",
                    f"timeout={max(1, int(self.server.keepalive_timeout))}, max={remaining_keepalive}",
                )
            self.end_headers()
            if send_body:
                self.wfile.write(raw)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, TimeoutError, ssl.SSLError, OSError):
            self.close_connection = True

    def _send_not_modified(self, epoch: int, server_time_ms: int) -> None:
        if self.server.shutting_down or getattr(self, "_requests_handled", 0) >= MAX_KEEPALIVE_REQUESTS:
            self.close_connection = True
        try:
            self.send_response(304)
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Dorm-Epoch", str(epoch))
            self.send_header("X-Server-Time-Ms", str(server_time_ms))
            if self.close_connection:
                self.send_header("Connection", "close")
            else:
                remaining_keepalive = max(0, MAX_KEEPALIVE_REQUESTS - getattr(self, "_requests_handled", 0))
                self.send_header("Connection", "keep-alive")
                self.send_header(
                    "Keep-Alive",
                    f"timeout={max(1, int(self.server.keepalive_timeout))}, max={remaining_keepalive}",
                )
            self.end_headers()
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, TimeoutError, ssl.SSLError, OSError):
            self.close_connection = True

    def _validate_request_framing(self, method: str) -> int:
        if self.headers.get_all("Transfer-Encoding"):
            self.close_connection = True
            raise ApiError(400, "UNSUPPORTED_TRANSFER_ENCODING", "不支持 Transfer-Encoding 分块传输")

        cl_headers = self.headers.get_all("Content-Length") or []
        if len(cl_headers) > 1:
            self.close_connection = True
            raise ApiError(400, "INVALID_LENGTH", "不允许重复的 Content-Length 请求头")
        if not cl_headers:
            return 0

        content_length_raw = cl_headers[0].strip()
        if not is_ascii_digits(content_length_raw) or len(content_length_raw) > 12:
            self.close_connection = True
            raise ApiError(400, "INVALID_LENGTH", "非法 Content-Length")
        content_length = int(content_length_raw)
        if method in {"GET", "DELETE"} and content_length > 0:
            self.close_connection = True
            raise ApiError(400, "UNEXPECTED_BODY", f"{method} 请求不允许携带请求体")
        if content_length > MAX_BODY_BYTES:
            self.close_connection = True
            raise ApiError(413, "PAYLOAD_TOO_LARGE", "请求体体积超限")
        return content_length

    def _read_json_body(self, content_length: int) -> dict[str, Any]:
        if content_length == 0:
            return {}
        deadline = time.monotonic() + self.server.request_timeout
        chunks = bytearray()
        read_fn = getattr(self.rfile, "read1", self.rfile.read)
        try:
            while len(chunks) < content_length:
                remaining_sec = deadline - time.monotonic()
                if remaining_sec <= 0:
                    self.close_connection = True
                    raise ApiError(408, "REQUEST_TIMEOUT", "请求体读取超时")
                self.connection.settimeout(remaining_sec)
                need = min(16384, content_length - len(chunks))
                part = read_fn(need)
                if not part:
                    break
                chunks.extend(part)
        finally:
            try:
                self.connection.settimeout(self.server.request_timeout)
            except OSError:
                pass

        if len(chunks) != content_length:
            self.close_connection = True
            raise ApiError(400, "INCOMPLETE_BODY", "请求体未完整接收")
        try:
            data = json.loads(chunks.decode("utf-8"))
        except Exception:
            raise ApiError(400, "INVALID_JSON", "请求体不是有效 JSON")
        if not isinstance(data, dict):
            raise ApiError(400, "INVALID_JSON", "请求体必须是 JSON 对象")
        return data

    def _check_app_token_and_rate(self) -> str:
        client_ip = self._get_client_ip()
        if not self.server.general_limiter.allow(client_ip):
            raise ApiError(429, "RATE_LIMITED", "请求过于频繁，请稍后再试")
        expected = self.server.app_token
        if expected:
            provided = (self.headers.get("X-App-Token") or "").strip()
            if not hmac.compare_digest(provided.encode("utf-8"), expected.encode("utf-8")):
                raise ApiError(401, "INVALID_APP_TOKEN", "服务端接入校验失败")
        return client_ip

    def _make_register_quota_guard(self, client_ip: str) -> Callable[[], None]:
        def _guard() -> None:
            if not self.server.register_limiter.allow(client_ip):
                raise ApiError(429, "REGISTER_RATE_LIMITED", "设备注册过于频繁，请稍后再试")

        return _guard

    def _member_headers(self) -> tuple[str, str]:
        return (
            self.headers.get("X-Member-Id", ""),
            self.headers.get("X-Member-Secret", ""),
        )

    def _dispatch(self, method: str) -> None:
        content_length = 0
        body_consumed = False
        try:
            try:
                parsed = urllib.parse.urlsplit(self.path)
            except ValueError:
                self.close_connection = True
                raise ApiError(400, "INVALID_URL", "非法请求路径")
            path = parsed.path.rstrip("/") or "/"
            content_length = self._validate_request_framing(method)

            if method == "GET" and path == "/health":
                self.close_connection = True
                client_ip = self._get_client_ip()
                if not self.server.general_limiter.allow(client_ip):
                    raise ApiError(429, "RATE_LIMITED", "请求过于频繁，请稍后再试")
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "service": "starsign-dorm-sync",
                        "protocolVersion": 2,
                        "serverTimeMs": now_ms(),
                    },
                )
                return

            client_ip = self._check_app_token_and_rate()
            parts = [p for p in path.split("/") if p]

            # 旧版 /v1/* 协议统一返回 410 GONE，提示旧客户端升级
            if parts and parts[0] == "v1":
                raise ApiError(
                    410,
                    "UPGRADE_REQUIRED",
                    "寝室同步服务已升级至 v2 协议，请更新 StarSign 至最新版本",
                )

            if method in {"POST", "PUT", "PATCH"}:
                body = self._read_json_body(content_length)
                body_consumed = True
            else:
                body = {}

            if not parts or parts[0] != "v2":
                raise ApiError(404, "NOT_FOUND", "接口不存在")

            member_id, auth_secret = self._member_headers()
            store = self.server.store

            # 1) POST /v2/identities/register
            if method == "POST" and parts == ["v2", "identities", "register"]:
                res = store.register_identity(
                    member_id,
                    auth_secret,
                    display_name=body.get("displayName"),
                    masked_phone=body.get("maskedPhone"),
                    on_new_registration=self._make_register_quota_guard(client_ip),
                )
                self._send_json(200, res)
                return

            # 2) GET /v2/me/state?ifEpoch=<n>&ifDormId=<id>
            if method == "GET" and parts == ["v2", "me", "state"]:
                query = urllib.parse.parse_qs(parsed.query, keep_blank_values=False)
                if_epoch: int | None = None
                if "ifEpoch" in query and query["ifEpoch"]:
                    raw_epoch = query["ifEpoch"][0].strip()
                    if not is_ascii_digits(raw_epoch) or len(raw_epoch) > 18:
                        raise ApiError(400, "INVALID_PARAM", "ifEpoch 参数非法")
                    if_epoch = int(raw_epoch)
                if_dorm_id = query["ifDormId"][0].strip() if query.get("ifDormId") else None
                not_modified_epoch, state_dict, server_time_ms = store.get_my_state(
                    member_id,
                    auth_secret,
                    if_epoch=if_epoch,
                    if_dorm_id=if_dorm_id,
                )
                if not_modified_epoch is not None:
                    self._send_not_modified(not_modified_epoch, server_time_ms)
                elif state_dict is not None:
                    self._send_json(200, state_dict)
                return

            # 3) POST /v2/dorms
            if method == "POST" and parts == ["v2", "dorms"]:
                if not self.server.dorm_create_limiter.allow(client_ip):
                    raise ApiError(429, "DORM_CREATE_RATE_LIMITED", "建寝请求过于频繁，请稍后再试")
                res = store.create_dorm(
                    member_id,
                    auth_secret,
                    dorm_id_raw=body.get("dormId"),
                    dorm_name_raw=body.get("dormName"),
                    max_members_raw=body.get("maxMembers"),
                    display_name_raw=body.get("displayName"),
                    masked_phone_raw=body.get("maskedPhone"),
                    self_account_raw=body.get("selfAccount"),
                    pre_import_accounts_raw=body.get("preImportAccounts"),
                    on_new_registration=self._make_register_quota_guard(client_ip),
                )
                self._send_json(200, res)
                return

            # 4) POST /v2/dorms/invites/preview
            if method == "POST" and parts == ["v2", "dorms", "invites", "preview"]:
                if self.server.code_fail_limiter.is_blocked(client_ip):
                    raise ApiError(429, "CODE_RATE_LIMITED", "邀请码尝试次数过多，请 1 分钟后再试")
                try:
                    res = store.preview_invite(body.get("dormId"), body.get("inviteCode"))
                except ApiError as err:
                    if err.code in {"INVITE_INVALID", "DORM_NOT_FOUND"}:
                        self.server.code_fail_limiter.record_failure(client_ip)
                    raise
                self._send_json(200, res)
                return

            # 5) POST /v2/dorms/invites/join
            if method == "POST" and parts == ["v2", "dorms", "invites", "join"]:
                if self.server.code_fail_limiter.is_blocked(client_ip):
                    raise ApiError(429, "CODE_RATE_LIMITED", "邀请码尝试次数过多，请 1 分钟后再试")
                try:
                    res = store.join_by_invite(
                        member_id,
                        auth_secret,
                        dorm_id_raw=body.get("dormId"),
                        invite_code_raw=body.get("inviteCode"),
                        display_name_raw=body.get("displayName"),
                        masked_phone_raw=body.get("maskedPhone"),
                        account_raw=body.get("account"),
                        on_new_registration=self._make_register_quota_guard(client_ip),
                    )
                except ApiError as err:
                    if err.code in {"INVITE_INVALID", "DORM_NOT_FOUND"}:
                        self.server.code_fail_limiter.record_failure(client_ip)
                    raise
                self._send_json(200, res)
                return

            # 6) POST /v2/dorms/requests/{reqId}/cancel
            if (
                method == "POST"
                and len(parts) == 5
                and parts[1] == "dorms"
                and parts[2] == "requests"
                and parts[4] == "cancel"
            ):
                res = store.cancel_join_request(member_id, auth_secret, parts[3])
                self._send_json(200, res)
                return

            # 7) 寝室维度路由：/v2/dorms/{dormId}[/...]
            if len(parts) >= 3 and parts[1] == "dorms":
                dorm_id = parts[2]
                sub = parts[3:]

                if method == "DELETE" and not sub:
                    self._send_json(200, store.dissolve_dorm(member_id, auth_secret, dorm_id))
                    return

                if method == "PATCH" and sub == ["settings"]:
                    res = store.update_settings(
                        member_id,
                        auth_secret,
                        dorm_id,
                        dorm_name_raw=body.get("dormName") if "dormName" in body else None,
                        max_members_raw=body.get("maxMembers") if "maxMembers" in body else None,
                        is_locked_raw=body.get("isLocked") if "isLocked" in body else None,
                    )
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["leave"]:
                    self._send_json(200, store.leave_dorm(member_id, auth_secret, dorm_id))
                    return

                if method == "POST" and sub == ["transfer-owner"]:
                    res = store.transfer_owner(member_id, auth_secret, dorm_id, body.get("targetMemberId"))
                    self._send_json(200, res)
                    return

                if method == "POST" and len(sub) == 3 and sub[0] == "members" and sub[2] == "kick":
                    res = store.kick_member(member_id, auth_secret, dorm_id, sub[1])
                    self._send_json(200, res)
                    return

                if method == "PUT" and sub == ["accounts", "self"]:
                    res = store.upsert_self_account(member_id, auth_secret, dorm_id, body)
                    self._send_json(200, res)
                    return

                if method == "PUT" and sub == ["stats", "self"]:
                    res = store.upsert_self_stats(member_id, auth_secret, dorm_id, body)
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["accounts", "preimport"]:
                    res = store.preimport_accounts(member_id, auth_secret, dorm_id, body.get("accounts"))
                    self._send_json(200, res)
                    return

                if method == "DELETE" and len(sub) == 2 and sub[0] == "accounts":
                    res = store.delete_unclaimed_account(member_id, auth_secret, dorm_id, sub[1])
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["nominations"]:
                    res = store.create_nominations(member_id, auth_secret, dorm_id, body)
                    self._send_json(200, res)
                    return

                if method == "POST" and len(sub) == 3 and sub[0] == "nominations" and sub[2] == "decide":
                    res = store.decide_nomination(member_id, auth_secret, dorm_id, sub[1], body.get("decision"))
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["invites"]:
                    res = store.create_invite(
                        member_id,
                        auth_secret,
                        dorm_id,
                        ttl_minutes_raw=body.get("ttlMinutes"),
                        max_uses_raw=body.get("maxUses"),
                        requires_approval_raw=body.get("requiresApproval", False),
                    )
                    self._send_json(200, res)
                    return

                if method == "DELETE" and len(sub) == 2 and sub[0] == "invites":
                    res = store.revoke_invite(member_id, auth_secret, dorm_id, sub[1])
                    self._send_json(200, res)
                    return

                if method == "POST" and len(sub) == 3 and sub[0] == "requests" and sub[2] == "decide":
                    res = store.decide_join_request(member_id, auth_secret, dorm_id, sub[1], body.get("decision"))
                    self._send_json(200, res)
                    return

            raise ApiError(404, "NOT_FOUND", "接口不存在")
        except ApiError as err:
            if content_length > 0 and not body_consumed:
                self.close_connection = True
            self._send_json(err.status, {"error": err.code, "message": err.message})
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, TimeoutError, ssl.SSLError):
            self.close_connection = True
        except Exception as exc:
            sys.stderr.write(f"[ERROR] unhandled exception: {exc!r}\n")
            self.close_connection = True
            self._send_json(500, {"error": "INTERNAL_ERROR", "message": "服务端内部错误"})

    def _method_not_allowed(self, *, send_body: bool = True) -> None:
        self.close_connection = True
        self._send_json(
            405,
            {"error": "METHOD_NOT_ALLOWED", "message": "不支持的 HTTP 方法"},
            extra_headers={"Allow": ALLOWED_METHODS},
            send_body=send_body,
        )

    def do_GET(self) -> None:
        self._dispatch("GET")

    def do_POST(self) -> None:
        self._dispatch("POST")

    def do_PUT(self) -> None:
        self._dispatch("PUT")

    def do_PATCH(self) -> None:
        self._dispatch("PATCH")

    def do_DELETE(self) -> None:
        self._dispatch("DELETE")

    def do_HEAD(self) -> None:
        self._method_not_allowed(send_body=False)

    def __getattr__(self, name: str) -> Any:
        if name.startswith("do_"):
            return self._method_not_allowed
        raise AttributeError(name)


def main() -> None:
    allow_no_app_token = os.environ.get("DORM_ALLOW_NO_APP_TOKEN", "").strip().lower() == "true"
    if not APP_TOKEN and not allow_no_app_token:
        sys.stderr.write(
            "[FATAL] 未配置 DORM_APP_TOKEN，服务端默认拒绝启动（仅测试环境可显式设置 DORM_ALLOW_NO_APP_TOKEN=true）。\n"
        )
        sys.exit(2)
    if not APP_TOKEN:
        sys.stderr.write("[WARN] 已显式开启 DORM_ALLOW_NO_APP_TOKEN=true，跳过 X-App-Token 校验（禁止用于生产环境）。\n")

    ssl_ctx: ssl.SSLContext | None = None
    if os.environ.get("DORM_ALLOW_PLAINTEXT_HTTP", "").strip().lower() != "true":
        if not Path(TLS_CERT_PATH).is_file() or not Path(TLS_KEY_PATH).is_file():
            sys.stderr.write(f"[FATAL] 缺少 TLS 证书或私钥：{TLS_CERT_PATH} / {TLS_KEY_PATH}\n")
            sys.exit(2)
        ssl_ctx = build_tls_context(TLS_CERT_PATH, TLS_KEY_PATH)
        scheme = "https"
    else:
        scheme = "http"

    store = DormStore(
        DB_PATH,
        max_total_dorms=MAX_TOTAL_DORMS,
        max_pending_per_dorm=MAX_PENDING_PER_DORM,
    )
    httpd = DormHttpServer(
        (BIND_HOST, BIND_PORT),
        store,
        APP_TOKEN,
        ssl_context=ssl_ctx,
    )

    # 独立管道 + 守护线程响应 SIGTERM/SIGINT，避免信号处理器内重入锁死锁
    wake_r, wake_w = os.pipe()
    shutdown_triggered = False

    def _shutdown_watcher() -> None:
        try:
            sig = os.read(wake_r, 1)
            if sig == b"s":
                httpd.shutdown()
        except OSError:
            pass

    threading.Thread(target=_shutdown_watcher, daemon=True).start()

    def _shutdown(_signum: int, _frame: Any) -> None:
        nonlocal shutdown_triggered
        if not shutdown_triggered:
            shutdown_triggered = True
            try:
                os.write(wake_w, b"s")
            except OSError:
                pass

    signal.signal(signal.SIGTERM, _shutdown)
    signal.signal(signal.SIGINT, _shutdown)

    sys.stderr.write(f"[INFO] StarSign Dorm Sync v2 listening on {scheme}://{BIND_HOST}:{BIND_PORT} (db={DB_PATH})\n")
    try:
        httpd.serve_forever()
    finally:
        try:
            os.write(wake_w, b"q")
        except OSError:
            pass
        httpd.server_close()
        store.close()
        for fd in (wake_r, wake_w):
            try:
                os.close(fd)
            except OSError:
                pass


if __name__ == "__main__":
    main()
