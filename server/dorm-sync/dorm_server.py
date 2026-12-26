#!/usr/bin/env python3
"""
StarSign 寝室端到端加密同步协调服务端（零第三方依赖，Python 3.10+ 标准库）。

设计边界（零知识盲存）：
- 服务端永不接触、也不存储学习通明文/加密密码、完整手机号、设备码或人脸照片 ID；
- 服务端仅保存：
  1) 脱敏展示信息（displayName、maskedPhone）、成员公钥与鉴权哈希；
  2) 客户端使用寝室对称密钥（AES-256-GCM）加密后的账号池密文 Blob；
  3) 客户端使用接收方公钥（P-256 ECDH + HKDF + AES-256-GCM）包裹的密钥信封；
  4) 面对面建寝大厅、短时效邀请码、过半数审批（>50%）+ 一票否决状态机与透明动态日志。
"""

from __future__ import annotations

import base64
import binascii
import collections
import datetime as dt
import hashlib
import hmac
import ipaddress
import json
import os
import re
import secrets
import signal
import socketserver
import sqlite3
import ssl
import sys
import threading
import time
import urllib.parse
from collections.abc import Callable
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

# ====================== 配置项（环境变量注入） ======================

BIND_HOST = os.environ.get("DORM_BIND_HOST", "0.0.0.0")
BIND_PORT = int(os.environ.get("DORM_BIND_PORT", "52236"))
APP_TOKEN = os.environ.get("DORM_APP_TOKEN", "").strip()
TLS_CERT_PATH = os.environ.get("DORM_TLS_CERT", "/etc/starsign-dorm-sync/server.crt")
TLS_KEY_PATH = os.environ.get("DORM_TLS_KEY", "/etc/starsign-dorm-sync/server.key")
DB_PATH = Path(os.environ.get("DORM_DB_PATH", "/var/lib/starsign-dorm/dorm.sqlite3"))

MAX_BODY_BYTES = int(os.environ.get("DORM_MAX_BODY_BYTES", str(512 * 1024)))
RATE_LIMIT_PER_MIN = int(os.environ.get("DORM_RATE_LIMIT_PER_MIN", "180"))
CODE_FAIL_LIMIT_PER_MIN = int(os.environ.get("DORM_CODE_FAIL_LIMIT_PER_MIN", "12"))
LOBBY_CREATE_LIMIT_PER_MIN = int(os.environ.get("DORM_LOBBY_CREATE_LIMIT_PER_MIN", "15"))
REGISTER_LIMIT_PER_MIN = int(os.environ.get("DORM_REGISTER_LIMIT_PER_MIN", "30"))
MAX_WORKERS = int(os.environ.get("DORM_MAX_WORKERS", "64"))
REQUEST_TIMEOUT_SEC = float(os.environ.get("DORM_REQUEST_TIMEOUT_SEC", "15"))
MAX_KEEPALIVE_REQUESTS = int(os.environ.get("DORM_MAX_KEEPALIVE_REQUESTS", "100"))
TRUSTED_PROXIES_RAW = os.environ.get("DORM_TRUSTED_PROXIES", "")

MIN_MAX_MEMBERS = 2
MAX_MAX_MEMBERS = 20
ALLOWED_LOBBY_TTL_MINUTES = {1, 3, 5}
MIN_INVITE_TTL_MINUTES = 5
MAX_INVITE_TTL_MINUTES = 120
MAX_KEY_VERSION = 1_000_000
MIN_AUTH_SECRET_LEN = 16
MAX_PENDING_JOINS_PER_DORM = int(os.environ.get("DORM_MAX_PENDING_JOINS", "20"))
PENDING_LIST_LIMIT = 50
REQUEST_TTL_MS = 24 * 60 * 60 * 1000
MAX_EVENTS_PER_DORM = 120
CLEANUP_THROTTLE_MS = 5_000
PURGE_INTERVAL_MS = 10 * 60 * 1000
PURGE_RETENTION_MS = 7 * 24 * 60 * 60 * 1000

# 标准 P-256 (secp256r1) 未压缩点 X.509 SPKI DER 头部（27 字节）+ 32 字节 X + 32 字节 Y = 91 字节
P256_SPKI_PREFIX = bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d03010703420004")
P256_SPKI_TOTAL_LEN = 91
P256_P = 0xFFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF
P256_B = 0x5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B
GCM_IV_BYTES = 12
ENVELOPE_CIPHERTEXT_BYTES = 48
MIN_PAYLOAD_CIPHERTEXT_BYTES = 17
MAX_PAYLOAD_CIPHERTEXT_BYTES = 65536

_ASCII_CTRL_RE = re.compile(r"[\x00-\x1f\x7f]")
_ASCII_DIGITS_RE = re.compile(r"^[0-9]+$")
_LOBBY_CODE_RE = re.compile(r"^[0-9]{6}$")

UNIFIED_AUTH_ERROR_MSG = "设备身份未注册或鉴权失败"

TZ_CN = dt.timezone(dt.timedelta(hours=8))


def now_ms() -> int:
    return int(time.time() * 1000)


def sha256_hex(raw: str) -> str:
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def hash_auth_secret(auth_secret: str) -> str:
    """使用随机盐 HMAC-SHA256 哈希高熵设备密钥，避免静态 SHA-256 跨库关联。"""
    salt = secrets.token_bytes(16)
    digest = hmac.new(salt, auth_secret.encode("utf-8"), hashlib.sha256).hexdigest()
    return f"v2${salt.hex()}${digest}"


def verify_auth_secret(stored_hash: str, auth_secret: str) -> bool:
    """校验设备密钥哈希，兼容历史 64 位十六进制 SHA-256 与 v2 加盐格式。"""
    if stored_hash.startswith("v2$"):
        parts = stored_hash.split("$")
        if len(parts) != 3:
            return False
        _, salt_hex, expected_hex = parts
        try:
            salt = bytes.fromhex(salt_hex)
        except ValueError:
            return False
        computed = hmac.new(salt, auth_secret.encode("utf-8"), hashlib.sha256).hexdigest()
        return hmac.compare_digest(computed.encode("ascii"), expected_hex.encode("ascii"))
    computed_legacy = sha256_hex(auth_secret)
    return hmac.compare_digest(stored_hash.encode("utf-8"), computed_legacy.encode("utf-8"))


def _parse_trusted_proxies(raw: str | set[str] | list[str] | None) -> list[ipaddress.IPv4Network | ipaddress.IPv6Network]:
    if not raw:
        return []
    entries = raw.split(",") if isinstance(raw, str) else list(raw)
    networks: list[ipaddress.IPv4Network | ipaddress.IPv6Network] = []
    for item in entries:
        text = str(item).strip()
        if not text:
            continue
        try:
            networks.append(ipaddress.ip_network(text, strict=False))
        except ValueError:
            sys.stderr.write(f"[WARN] 忽略非法 DORM_TRUSTED_PROXIES 配置项: {text}\n")
    return networks


def approval_threshold(voter_count: int) -> int:
    """
    严格过半数审批门槛（>50%）：
    - 1 人时为 1
    - >= 2 人时为 floor(voter_count / 2) + 1（自然满足至少 2 人同意，避免 2 人时退化为 1 人拍板）
    """
    if voter_count <= 1:
        return 1
    return (voter_count // 2) + 1


class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


class SlidingWindowRateLimiter:
    """带 LRU 内存上限与惰性清理的 60 秒滑动窗口限流器，防止随机源 IP 撑爆内存或驱逐正在封禁的 IP。"""

    def __init__(self, limit_per_minute: int, max_keys: int = 10_000) -> None:
        self._limit = max(1, limit_per_minute)
        self._max_keys = max(16, max_keys)
        self._lock = threading.Lock()
        self._hits: collections.OrderedDict[str, collections.deque[float]] = collections.OrderedDict()
        self._last_sweep = 0.0

    def _evict_if_needed_locked(self, now: float, cutoff: float) -> None:
        if len(self._hits) < self._max_keys:
            return
        if now - self._last_sweep >= 1.0:
            self._last_sweep = now
            expired_keys = []
            for k, q in self._hits.items():
                while q and q[0] < cutoff:
                    q.popleft()
                if not q:
                    expired_keys.append(k)
            for k in expired_keys:
                del self._hits[k]
        while len(self._hits) >= self._max_keys:
            self._hits.popitem(last=False)

    def allow(self, key: str) -> bool:
        now = time.monotonic()
        cutoff = now - 60.0
        with self._lock:
            q = self._hits.get(key)
            if q is not None:
                while q and q[0] < cutoff:
                    q.popleft()
                self._hits.move_to_end(key)
                if len(q) >= self._limit:
                    return False
                q.append(now)
                return True
            self._evict_if_needed_locked(now, cutoff)
            self._hits[key] = collections.deque((now,))
            return True

    def record_failure(self, key: str) -> bool:
        return self.allow(key)

    def is_blocked(self, key: str) -> bool:
        now = time.monotonic()
        cutoff = now - 60.0
        with self._lock:
            q = self._hits.get(key)
            if q is None:
                return False
            while q and q[0] < cutoff:
                q.popleft()
            if not q:
                del self._hits[key]
                return False
            self._hits.move_to_end(key)
            return len(q) >= self._limit


def _clean_text(value: Any, field: str, max_len: int, required: bool = True) -> str:
    if value is None:
        if required:
            raise ApiError(400, "INVALID_PARAM", f"缺少必填字段：{field}")
        return ""
    if not isinstance(value, str):
        raise ApiError(400, "INVALID_PARAM", f"字段格式错误：{field}")
    cleaned = _ASCII_CTRL_RE.sub("", value).strip()
    if required and not cleaned:
        raise ApiError(400, "INVALID_PARAM", f"字段不能为空：{field}")
    if len(cleaned) > max_len:
        raise ApiError(400, "INVALID_PARAM", f"字段长度超限：{field}")
    return cleaned


def _clean_int(value: Any, field: str, min_val: int, max_val: int) -> int:
    if isinstance(value, bool) or not isinstance(value, int):
        raise ApiError(400, "INVALID_PARAM", f"整数字段格式错误：{field}")
    if value < min_val or value > max_val:
        raise ApiError(400, "INVALID_PARAM", f"字段 {field} 必须在 {min_val}..{max_val} 之间")
    return value


def _clean_bool(value: Any, field: str, default: bool | None = None) -> bool:
    if value is None:
        if default is not None:
            return default
        raise ApiError(400, "INVALID_PARAM", f"缺少布尔字段：{field}")
    if not isinstance(value, bool):
        raise ApiError(400, "INVALID_PARAM", f"布尔字段格式错误：{field}")
    return value


def _decode_b64_strict(value: Any, field: str, max_b64_len: int) -> tuple[str, bytes]:
    if value is None:
        raise ApiError(400, "INVALID_PARAM", f"缺少必填字段：{field}")
    if not isinstance(value, str):
        raise ApiError(400, "INVALID_PARAM", f"字段格式错误：{field}")
    cleaned = value.strip()
    if not cleaned:
        raise ApiError(400, "INVALID_PARAM", f"字段不能为空：{field}")
    if len(cleaned) > max_b64_len:
        raise ApiError(400, "INVALID_PARAM", f"字段长度超限：{field}")
    try:
        decoded = base64.b64decode(cleaned.encode("ascii"), validate=True)
    except (UnicodeEncodeError, binascii.Error, ValueError):
        raise ApiError(400, "INVALID_PARAM", f"Base64 编码格式错误：{field}")
    if base64.b64encode(decoded).decode("ascii") != cleaned:
        raise ApiError(400, "INVALID_PARAM", f"非规范 Base64 编码：{field}")
    return cleaned, decoded


def _validate_p256_public_key_b64(value: Any, field: str) -> str:
    """校验标准 91 字节未压缩 P-256 X.509 SPKI 公钥，确保坐标非零且位于曲线上。"""
    cleaned, raw = _decode_b64_strict(value, field, 256)
    if len(raw) != P256_SPKI_TOTAL_LEN or not raw.startswith(P256_SPKI_PREFIX):
        raise ApiError(400, "INVALID_PUBLIC_KEY", f"非法 P-256 公钥格式：{field}")
    x = int.from_bytes(raw[27:59], "big")
    y = int.from_bytes(raw[59:91], "big")
    if (x == 0 and y == 0) or x >= P256_P or y >= P256_P:
        raise ApiError(400, "INVALID_PUBLIC_KEY", f"非法 P-256 公钥坐标：{field}")
    if (y * y - (x * x * x - 3 * x + P256_B)) % P256_P != 0:
        raise ApiError(400, "INVALID_PUBLIC_KEY", f"公钥不在 P-256 曲线上：{field}")
    return cleaned


def _validate_envelope(raw: Any, field: str) -> dict[str, Any]:
    if not isinstance(raw, dict):
        raise ApiError(400, "INVALID_PARAM", f"密钥信封格式错误：{field}")
    eph_pub = _validate_p256_public_key_b64(raw.get("ephemeralPublicKeyB64"), f"{field}.ephemeralPublicKeyB64")
    iv_b64, iv_bytes = _decode_b64_strict(raw.get("ivB64"), f"{field}.ivB64", 64)
    if len(iv_bytes) != GCM_IV_BYTES:
        raise ApiError(400, "INVALID_PARAM", f"密钥信封 IV 长度必须为 {GCM_IV_BYTES} 字节：{field}.ivB64")
    ct_b64, ct_bytes = _decode_b64_strict(raw.get("ciphertextB64"), f"{field}.ciphertextB64", 256)
    if len(ct_bytes) != ENVELOPE_CIPHERTEXT_BYTES:
        raise ApiError(400, "INVALID_PARAM", f"密钥信封密文长度必须为 {ENVELOPE_CIPHERTEXT_BYTES} 字节：{field}.ciphertextB64")
    return {
        "ephemeralPublicKeyB64": eph_pub,
        "ivB64": iv_b64,
        "ciphertextB64": ct_b64,
    }


def _validate_payload(raw: Any, field: str) -> dict[str, Any]:
    if not isinstance(raw, dict):
        raise ApiError(400, "INVALID_PARAM", f"加密账号密文格式错误：{field}")
    iv_b64, iv_bytes = _decode_b64_strict(raw.get("ivB64"), f"{field}.ivB64", 64)
    if len(iv_bytes) != GCM_IV_BYTES:
        raise ApiError(400, "INVALID_PARAM", f"账号密文 IV 长度必须为 {GCM_IV_BYTES} 字节：{field}.ivB64")
    ct_b64, ct_bytes = _decode_b64_strict(raw.get("ciphertextB64"), f"{field}.ciphertextB64", 90000)
    if len(ct_bytes) < MIN_PAYLOAD_CIPHERTEXT_BYTES or len(ct_bytes) > MAX_PAYLOAD_CIPHERTEXT_BYTES:
        raise ApiError(400, "INVALID_PARAM", f"账号密文长度非法：{field}.ciphertextB64")
    has_face = _clean_bool(raw.get("hasFacePhotos"), f"{field}.hasFacePhotos", default=False)
    return {
        "ivB64": iv_b64,
        "ciphertextB64": ct_b64,
        "hasFacePhotos": has_face,
    }


class DormStore:
    """线程安全的 SQLite 寝室状态机存储，所有业务状态变迁在单个写锁 + 事务内原子完成。"""

    def __init__(self, db_path: Path) -> None:
        self._db_path = db_path
        self._db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._last_cleanup_ms = 0
        self._last_purge_ms = 0
        self._conn = sqlite3.connect(str(db_path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._conn.execute("PRAGMA busy_timeout=5000")
        self._conn.execute("PRAGMA journal_mode=WAL")
        self._conn.execute("PRAGMA synchronous=NORMAL")
        self._conn.execute("PRAGMA foreign_keys=ON")
        self._init_schema()

    def close(self) -> None:
        with self._lock:
            try:
                if self._conn.in_transaction:
                    self._conn.rollback()
                self._conn.execute("PRAGMA wal_checkpoint(TRUNCATE)")
            except sqlite3.Error as exc:
                sys.stderr.write(f"[WARN] wal_checkpoint on close failed: {exc!r}\n")
            self._conn.close()

    def _init_schema(self) -> None:
        with self._lock, self._conn:
            self._conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS identities (
                    member_id TEXT PRIMARY KEY,
                    auth_secret_hash TEXT NOT NULL,
                    public_key_b64 TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    masked_phone TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                );

                CREATE TABLE IF NOT EXISTS dorms (
                    dorm_id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    owner_member_id TEXT NOT NULL,
                    status TEXT NOT NULL,               -- LOBBY | ACTIVE | DISSOLVED
                    max_members INTEGER NOT NULL,
                    is_locked INTEGER NOT NULL DEFAULT 0,
                    lobby_code TEXT,
                    lobby_expires_at_ms INTEGER,
                    key_version INTEGER NOT NULL DEFAULT 0,
                    needs_key_rotation INTEGER NOT NULL DEFAULT 0,
                    membership_epoch INTEGER NOT NULL DEFAULT 1,
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                );
                CREATE INDEX IF NOT EXISTS idx_dorms_lobby_code ON dorms(lobby_code);
                CREATE INDEX IF NOT EXISTS idx_dorms_status_lobby_expires ON dorms(status, lobby_expires_at_ms);

                CREATE TABLE IF NOT EXISTS dorm_members (
                    dorm_id TEXT NOT NULL,
                    member_id TEXT NOT NULL,
                    role TEXT NOT NULL,                 -- OWNER | MEMBER
                    status TEXT NOT NULL,               -- LOBBY | ACTIVE
                    display_name TEXT NOT NULL,
                    masked_phone TEXT NOT NULL,
                    public_key_b64 TEXT NOT NULL,
                    joined_at_ms INTEGER NOT NULL,
                    PRIMARY KEY (dorm_id, member_id),
                    FOREIGN KEY (dorm_id) REFERENCES dorms(dorm_id) ON DELETE CASCADE
                );
                CREATE INDEX IF NOT EXISTS idx_dorm_members_member ON dorm_members(member_id, status);

                CREATE TABLE IF NOT EXISTS key_envelopes (
                    dorm_id TEXT NOT NULL,
                    recipient_member_id TEXT NOT NULL,
                    key_version INTEGER NOT NULL,
                    sender_member_id TEXT NOT NULL,
                    ephemeral_public_key_b64 TEXT NOT NULL,
                    iv_b64 TEXT NOT NULL,
                    ciphertext_b64 TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL,
                    PRIMARY KEY (dorm_id, recipient_member_id, key_version),
                    FOREIGN KEY (dorm_id) REFERENCES dorms(dorm_id) ON DELETE CASCADE
                );

                CREATE TABLE IF NOT EXISTS member_payloads (
                    dorm_id TEXT NOT NULL,
                    member_id TEXT NOT NULL,
                    key_version INTEGER NOT NULL,
                    payload_version INTEGER NOT NULL,
                    iv_b64 TEXT NOT NULL,
                    ciphertext_b64 TEXT NOT NULL,
                    has_face_photos INTEGER NOT NULL DEFAULT 0,
                    updated_at_ms INTEGER NOT NULL,
                    PRIMARY KEY (dorm_id, member_id),
                    FOREIGN KEY (dorm_id) REFERENCES dorms(dorm_id) ON DELETE CASCADE
                );

                CREATE TABLE IF NOT EXISTS invites (
                    token TEXT PRIMARY KEY,
                    dorm_id TEXT NOT NULL,
                    created_by TEXT NOT NULL,
                    expires_at_ms INTEGER NOT NULL,
                    is_revoked INTEGER NOT NULL DEFAULT 0,
                    created_at_ms INTEGER NOT NULL,
                    FOREIGN KEY (dorm_id) REFERENCES dorms(dorm_id) ON DELETE CASCADE
                );
                CREATE INDEX IF NOT EXISTS idx_invites_dorm ON invites(dorm_id);
                CREATE INDEX IF NOT EXISTS idx_invites_dorm_active ON invites(dorm_id, is_revoked, expires_at_ms);

                CREATE TABLE IF NOT EXISTS join_requests (
                    request_id TEXT PRIMARY KEY,
                    dorm_id TEXT NOT NULL,
                    invite_token TEXT NOT NULL,
                    applicant_member_id TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    masked_phone TEXT NOT NULL,
                    public_key_b64 TEXT NOT NULL,
                    status TEXT NOT NULL,               -- PENDING | APPROVED | REJECTED | CANCELLED | EXPIRED
                    created_at_ms INTEGER NOT NULL,
                    expires_at_ms INTEGER NOT NULL,
                    resolved_at_ms INTEGER,
                    notified_at_ms INTEGER,
                    FOREIGN KEY (dorm_id) REFERENCES dorms(dorm_id) ON DELETE CASCADE
                );
                CREATE INDEX IF NOT EXISTS idx_join_requests_dorm_status ON join_requests(dorm_id, status);
                CREATE INDEX IF NOT EXISTS idx_join_requests_applicant ON join_requests(applicant_member_id, status);
                CREATE INDEX IF NOT EXISTS idx_join_requests_status_expires ON join_requests(status, expires_at_ms);

                CREATE TABLE IF NOT EXISTS join_votes (
                    request_id TEXT NOT NULL,
                    voter_member_id TEXT NOT NULL,
                    voter_display_name TEXT NOT NULL,
                    decision TEXT NOT NULL,             -- APPROVE | REJECT
                    key_version INTEGER,
                    ephemeral_public_key_b64 TEXT,
                    iv_b64 TEXT,
                    ciphertext_b64 TEXT,
                    created_at_ms INTEGER NOT NULL,
                    PRIMARY KEY (request_id, voter_member_id),
                    FOREIGN KEY (request_id) REFERENCES join_requests(request_id) ON DELETE CASCADE
                );

                CREATE TABLE IF NOT EXISTS kick_proposals (
                    proposal_id TEXT PRIMARY KEY,
                    dorm_id TEXT NOT NULL,
                    target_member_id TEXT NOT NULL,
                    target_display_name TEXT NOT NULL,
                    target_masked_phone TEXT NOT NULL,
                    initiator_member_id TEXT NOT NULL,
                    initiator_display_name TEXT NOT NULL,
                    reason TEXT NOT NULL DEFAULT '',
                    status TEXT NOT NULL,               -- PENDING | EXECUTED | REJECTED | CANCELLED | EXPIRED
                    created_at_ms INTEGER NOT NULL,
                    expires_at_ms INTEGER NOT NULL,
                    resolved_at_ms INTEGER,
                    FOREIGN KEY (dorm_id) REFERENCES dorms(dorm_id) ON DELETE CASCADE
                );
                CREATE INDEX IF NOT EXISTS idx_kick_proposals_dorm_status ON kick_proposals(dorm_id, status);
                CREATE INDEX IF NOT EXISTS idx_kick_proposals_status_expires ON kick_proposals(status, expires_at_ms);

                CREATE TABLE IF NOT EXISTS kick_votes (
                    proposal_id TEXT NOT NULL,
                    voter_member_id TEXT NOT NULL,
                    voter_display_name TEXT NOT NULL,
                    decision TEXT NOT NULL,             -- APPROVE | REJECT
                    created_at_ms INTEGER NOT NULL,
                    PRIMARY KEY (proposal_id, voter_member_id),
                    FOREIGN KEY (proposal_id) REFERENCES kick_proposals(proposal_id) ON DELETE CASCADE
                );

                CREATE TABLE IF NOT EXISTS dorm_events (
                    event_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    dorm_id TEXT NOT NULL,
                    event_type TEXT NOT NULL,
                    summary TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL,
                    FOREIGN KEY (dorm_id) REFERENCES dorms(dorm_id) ON DELETE CASCADE
                );
                CREATE INDEX IF NOT EXISTS idx_dorm_events_dorm ON dorm_events(dorm_id, event_id DESC);
                """
            )
            # 版本化 Schema 迁移，平滑兼容已有 SQLite 库
            user_version = self._conn.execute("PRAGMA user_version").fetchone()[0]
            if user_version < 1:
                cols = {
                    row["name"]
                    for row in self._conn.execute("PRAGMA table_info(join_requests)").fetchall()
                }
                if "notified_at_ms" not in cols:
                    self._conn.execute("ALTER TABLE join_requests ADD COLUMN notified_at_ms INTEGER")
                self._conn.execute("PRAGMA user_version = 1")

    # ---------- 身份鉴权与清理 ----------

    def authenticate(
        self,
        member_id: str,
        auth_secret: str,
        *,
        allow_register: bool = False,
        public_key_b64: str | None = None,
        display_name: str | None = None,
        masked_phone: str | None = None,
        on_new_registration: Callable[[], None] | None = None,
    ) -> sqlite3.Row:
        ts = now_ms()
        with self._lock, self._conn:
            return self._authenticate_locked(
                member_id,
                auth_secret,
                ts,
                allow_register=allow_register,
                public_key_b64=public_key_b64,
                display_name=display_name,
                masked_phone=masked_phone,
                on_new_registration=on_new_registration,
            )

    def _authenticate_locked(
        self,
        member_id: Any,
        auth_secret: Any,
        ts: int,
        *,
        allow_register: bool = False,
        public_key_b64: Any = None,
        display_name: Any = None,
        masked_phone: Any = None,
        on_new_registration: Callable[[], None] | None = None,
    ) -> sqlite3.Row:
        member_id = _clean_text(member_id, "X-Member-Id", 128)
        auth_secret = _clean_text(auth_secret, "X-Member-Secret", 256)
        if allow_register and len(auth_secret) < MIN_AUTH_SECRET_LEN:
            raise ApiError(400, "INVALID_PARAM", f"X-Member-Secret 长度不能少于 {MIN_AUTH_SECRET_LEN} 位")

        # 注册类接口在查库前先做基础参数语法校验，避免通过 400 vs 401 枚举 member_id 是否已注册
        validated_pub: str | None = None
        clean_name = ""
        clean_phone = ""
        if allow_register:
            if public_key_b64 is not None:
                validated_pub = _validate_p256_public_key_b64(public_key_b64, "publicKeyB64")
            clean_name = _clean_text(display_name, "displayName", 64, required=False)
            clean_phone = _clean_text(masked_phone, "maskedPhone", 32, required=False)

        row = self._conn.execute(
            "SELECT * FROM identities WHERE member_id = ?",
            (member_id,),
        ).fetchone()
        if row is None:
            if not allow_register:
                raise ApiError(401, "UNAUTHORIZED", UNIFIED_AUTH_ERROR_MSG)
            pub = validated_pub if validated_pub is not None else _validate_p256_public_key_b64(public_key_b64, "publicKeyB64")
            name = _clean_text(display_name, "displayName", 64)
            phone = _clean_text(masked_phone, "maskedPhone", 32)
            if on_new_registration is not None:
                on_new_registration()
            secret_hash = hash_auth_secret(auth_secret)
            self._conn.execute(
                """
                INSERT INTO identities (
                    member_id, auth_secret_hash, public_key_b64, display_name, masked_phone,
                    created_at_ms, updated_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (member_id, secret_hash, pub, name, phone, ts, ts),
            )
            return self._conn.execute(
                "SELECT * FROM identities WHERE member_id = ?",
                (member_id,),
            ).fetchone()

        if not verify_auth_secret(row["auth_secret_hash"], auth_secret):
            raise ApiError(401, "UNAUTHORIZED", UNIFIED_AUTH_ERROR_MSG)

        updates: dict[str, Any] = {}
        # 机会式将历史无盐 64 hex 哈希升级为 v2 随机盐 HMAC-SHA256
        if not row["auth_secret_hash"].startswith("v2$"):
            updates["auth_secret_hash"] = hash_auth_secret(auth_secret)

        if not allow_register:
            clean_name = _clean_text(display_name, "displayName", 64, required=False)
            clean_phone = _clean_text(masked_phone, "maskedPhone", 32, required=False)
            if public_key_b64 is not None:
                validated_pub = _validate_p256_public_key_b64(public_key_b64, "publicKeyB64")

        wants_pub_change = validated_pub is not None and validated_pub != row["public_key_b64"]
        wants_name_change = bool(clean_name) and clean_name != row["display_name"]
        wants_phone_change = bool(clean_phone) and clean_phone != row["masked_phone"]

        if wants_pub_change or wants_name_change or wants_phone_change:
            in_dorm = self._conn.execute(
                """
                SELECT 1
                FROM dorm_members dm
                JOIN dorms d ON d.dorm_id = dm.dorm_id
                WHERE dm.member_id = ?
                  AND (d.status = 'ACTIVE' OR (d.status = 'LOBBY' AND d.lobby_expires_at_ms > ?))
                """,
                (member_id, ts),
            ).fetchone()
            has_pending_join = self._conn.execute(
                """
                SELECT 1 FROM join_requests
                WHERE applicant_member_id = ? AND status = 'PENDING' AND expires_at_ms > ?
                """,
                (member_id, ts),
            ).fetchone()
            is_identity_locked = in_dorm is not None or has_pending_join is not None
            if wants_pub_change:
                if is_identity_locked:
                    raise ApiError(409, "PUBLIC_KEY_LOCKED", "已在寝室中或存在待审批入寝申请，不能直接变更设备公钥")
                updates["public_key_b64"] = validated_pub
            if wants_name_change or wants_phone_change:
                if is_identity_locked:
                    raise ApiError(409, "PROFILE_LOCKED", "已在寝室中或存在待审批入寝申请，不能直接变更绑定账号与身份资料")
                if wants_name_change:
                    updates["display_name"] = clean_name
                if wants_phone_change:
                    updates["masked_phone"] = clean_phone

        if updates:
            updates["updated_at_ms"] = ts
            set_clause = ", ".join(f"{k} = ?" for k in updates)
            self._conn.execute(
                f"UPDATE identities SET {set_clause} WHERE member_id = ?",
                (*updates.values(), member_id),
            )
            row = self._conn.execute(
                "SELECT * FROM identities WHERE member_id = ?",
                (member_id,),
            ).fetchone()
        return row

    def _cleanup_expired_locked(self, ts: int, *, force: bool = True, standalone_commit: bool = True) -> None:
        if not force and (ts - self._last_cleanup_ms) < CLEANUP_THROTTLE_MS:
            return

        # 1) 清理超时未封口的大厅（不泄露任何账号数据）
        self._conn.execute(
            "DELETE FROM dorms WHERE status = 'LOBBY' AND lobby_expires_at_ms <= ?",
            (ts,),
        )

        # 2) 超时入寝申请清空 join_votes 中遗留的密钥信封密文，并将申请置为 EXPIRED（单语句 O(1) 参数，避免 IN 上限）
        self._conn.execute(
            """
            UPDATE join_votes
            SET ephemeral_public_key_b64 = NULL, iv_b64 = NULL, ciphertext_b64 = NULL
            WHERE request_id IN (
                SELECT request_id FROM join_requests
                WHERE status = 'PENDING' AND expires_at_ms <= ?
            )
            """,
            (ts,),
        )
        self._conn.execute(
            """
            UPDATE join_requests
            SET status = 'EXPIRED', resolved_at_ms = ?
            WHERE status = 'PENDING' AND expires_at_ms <= ?
            """,
            (ts, ts),
        )

        # 3) 超时踢人提案置为 EXPIRED
        self._conn.execute(
            """
            UPDATE kick_proposals
            SET status = 'EXPIRED', resolved_at_ms = ?
            WHERE status = 'PENDING' AND expires_at_ms <= ?
            """,
            (ts, ts),
        )

        # 4) 定期物理清理超过保留期的终结历史记录，避免 SQLite 表无限增长
        ran_purge = False
        if (ts - self._last_purge_ms) >= PURGE_INTERVAL_MS:
            ran_purge = True
            purge_cutoff = ts - PURGE_RETENTION_MS
            self._conn.execute(
                "DELETE FROM invites WHERE (is_revoked = 1 OR expires_at_ms <= ?) AND expires_at_ms <= ?",
                (ts, purge_cutoff),
            )
            self._conn.execute(
                "DELETE FROM join_requests WHERE status != 'PENDING' AND COALESCE(resolved_at_ms, expires_at_ms) <= ?",
                (purge_cutoff,),
            )
            self._conn.execute(
                "DELETE FROM kick_proposals WHERE status != 'PENDING' AND COALESCE(resolved_at_ms, expires_at_ms) <= ?",
                (purge_cutoff,),
            )

        if standalone_commit and self._conn.in_transaction:
            # 独立提交清理结果，防止调用方后续抛 ApiError 回滚导致清理丢失与内存节流时间戳脱节
            self._conn.commit()
        self._last_cleanup_ms = ts
        if ran_purge:
            self._last_purge_ms = ts

    def _append_event_locked(self, dorm_id: str, event_type: str, summary: str, ts: int) -> None:
        self._conn.execute(
            "INSERT INTO dorm_events (dorm_id, event_type, summary, created_at_ms) VALUES (?, ?, ?, ?)",
            (dorm_id, event_type, summary, ts),
        )
        self._conn.execute(
            """
            DELETE FROM dorm_events
            WHERE dorm_id = ?
              AND event_id NOT IN (
                  SELECT event_id FROM dorm_events WHERE dorm_id = ? ORDER BY event_id DESC LIMIT ?
              )
            """,
            (dorm_id, dorm_id, MAX_EVENTS_PER_DORM),
        )

    def _ensure_not_in_other_dorm_locked(self, member_id: str, allowed_dorm_id: str | None = None) -> None:
        existing = self._conn.execute(
            """
            SELECT dm.dorm_id, d.name, d.status
            FROM dorm_members dm
            JOIN dorms d ON d.dorm_id = dm.dorm_id
            WHERE dm.member_id = ? AND d.status IN ('LOBBY', 'ACTIVE')
            """,
            (member_id,),
        ).fetchone()
        if existing is not None and existing["dorm_id"] != allowed_dorm_id:
            raise ApiError(409, "ALREADY_IN_DORM", f"你当前已在寝室「{existing['name']}」中，每人仅限加入 1 个寝室")

        pending = self._conn.execute(
            """
            SELECT jr.dorm_id, d.name
            FROM join_requests jr
            JOIN dorms d ON d.dorm_id = jr.dorm_id
            WHERE jr.applicant_member_id = ? AND jr.status = 'PENDING'
            """,
            (member_id,),
        ).fetchone()
        if pending is not None and pending["dorm_id"] != allowed_dorm_id:
            raise ApiError(409, "PENDING_JOIN_EXISTS", f"你已向寝室「{pending['name']}」提交申请，请先撤回或等待审批")

    def _generate_unique_lobby_code_locked(self) -> str:
        for _ in range(40):
            code = f"{secrets.randbelow(900000) + 100000:06d}"
            exists = self._conn.execute(
                "SELECT 1 FROM dorms WHERE status = 'LOBBY' AND lobby_code = ?",
                (code,),
            ).fetchone()
            if exists is None:
                return code
        raise ApiError(503, "CODE_EXHAUSTED", "当前建寝码繁忙，请稍后重试")

    def _get_active_member_locked(self, dorm_id: str, member_id: str) -> sqlite3.Row:
        row = self._conn.execute(
            """
            SELECT dm.*, d.status AS dorm_status, d.owner_member_id, d.max_members,
                   d.is_locked, d.key_version, d.needs_key_rotation, d.membership_epoch, d.name AS dorm_name
            FROM dorm_members dm
            JOIN dorms d ON d.dorm_id = dm.dorm_id
            WHERE dm.dorm_id = ? AND dm.member_id = ? AND dm.status = 'ACTIVE' AND d.status = 'ACTIVE'
            """,
            (dorm_id, member_id),
        ).fetchone()
        if row is None:
            raise ApiError(403, "NOT_ACTIVE_MEMBER", "你已不在该寝室中或寝室已解散")
        return row

    # ---------- 面对面建寝室（1 / 3 / 5 分钟大厅） ----------

    def create_lobby_with_auth(
        self,
        member_id: Any,
        auth_secret: Any,
        *,
        public_key_b64: Any,
        display_name: Any,
        masked_phone: Any,
        dorm_name: Any,
        max_members: Any,
        ttl_minutes: Any,
        on_new_registration: Callable[[], None] | None = None,
    ) -> dict[str, Any]:
        dorm_name = _clean_text(dorm_name, "dormName", 40)
        max_members = _clean_int(max_members, "maxMembers", MIN_MAX_MEMBERS, MAX_MAX_MEMBERS)
        ttl_minutes = _clean_int(ttl_minutes, "ttlMinutes", 1, 5)
        if ttl_minutes not in ALLOWED_LOBBY_TTL_MINUTES:
            raise ApiError(400, "INVALID_PARAM", "面对面建寝倒计时仅支持 1、3 或 5 分钟")
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            identity = self._authenticate_locked(
                member_id,
                auth_secret,
                ts,
                allow_register=True,
                public_key_b64=public_key_b64,
                display_name=display_name,
                masked_phone=masked_phone,
                on_new_registration=on_new_registration,
            )
            return self._create_lobby_locked(identity, dorm_name, max_members, ttl_minutes, ts)

    def create_lobby(
        self,
        identity: sqlite3.Row,
        dorm_name: str,
        max_members: int,
        ttl_minutes: int,
    ) -> dict[str, Any]:
        dorm_name = _clean_text(dorm_name, "dormName", 40)
        max_members = _clean_int(max_members, "maxMembers", MIN_MAX_MEMBERS, MAX_MAX_MEMBERS)
        ttl_minutes = _clean_int(ttl_minutes, "ttlMinutes", 1, 5)
        if ttl_minutes not in ALLOWED_LOBBY_TTL_MINUTES:
            raise ApiError(400, "INVALID_PARAM", "面对面建寝倒计时仅支持 1、3 或 5 分钟")
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            return self._create_lobby_locked(identity, dorm_name, max_members, ttl_minutes, ts)

    def _create_lobby_locked(
        self,
        identity: sqlite3.Row,
        dorm_name: str,
        max_members: int,
        ttl_minutes: int,
        ts: int,
    ) -> dict[str, Any]:
        self._ensure_not_in_other_dorm_locked(identity["member_id"])
        dorm_id = f"dorm_{secrets.token_hex(12)}"
        lobby_code = self._generate_unique_lobby_code_locked()
        expires_at = ts + ttl_minutes * 60 * 1000
        self._conn.execute(
            """
            INSERT INTO dorms (
                dorm_id, name, owner_member_id, status, max_members, is_locked,
                lobby_code, lobby_expires_at_ms, key_version, needs_key_rotation,
                membership_epoch, created_at_ms, updated_at_ms
            ) VALUES (?, ?, ?, 'LOBBY', ?, 0, ?, ?, 0, 0, 1, ?, ?)
            """,
            (dorm_id, dorm_name, identity["member_id"], max_members, lobby_code, expires_at, ts, ts),
        )
        self._conn.execute(
            """
            INSERT INTO dorm_members (
                dorm_id, member_id, role, status, display_name, masked_phone, public_key_b64, joined_at_ms
            ) VALUES (?, ?, 'OWNER', 'LOBBY', ?, ?, ?, ?)
            """,
            (
                dorm_id,
                identity["member_id"],
                identity["display_name"],
                identity["masked_phone"],
                identity["public_key_b64"],
                ts,
            ),
        )
        return self._build_state_for_member_locked(identity["member_id"], ts)

    def join_lobby_with_auth(
        self,
        member_id: Any,
        auth_secret: Any,
        *,
        public_key_b64: Any,
        display_name: Any,
        masked_phone: Any,
        lobby_code: Any,
        on_new_registration: Callable[[], None] | None = None,
    ) -> dict[str, Any]:
        lobby_code = _clean_text(lobby_code, "lobbyCode", 16)
        if not _LOBBY_CODE_RE.fullmatch(lobby_code):
            raise ApiError(400, "INVALID_LOBBY_CODE", "请输入 6 位数字建寝码")
        clean_member_id = _clean_text(member_id, "X-Member-Id", 128)
        ts = now_ms()
        clean_auth_secret = _clean_text(auth_secret, "X-Member-Secret", 256)
        if len(clean_auth_secret) < MIN_AUTH_SECRET_LEN:
            raise ApiError(400, "INVALID_PARAM", f"X-Member-Secret 长度不能少于 {MIN_AUTH_SECRET_LEN} 位")
        _validate_p256_public_key_b64(public_key_b64, "publicKeyB64")
        _clean_text(display_name, "displayName", 64)
        _clean_text(masked_phone, "maskedPhone", 32)
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            existing_identity = self._conn.execute(
                "SELECT auth_secret_hash FROM identities WHERE member_id = ?",
                (clean_member_id,),
            ).fetchone()
            # 未注册或口令错误时统一先校验建寝码有效，避免污染 identities 表或通过 404 vs 401 枚举 member_id
            if existing_identity is None or not verify_auth_secret(existing_identity["auth_secret_hash"], clean_auth_secret):
                dorm = self._conn.execute(
                    "SELECT * FROM dorms WHERE status = 'LOBBY' AND lobby_code = ? AND lobby_expires_at_ms > ?",
                    (lobby_code, ts),
                ).fetchone()
                if dorm is None:
                    raise ApiError(404, "LOBBY_NOT_FOUND", "建寝码无效或已过期")
                if existing_identity is not None:
                    raise ApiError(401, "UNAUTHORIZED", UNIFIED_AUTH_ERROR_MSG)
                count = self._conn.execute(
                    "SELECT COUNT(*) AS c FROM dorm_members WHERE dorm_id = ?",
                    (dorm["dorm_id"],),
                ).fetchone()["c"]
                if count >= dorm["max_members"]:
                    raise ApiError(409, "DORM_FULL", "该寝室人数已满")
            identity = self._authenticate_locked(
                clean_member_id,
                clean_auth_secret,
                ts,
                allow_register=True,
                public_key_b64=public_key_b64,
                display_name=display_name,
                masked_phone=masked_phone,
                on_new_registration=on_new_registration,
            )
            return self._join_lobby_locked(identity, lobby_code, ts)

    def join_lobby(self, identity: sqlite3.Row, lobby_code: str) -> dict[str, Any]:
        lobby_code = _clean_text(lobby_code, "lobbyCode", 16)
        if not _LOBBY_CODE_RE.fullmatch(lobby_code):
            raise ApiError(400, "INVALID_LOBBY_CODE", "请输入 6 位数字建寝码")
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            return self._join_lobby_locked(identity, lobby_code, ts)

    def _join_lobby_locked(self, identity: sqlite3.Row, lobby_code: str, ts: int) -> dict[str, Any]:
        # 先检查调用方自身是否已在寝室或有待审批申请（仅对同一有效大厅幂等放行），消除 409/404 存在性预言机
        own_dorm = self._conn.execute(
            """
            SELECT dm.dorm_id, d.name, d.status, d.lobby_code, d.lobby_expires_at_ms
            FROM dorm_members dm
            JOIN dorms d ON d.dorm_id = dm.dorm_id
            WHERE dm.member_id = ? AND d.status IN ('LOBBY', 'ACTIVE')
            """,
            (identity["member_id"],),
        ).fetchone()
        if own_dorm is not None:
            if (
                own_dorm["status"] == "LOBBY"
                and own_dorm["lobby_code"] == lobby_code
                and (own_dorm["lobby_expires_at_ms"] or 0) > ts
            ):
                return self._build_state_for_member_locked(identity["member_id"], ts)
            raise ApiError(409, "ALREADY_IN_DORM", f"你当前已在寝室「{own_dorm['name']}」中，每人仅限加入 1 个寝室")

        self._ensure_not_in_other_dorm_locked(identity["member_id"])

        dorm = self._conn.execute(
            "SELECT * FROM dorms WHERE status = 'LOBBY' AND lobby_code = ? AND lobby_expires_at_ms > ?",
            (lobby_code, ts),
        ).fetchone()
        if dorm is None:
            raise ApiError(404, "LOBBY_NOT_FOUND", "建寝码无效或已过期")

        count = self._conn.execute(
            "SELECT COUNT(*) AS c FROM dorm_members WHERE dorm_id = ?",
            (dorm["dorm_id"],),
        ).fetchone()["c"]
        if count >= dorm["max_members"]:
            raise ApiError(409, "DORM_FULL", "该寝室人数已满")
        self._conn.execute(
            """
            INSERT INTO dorm_members (
                dorm_id, member_id, role, status, display_name, masked_phone, public_key_b64, joined_at_ms
            ) VALUES (?, ?, 'MEMBER', 'LOBBY', ?, ?, ?, ?)
            """,
            (
                dorm["dorm_id"],
                identity["member_id"],
                identity["display_name"],
                identity["masked_phone"],
                identity["public_key_b64"],
                ts,
            ),
        )
        self._conn.execute("UPDATE dorms SET updated_at_ms = ? WHERE dorm_id = ?", (ts, dorm["dorm_id"]))
        return self._build_state_for_member_locked(identity["member_id"], ts)

    def lobby_kick(self, identity: sqlite3.Row, dorm_id: str, target_member_id: str) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        target_member_id = _clean_text(target_member_id, "targetMemberId", 128)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            dorm = self._conn.execute(
                "SELECT * FROM dorms WHERE dorm_id = ? AND status = 'LOBBY'",
                (dorm_id,),
            ).fetchone()
            if dorm is None:
                raise ApiError(404, "LOBBY_NOT_FOUND", "建寝大厅不存在或已过期")
            if dorm["owner_member_id"] != identity["member_id"]:
                raise ApiError(403, "FORBIDDEN", "仅发起人可在建寝大厅中移除成员")
            if target_member_id == identity["member_id"]:
                raise ApiError(400, "INVALID_PARAM", "不能移除自己，如需放弃请取消建寝")
            deleted = self._conn.execute(
                "DELETE FROM dorm_members WHERE dorm_id = ? AND member_id = ? AND status = 'LOBBY'",
                (dorm_id, target_member_id),
            ).rowcount
            if deleted == 0:
                raise ApiError(404, "MEMBER_NOT_FOUND", "该成员不在大厅中")
            self._conn.execute("UPDATE dorms SET updated_at_ms = ? WHERE dorm_id = ?", (ts, dorm_id))
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def leave_or_cancel_lobby(self, identity: sqlite3.Row, dorm_id: str) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            dorm = self._conn.execute(
                "SELECT * FROM dorms WHERE dorm_id = ? AND status = 'LOBBY'",
                (dorm_id,),
            ).fetchone()
            if dorm is None:
                # 大厅可能已被并发封口或过期，始终返回调用方真实当前状态避免前后端脱节
                return self._build_state_for_member_locked(identity["member_id"], ts)
            if dorm["owner_member_id"] == identity["member_id"]:
                self._conn.execute("DELETE FROM dorms WHERE dorm_id = ?", (dorm_id,))
            else:
                self._conn.execute(
                    "DELETE FROM dorm_members WHERE dorm_id = ? AND member_id = ? AND status = 'LOBBY'",
                    (dorm_id, identity["member_id"]),
                )
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def seal_lobby(
        self,
        identity: sqlite3.Row,
        dorm_id: str,
        expected_member_ids: list[str],
        key_envelopes: dict[str, Any],
        creator_payload: dict[str, Any],
        expected_member_public_keys: dict[str, str] | None = None,
    ) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        if not isinstance(expected_member_ids, list) or not expected_member_ids:
            raise ApiError(400, "INVALID_PARAM", "缺少确认成员名单 expectedMemberIds")
        cleaned_expected_ids = [_clean_text(m, "expectedMemberIds[]", 128) for m in expected_member_ids]
        expected_set = set(cleaned_expected_ids)
        if len(expected_set) != len(cleaned_expected_ids):
            raise ApiError(400, "INVALID_PARAM", "expectedMemberIds 包含重复成员")
        if not isinstance(key_envelopes, dict):
            raise ApiError(400, "INVALID_PARAM", "缺少密钥信封 keyEnvelopes")
        if expected_member_public_keys is not None and not isinstance(expected_member_public_keys, dict):
            raise ApiError(400, "INVALID_PARAM", "expectedMemberPublicKeys 格式错误")
        validated_payload = _validate_payload(creator_payload, "creatorPayload")

        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            dorm = self._conn.execute(
                "SELECT * FROM dorms WHERE dorm_id = ? AND status = 'LOBBY'",
                (dorm_id,),
            ).fetchone()
            if dorm is None:
                raise ApiError(404, "LOBBY_NOT_FOUND", "建寝大厅不存在或已超时过期")
            if dorm["owner_member_id"] != identity["member_id"]:
                raise ApiError(403, "FORBIDDEN", "仅发起人可确认名单并创建寝室")

            current_members = self._conn.execute(
                "SELECT member_id, public_key_b64 FROM dorm_members WHERE dorm_id = ? AND status = 'LOBBY'",
                (dorm_id,),
            ).fetchall()
            current_pk_map = {row["member_id"]: row["public_key_b64"] for row in current_members}
            current_set = set(current_pk_map.keys())
            # 防 TOCTOU 竞争：确认瞬间有新人闯入大厅时拒绝封口，让发起人重新核对名单
            if current_set != expected_set:
                raise ApiError(409, "LOBBY_MEMBERS_CHANGED", "大厅成员名单刚发生变化，请重新核对后再确认")

            if expected_member_public_keys is not None:
                if set(expected_member_public_keys.keys()) != current_set:
                    raise ApiError(409, "LOBBY_MEMBERS_CHANGED", "大厅成员公钥列表与当前成员不一致，请重新核对")
                for mid in current_set:
                    expected_pk = _validate_p256_public_key_b64(
                        expected_member_public_keys[mid],
                        f"expectedMemberPublicKeys.{mid}",
                    )
                    if expected_pk != current_pk_map[mid]:
                        raise ApiError(409, "LOBBY_MEMBERS_CHANGED", "大厅成员公钥刚发生变化，请重新核对后再确认")

            if set(key_envelopes.keys()) != current_set:
                raise ApiError(400, "MISSING_ENVELOPE", "密钥信封成员集合必须与大厅成员完全一致")
            validated_envelopes: dict[str, dict[str, Any]] = {}
            for mid in current_set:
                validated_envelopes[mid] = _validate_envelope(key_envelopes[mid], f"keyEnvelopes.{mid}")

            is_locked = 1 if len(current_set) >= dorm["max_members"] else 0
            self._conn.execute(
                """
                UPDATE dorms
                SET status = 'ACTIVE', is_locked = ?, lobby_code = NULL, lobby_expires_at_ms = NULL,
                    key_version = 1, needs_key_rotation = 0, membership_epoch = membership_epoch + 1,
                    updated_at_ms = ?
                WHERE dorm_id = ?
                """,
                (is_locked, ts, dorm_id),
            )
            self._conn.execute(
                "UPDATE dorm_members SET status = 'ACTIVE' WHERE dorm_id = ? AND status = 'LOBBY'",
                (dorm_id,),
            )
            for mid, env in validated_envelopes.items():
                self._conn.execute(
                    """
                    INSERT OR REPLACE INTO key_envelopes (
                        dorm_id, recipient_member_id, key_version, sender_member_id,
                        ephemeral_public_key_b64, iv_b64, ciphertext_b64, created_at_ms
                    ) VALUES (?, ?, 1, ?, ?, ?, ?, ?)
                    """,
                    (
                        dorm_id,
                        mid,
                        identity["member_id"],
                        env["ephemeralPublicKeyB64"],
                        env["ivB64"],
                        env["ciphertextB64"],
                        ts,
                    ),
                )
            self._conn.execute(
                """
                INSERT OR REPLACE INTO member_payloads (
                    dorm_id, member_id, key_version, payload_version, iv_b64, ciphertext_b64,
                    has_face_photos, updated_at_ms
                ) VALUES (?, ?, 1, 1, ?, ?, ?, ?)
                """,
                (
                    dorm_id,
                    identity["member_id"],
                    validated_payload["ivB64"],
                    validated_payload["ciphertextB64"],
                    1 if validated_payload["hasFacePhotos"] else 0,
                    ts,
                ),
            )
            self._append_event_locked(
                dorm_id,
                "DORM_CREATED",
                f"{identity['display_name']} 确认名单并完成建寝（首批共 {len(current_set)} 人）",
                ts,
            )
            return self._build_state_for_member_locked(identity["member_id"], ts)

    # ---------- 短时效邀请码与补录过半审批 ----------

    def create_invite(self, identity: sqlite3.Row, dorm_id: str, ttl_minutes: int) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        ttl_minutes = _clean_int(ttl_minutes, "ttlMinutes", MIN_INVITE_TTL_MINUTES, MAX_INVITE_TTL_MINUTES)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            member = self._get_active_member_locked(dorm_id, identity["member_id"])
            if member["is_locked"]:
                raise ApiError(409, "DORM_LOCKED", "寝室当前已锁定，请先由室长解锁招新或提高人数上限")
            active_count = self._conn.execute(
                "SELECT COUNT(*) AS c FROM dorm_members WHERE dorm_id = ? AND status = 'ACTIVE'",
                (dorm_id,),
            ).fetchone()["c"]
            if active_count >= member["max_members"]:
                raise ApiError(409, "DORM_FULL", "寝室人数已满，无法生成邀请码")
            # 同一寝室仅保留最新有效邀请码，作废旧码减少泄露面
            self._conn.execute(
                "UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0",
                (dorm_id,),
            )
            token = secrets.token_urlsafe(18)
            expires_at = ts + ttl_minutes * 60 * 1000
            self._conn.execute(
                """
                INSERT INTO invites (token, dorm_id, created_by, expires_at_ms, is_revoked, created_at_ms)
                VALUES (?, ?, ?, ?, 0, ?)
                """,
                (token, dorm_id, identity["member_id"], expires_at, ts),
            )
            self._append_event_locked(
                dorm_id,
                "INVITE_CREATED",
                f"{identity['display_name']} 生成了 {ttl_minutes} 分钟有效的临时入寝二维码",
                ts,
            )
            return {
                "dormId": dorm_id,
                "inviteToken": token,
                "inviteUrl": f"starsign://dorm-join?dormId={urllib.parse.quote(dorm_id)}&token={urllib.parse.quote(token)}",
                "expiresAtMs": expires_at,
                "createdByName": identity["display_name"],
            }

    def revoke_invites(self, identity: sqlite3.Row, dorm_id: str) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            self._get_active_member_locked(dorm_id, identity["member_id"])
            self._conn.execute(
                "UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0",
                (dorm_id,),
            )
            self._append_event_locked(
                dorm_id,
                "INVITE_REVOKED",
                f"{identity['display_name']} 手动关闭了当前临时邀请二维码",
                ts,
            )
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def _validate_invite_locked(self, dorm_id: str, invite_token: str, ts: int) -> tuple[sqlite3.Row, sqlite3.Row]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        invite_token = _clean_text(invite_token, "inviteToken", 128)
        invite = self._conn.execute(
            """
            SELECT * FROM invites
            WHERE token = ? AND dorm_id = ? AND is_revoked = 0 AND expires_at_ms > ?
            """,
            (invite_token, dorm_id, ts),
        ).fetchone()
        if invite is None:
            raise ApiError(404, "INVITE_INVALID", "邀请二维码无效、已被关闭或已过期")
        dorm = self._conn.execute(
            "SELECT * FROM dorms WHERE dorm_id = ? AND status = 'ACTIVE'",
            (dorm_id,),
        ).fetchone()
        if dorm is None:
            raise ApiError(404, "DORM_NOT_FOUND", "寝室不存在或已解散")
        if dorm["is_locked"]:
            raise ApiError(409, "DORM_LOCKED", "该寝室已锁定，暂不接受新成员申请")
        return dorm, invite

    def preview_invite(self, dorm_id: str, invite_token: str) -> dict[str, Any]:
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            dorm, invite = self._validate_invite_locked(dorm_id, invite_token, ts)
            members = self._conn.execute(
                """
                SELECT member_id, display_name, masked_phone, role
                FROM dorm_members
                WHERE dorm_id = ? AND status = 'ACTIVE'
                ORDER BY joined_at_ms ASC
                """,
                (dorm["dorm_id"],),
            ).fetchall()
            if len(members) >= dorm["max_members"]:
                raise ApiError(409, "DORM_FULL", "该寝室人数已满")
            owner_name = next((m["display_name"] for m in members if m["member_id"] == dorm["owner_member_id"]), "")
            return {
                "dormId": dorm["dorm_id"],
                "dormName": dorm["name"],
                "ownerName": owner_name,
                "memberCount": len(members),
                "maxMembers": dorm["max_members"],
                "requiredApprovals": approval_threshold(len(members)),
                "expiresAtMs": invite["expires_at_ms"],
                "members": [
                    {
                        "memberId": m["member_id"],
                        "displayName": m["display_name"],
                        "maskedPhone": m["masked_phone"],
                        "role": m["role"],
                    }
                    for m in members
                ],
            }

    def apply_invite_with_auth(
        self,
        member_id: Any,
        auth_secret: Any,
        *,
        public_key_b64: Any,
        display_name: Any,
        masked_phone: Any,
        dorm_id: Any,
        invite_token: Any,
        on_new_registration: Callable[[], None] | None = None,
    ) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        invite_token = _clean_text(invite_token, "inviteToken", 128)
        clean_member_id = _clean_text(member_id, "X-Member-Id", 128)
        clean_auth_secret = _clean_text(auth_secret, "X-Member-Secret", 256)
        if len(clean_auth_secret) < MIN_AUTH_SECRET_LEN:
            raise ApiError(400, "INVALID_PARAM", f"X-Member-Secret 长度不能少于 {MIN_AUTH_SECRET_LEN} 位")
        _validate_p256_public_key_b64(public_key_b64, "publicKeyB64")
        _clean_text(display_name, "displayName", 64)
        _clean_text(masked_phone, "maskedPhone", 32)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            existing_identity = self._conn.execute(
                "SELECT auth_secret_hash FROM identities WHERE member_id = ?",
                (clean_member_id,),
            ).fetchone()
            # 未注册或口令错误时统一先校验邀请码，避免污染 identities 表或通过 404 vs 401 枚举 member_id
            if existing_identity is None or not verify_auth_secret(existing_identity["auth_secret_hash"], clean_auth_secret):
                dorm, _invite = self._validate_invite_locked(dorm_id, invite_token, ts)
                if existing_identity is not None:
                    raise ApiError(401, "UNAUTHORIZED", UNIFIED_AUTH_ERROR_MSG)
                active_count = self._conn.execute(
                    "SELECT COUNT(*) AS c FROM dorm_members WHERE dorm_id = ? AND status = 'ACTIVE'",
                    (dorm["dorm_id"],),
                ).fetchone()["c"]
                if active_count >= dorm["max_members"]:
                    raise ApiError(409, "DORM_FULL", "该寝室人数已满")
                pending_count = self._conn.execute(
                    "SELECT COUNT(*) AS c FROM join_requests WHERE dorm_id = ? AND status = 'PENDING' AND expires_at_ms > ?",
                    (dorm["dorm_id"], ts),
                ).fetchone()["c"]
                if pending_count >= MAX_PENDING_JOINS_PER_DORM:
                    raise ApiError(429, "TOO_MANY_PENDING_REQUESTS", "该寝室待审批申请已达上限，请等待室友处理后再试")
            identity = self._authenticate_locked(
                clean_member_id,
                clean_auth_secret,
                ts,
                allow_register=True,
                public_key_b64=public_key_b64,
                display_name=display_name,
                masked_phone=masked_phone,
                on_new_registration=on_new_registration,
            )
            return self._apply_invite_locked(identity, dorm_id, invite_token, ts)

    def apply_invite(self, identity: sqlite3.Row, dorm_id: str, invite_token: str) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        invite_token = _clean_text(invite_token, "inviteToken", 128)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            return self._apply_invite_locked(identity, dorm_id, invite_token, ts)

    def _apply_invite_locked(
        self,
        identity: sqlite3.Row,
        dorm_id: str,
        invite_token: str,
        ts: int,
    ) -> dict[str, Any]:
        self._ensure_not_in_other_dorm_locked(identity["member_id"], allowed_dorm_id=dorm_id)
        dorm, invite = self._validate_invite_locked(dorm_id, invite_token, ts)
        already_member = self._conn.execute(
            "SELECT 1 FROM dorm_members WHERE dorm_id = ? AND member_id = ?",
            (dorm["dorm_id"], identity["member_id"]),
        ).fetchone()
        if already_member is not None:
            raise ApiError(409, "ALREADY_MEMBER", "你已经是该寝室的成员")
        active_count = self._conn.execute(
            "SELECT COUNT(*) AS c FROM dorm_members WHERE dorm_id = ? AND status = 'ACTIVE'",
            (dorm["dorm_id"],),
        ).fetchone()["c"]
        if active_count >= dorm["max_members"]:
            raise ApiError(409, "DORM_FULL", "该寝室人数已满")

        rejected_same = self._conn.execute(
            """
            SELECT 1 FROM join_requests
            WHERE dorm_id = ? AND invite_token = ? AND applicant_member_id = ? AND status = 'REJECTED'
            """,
            (dorm["dorm_id"], invite["token"], identity["member_id"]),
        ).fetchone()
        if rejected_same is not None:
            raise ApiError(403, "REQUEST_REJECTED", "本次邀请的入寝申请已被室友拦截，如需重试请由室友重新生成邀请码")

        existing_req = self._conn.execute(
            """
            SELECT request_id FROM join_requests
            WHERE dorm_id = ? AND applicant_member_id = ? AND status = 'PENDING'
            """,
            (dorm["dorm_id"], identity["member_id"]),
        ).fetchone()
        if existing_req is None:
            pending_count = self._conn.execute(
                "SELECT COUNT(*) AS c FROM join_requests WHERE dorm_id = ? AND status = 'PENDING' AND expires_at_ms > ?",
                (dorm["dorm_id"], ts),
            ).fetchone()["c"]
            if pending_count >= MAX_PENDING_JOINS_PER_DORM:
                raise ApiError(429, "TOO_MANY_PENDING_REQUESTS", "该寝室待审批申请已达上限，请等待室友处理后再试")
            request_id = f"req_{secrets.token_hex(10)}"
            self._conn.execute(
                """
                INSERT INTO join_requests (
                    request_id, dorm_id, invite_token, applicant_member_id, display_name,
                    masked_phone, public_key_b64, status, created_at_ms, expires_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)
                """,
                (
                    request_id,
                    dorm["dorm_id"],
                    invite["token"],
                    identity["member_id"],
                    identity["display_name"],
                    identity["masked_phone"],
                    identity["public_key_b64"],
                    ts,
                    ts + REQUEST_TTL_MS,
                ),
            )
            self._append_event_locked(
                dorm["dorm_id"],
                "JOIN_REQUESTED",
                f"{identity['display_name']}（{identity['masked_phone']}）申请加入寝室，等待过半数室友同意",
                ts,
            )
        return self._build_state_for_member_locked(identity["member_id"], ts)

    def cancel_join_request(self, identity: sqlite3.Row, request_id: str) -> dict[str, Any]:
        request_id = _clean_text(request_id, "requestId", 128)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            req = self._conn.execute(
                "SELECT * FROM join_requests WHERE request_id = ? AND applicant_member_id = ?",
                (request_id, identity["member_id"]),
            ).fetchone()
            if req is not None and req["status"] == "PENDING":
                self._conn.execute(
                    "UPDATE join_requests SET status = 'CANCELLED', resolved_at_ms = ? WHERE request_id = ?",
                    (ts, request_id),
                )
                self._conn.execute("DELETE FROM join_votes WHERE request_id = ?", (request_id,))
                self._append_event_locked(
                    req["dorm_id"],
                    "JOIN_CANCELLED",
                    f"{identity['display_name']} 撤回了入寝申请",
                    ts,
                )
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def vote_join_request(
        self,
        identity: sqlite3.Row,
        dorm_id: str,
        request_id: str,
        decision: str,
        key_version: int | None,
        key_envelope: dict[str, Any] | None,
    ) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        request_id = _clean_text(request_id, "requestId", 128)
        decision = _clean_text(decision, "decision", 16).upper()
        if decision not in {"APPROVE", "REJECT"}:
            raise ApiError(400, "INVALID_PARAM", "decision 仅支持 APPROVE 或 REJECT")

        ts = now_ms()
        applicant_already_in_dorm = False
        result: dict[str, Any] | None = None
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            voter = self._get_active_member_locked(dorm_id, identity["member_id"])
            req = self._conn.execute(
                "SELECT * FROM join_requests WHERE request_id = ? AND dorm_id = ?",
                (request_id, dorm_id),
            ).fetchone()
            if req is None:
                raise ApiError(404, "REQUEST_NOT_FOUND", "该入寝申请不存在")
            if req["status"] != "PENDING":
                raise ApiError(409, "REQUEST_RESOLVED", "该入寝申请已处理完毕")

            if decision == "REJECT":
                # 一票否决（不认识 / 拒绝）：立刻拦截并清空已缓存的信封
                self._conn.execute(
                    """
                    INSERT OR REPLACE INTO join_votes (
                        request_id, voter_member_id, voter_display_name, decision, created_at_ms
                    ) VALUES (?, ?, ?, 'REJECT', ?)
                    """,
                    (request_id, identity["member_id"], voter["display_name"], ts),
                )
                self._conn.execute(
                    "UPDATE join_requests SET status = 'REJECTED', resolved_at_ms = ? WHERE request_id = ?",
                    (ts, request_id),
                )
                self._conn.execute(
                    "UPDATE join_votes SET ephemeral_public_key_b64 = NULL, iv_b64 = NULL, ciphertext_b64 = NULL WHERE request_id = ?",
                    (request_id,),
                )
                self._append_event_locked(
                    dorm_id,
                    "JOIN_REJECTED",
                    f"{voter['display_name']} 标记 {req['display_name']}（{req['masked_phone']}）为不认识，已拦截该入寝申请",
                    ts,
                )
                return self._build_state_for_member_locked(identity["member_id"], ts)

            # APPROVE：寝室锁定时禁止通过审批；必须携带当前 keyVersion 与有效信封
            if voter["is_locked"]:
                raise ApiError(409, "DORM_LOCKED", "寝室已锁定，请先由室长解锁招新后再同意加入")
            if voter["needs_key_rotation"]:
                raise ApiError(409, "KEY_ROTATION_REQUIRED", "寝室密钥正在轮换，请先刷新同步后再同意新人加入")
            validated_key_version = _clean_int(key_version, "keyVersion", 1, MAX_KEY_VERSION)
            if validated_key_version != voter["key_version"]:
                raise ApiError(409, "STALE_KEY_VERSION", "本地寝室密钥版本已过期，请刷新后重试")
            validated_env = _validate_envelope(key_envelope, "keyEnvelope")

            self._conn.execute(
                """
                INSERT OR REPLACE INTO join_votes (
                    request_id, voter_member_id, voter_display_name, decision,
                    key_version, ephemeral_public_key_b64, iv_b64, ciphertext_b64, created_at_ms
                ) VALUES (?, ?, ?, 'APPROVE', ?, ?, ?, ?, ?)
                """,
                (
                    request_id,
                    identity["member_id"],
                    voter["display_name"],
                    validated_key_version,
                    validated_env["ephemeralPublicKeyB64"],
                    validated_env["ivB64"],
                    validated_env["ciphertextB64"],
                    ts,
                ),
            )

            # 统计当前仍处于 ACTIVE 成员中的赞成票（防止已退出成员的旧票被计入）
            active_members = self._conn.execute(
                "SELECT member_id FROM dorm_members WHERE dorm_id = ? AND status = 'ACTIVE'",
                (dorm_id,),
            ).fetchall()
            active_ids = {r["member_id"] for r in active_members}
            if len(active_ids) >= voter["max_members"]:
                raise ApiError(409, "DORM_FULL", "寝室人数已满")

            approve_votes = self._conn.execute(
                """
                SELECT * FROM join_votes
                WHERE request_id = ? AND decision = 'APPROVE' AND key_version = ?
                ORDER BY created_at_ms ASC
                """,
                (request_id, voter["key_version"]),
            ).fetchall()
            valid_votes = [v for v in approve_votes if v["voter_member_id"] in active_ids]
            needed = approval_threshold(len(active_ids))

            if len(valid_votes) >= needed:
                # 若申请人已在别的寝室，先标记 CANCELLED 并清空信封、提交事务，再抛 409 防止回滚成僵尸申请
                other = self._conn.execute(
                    "SELECT 1 FROM dorm_members WHERE member_id = ? AND status IN ('LOBBY', 'ACTIVE')",
                    (req["applicant_member_id"],),
                ).fetchone()
                if other is not None:
                    self._conn.execute(
                        "UPDATE join_requests SET status = 'CANCELLED', resolved_at_ms = ? WHERE request_id = ?",
                        (ts, request_id),
                    )
                    self._conn.execute(
                        "DELETE FROM join_votes WHERE request_id = ?",
                        (request_id,),
                    )
                    applicant_already_in_dorm = True
                else:
                    chosen_vote = valid_votes[-1]
                    self._conn.execute(
                        """
                        INSERT INTO dorm_members (
                            dorm_id, member_id, role, status, display_name, masked_phone, public_key_b64, joined_at_ms
                        ) VALUES (?, ?, 'MEMBER', 'ACTIVE', ?, ?, ?, ?)
                        """,
                        (
                            dorm_id,
                            req["applicant_member_id"],
                            req["display_name"],
                            req["masked_phone"],
                            req["public_key_b64"],
                            ts,
                        ),
                    )
                    self._conn.execute(
                        """
                        INSERT OR REPLACE INTO key_envelopes (
                            dorm_id, recipient_member_id, key_version, sender_member_id,
                            ephemeral_public_key_b64, iv_b64, ciphertext_b64, created_at_ms
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        (
                            dorm_id,
                            req["applicant_member_id"],
                            chosen_vote["key_version"],
                            chosen_vote["voter_member_id"],
                            chosen_vote["ephemeral_public_key_b64"],
                            chosen_vote["iv_b64"],
                            chosen_vote["ciphertext_b64"],
                            ts,
                        ),
                    )
                    self._conn.execute(
                        "UPDATE join_requests SET status = 'APPROVED', resolved_at_ms = ? WHERE request_id = ?",
                        (ts, request_id),
                    )
                    # 信封已落入 key_envelopes，立即清空 join_votes 中的冗余密钥密文
                    self._conn.execute(
                        """
                        UPDATE join_votes
                        SET ephemeral_public_key_b64 = NULL, iv_b64 = NULL, ciphertext_b64 = NULL
                        WHERE request_id = ?
                        """,
                        (request_id,),
                    )
                    new_count = len(active_ids) + 1
                    auto_lock = 1 if new_count >= voter["max_members"] else voter["is_locked"]
                    self._conn.execute(
                        """
                        UPDATE dorms
                        SET is_locked = ?, membership_epoch = membership_epoch + 1, updated_at_ms = ?
                        WHERE dorm_id = ?
                        """,
                        (auto_lock, ts, dorm_id),
                    )
                    if auto_lock:
                        self._conn.execute(
                            "UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0",
                            (dorm_id,),
                        )
                    approver_names = [v["voter_display_name"] for v in valid_votes]
                    preview_names = "、".join(approver_names[:3])
                    suffix = f" 等 {len(approver_names)} 人" if len(approver_names) > 3 else f"（共 {len(approver_names)} 人）"
                    self._append_event_locked(
                        dorm_id,
                        "MEMBER_JOINED",
                        f"{req['display_name']}（{req['masked_phone']}）已由 {preview_names}{suffix}同意加入寝室",
                        ts,
                    )
                    if new_count >= voter["max_members"]:
                        self._append_event_locked(
                            dorm_id,
                            "DORM_AUTO_LOCKED",
                            f"寝室已达人数上限（{voter['max_members']} 人），已自动锁定并关闭邀请通道",
                            ts,
                        )

            if not applicant_already_in_dorm:
                result = self._build_state_for_member_locked(identity["member_id"], ts)

        if applicant_already_in_dorm:
            raise ApiError(409, "APPLICANT_ALREADY_IN_DORM", "申请人已加入其他寝室，申请自动取消")
        assert result is not None
        return result

    # ---------- 加密账号池上传 & 寝室设置 ----------

    def upsert_payload(
        self,
        identity: sqlite3.Row,
        dorm_id: str,
        key_version: int,
        payload: dict[str, Any],
        is_manual_update: bool,
    ) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        key_version = _clean_int(key_version, "keyVersion", 1, MAX_KEY_VERSION)
        is_manual_update = _clean_bool(is_manual_update, "isManualUpdate", default=False)
        validated = _validate_payload(payload, "payload")
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            member = self._get_active_member_locked(dorm_id, identity["member_id"])
            if key_version != member["key_version"]:
                raise ApiError(409, "STALE_KEY_VERSION", "寝室密钥版本已更新，请先同步最新密钥")
            prev = self._conn.execute(
                "SELECT payload_version FROM member_payloads WHERE dorm_id = ? AND member_id = ?",
                (dorm_id, identity["member_id"]),
            ).fetchone()
            next_version = (prev["payload_version"] + 1) if prev is not None else 1
            self._conn.execute(
                """
                INSERT OR REPLACE INTO member_payloads (
                    dorm_id, member_id, key_version, payload_version, iv_b64, ciphertext_b64,
                    has_face_photos, updated_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    dorm_id,
                    identity["member_id"],
                    key_version,
                    next_version,
                    validated["ivB64"],
                    validated["ciphertextB64"],
                    1 if validated["hasFacePhotos"] else 0,
                    ts,
                ),
            )
            self._conn.execute("UPDATE dorms SET updated_at_ms = ? WHERE dorm_id = ?", (ts, dorm_id))
            if prev is None:
                self._append_event_locked(
                    dorm_id,
                    "PAYLOAD_INITIALIZED",
                    f"{member['display_name']} 已完成账号池首次同步",
                    ts,
                )
            elif is_manual_update:
                self._append_event_locked(
                    dorm_id,
                    "PAYLOAD_UPDATED",
                    f"{member['display_name']} 更新了同步到寝室的账号信息",
                    ts,
                )
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def update_settings(
        self,
        identity: sqlite3.Row,
        dorm_id: str,
        *,
        is_locked: bool | None = None,
        max_members: int | None = None,
        dorm_name: str | None = None,
    ) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        validated_is_locked = None if is_locked is None else _clean_bool(is_locked, "isLocked")
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            member = self._get_active_member_locked(dorm_id, identity["member_id"])
            if member["owner_member_id"] != identity["member_id"]:
                raise ApiError(403, "FORBIDDEN", "仅寝室发起人可修改寝室锁定与人数上限设置")
            active_count = self._conn.execute(
                "SELECT COUNT(*) AS c FROM dorm_members WHERE dorm_id = ? AND status = 'ACTIVE'",
                (dorm_id,),
            ).fetchone()["c"]
            new_max = member["max_members"]
            if max_members is not None:
                new_max = _clean_int(max_members, "maxMembers", max(MIN_MAX_MEMBERS, active_count), MAX_MAX_MEMBERS)

            was_locked = bool(member["is_locked"])
            auto_locked_due_to_cap = False
            if validated_is_locked is None:
                # 若下调人数上限后已达满员，自动锁定寝室并关闭邀请通道
                if active_count >= new_max and not was_locked:
                    new_locked = True
                    auto_locked_due_to_cap = True
                else:
                    new_locked = was_locked
            else:
                new_locked = validated_is_locked
                if not new_locked and active_count >= new_max:
                    raise ApiError(409, "DORM_FULL", "当前已达人数上限，请先调高上限再解锁招新")

            new_name = member["dorm_name"] if dorm_name is None else _clean_text(dorm_name, "dormName", 40)

            self._conn.execute(
                """
                UPDATE dorms
                SET name = ?, max_members = ?, is_locked = ?, updated_at_ms = ?
                WHERE dorm_id = ?
                """,
                (new_name, new_max, 1 if new_locked else 0, ts, dorm_id),
            )
            if new_locked:
                self._conn.execute(
                    "UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0",
                    (dorm_id,),
                )
            if new_name != member["dorm_name"]:
                self._append_event_locked(
                    dorm_id,
                    "DORM_NAME_CHANGED",
                    f"{member['display_name']} 将寝室名称修改为「{new_name}」",
                    ts,
                )
            if new_max != member["max_members"]:
                self._append_event_locked(
                    dorm_id,
                    "DORM_MAX_MEMBERS_CHANGED",
                    f"{member['display_name']} 将寝室人数上限调整为 {new_max} 人",
                    ts,
                )
            if auto_locked_due_to_cap:
                self._append_event_locked(
                    dorm_id,
                    "DORM_AUTO_LOCKED",
                    f"寝室已达调整后的人数上限（{new_max} 人），已自动锁定并关闭邀请通道",
                    ts,
                )
            elif validated_is_locked is not None and new_locked != was_locked:
                self._append_event_locked(
                    dorm_id,
                    "DORM_LOCK_CHANGED",
                    f"{member['display_name']} {'锁定了寝室（暂停新成员加入）' if new_locked else '解锁了寝室（允许邀请新成员）'}",
                    ts,
                )
            return self._build_state_for_member_locked(identity["member_id"], ts)

    # ---------- 退出寝室 & 过半同意踢人 & 离群密钥轮换 ----------

    def _remove_member_internal_locked(self, dorm_id: str, target_member_id: str, event_type: str, summary: str, ts: int) -> None:
        dorm = self._conn.execute("SELECT * FROM dorms WHERE dorm_id = ?", (dorm_id,)).fetchone()
        if dorm is None:
            return
        self._conn.execute(
            "DELETE FROM dorm_members WHERE dorm_id = ? AND member_id = ?",
            (dorm_id, target_member_id),
        )
        self._conn.execute(
            "DELETE FROM member_payloads WHERE dorm_id = ? AND member_id = ?",
            (dorm_id, target_member_id),
        )
        self._conn.execute(
            "DELETE FROM key_envelopes WHERE dorm_id = ? AND recipient_member_id = ?",
            (dorm_id, target_member_id),
        )
        self._conn.execute(
            """
            UPDATE kick_proposals
            SET status = 'CANCELLED', resolved_at_ms = ?
            WHERE dorm_id = ? AND target_member_id = ? AND status = 'PENDING'
            """,
            (ts, dorm_id, target_member_id),
        )
        remaining = self._conn.execute(
            """
            SELECT member_id, display_name FROM dorm_members
            WHERE dorm_id = ? AND status = 'ACTIVE'
            ORDER BY joined_at_ms ASC
            """,
            (dorm_id,),
        ).fetchall()
        if not remaining:
            self._conn.execute("DELETE FROM dorms WHERE dorm_id = ?", (dorm_id,))
            return

        new_owner = dorm["owner_member_id"]
        if new_owner == target_member_id:
            new_owner = remaining[0]["member_id"]
            self._conn.execute(
                "UPDATE dorm_members SET role = 'OWNER' WHERE dorm_id = ? AND member_id = ?",
                (dorm_id, new_owner),
            )
            self._append_event_locked(
                dorm_id,
                "OWNER_TRANSFERRED",
                f"原发起人已离开，管理权限自动移交给 {remaining[0]['display_name']}",
                ts,
            )

        # 只要发生成员离开/被移出，立即标记需要轮换寝室密钥，且暂停基于旧密钥的待审批信封
        self._conn.execute(
            """
            UPDATE dorms
            SET owner_member_id = ?, needs_key_rotation = 1,
                membership_epoch = membership_epoch + 1, updated_at_ms = ?
            WHERE dorm_id = ?
            """,
            (new_owner, ts, dorm_id),
        )
        self._append_event_locked(dorm_id, event_type, summary, ts)

        # 成员变动后重算同寝室其余 PENDING 踢人提案（<= 2 人时直接取消防单人强踢）
        pending_props = self._conn.execute(
            "SELECT proposal_id, target_display_name FROM kick_proposals WHERE dorm_id = ? AND status = 'PENDING'",
            (dorm_id,),
        ).fetchall()
        if len(remaining) <= 2:
            for prop in pending_props:
                self._conn.execute(
                    "UPDATE kick_proposals SET status = 'CANCELLED', resolved_at_ms = ? WHERE proposal_id = ? AND status = 'PENDING'",
                    (ts, prop["proposal_id"]),
                )
                self._append_event_locked(
                    dorm_id,
                    "KICK_CANCELLED",
                    f"寝室仅剩 {len(remaining)} 人，移出 {prop['target_display_name']} 的投票已自动取消",
                    ts,
                )
        else:
            for prop in pending_props:
                self._try_resolve_kick_locked(dorm_id, prop["proposal_id"], ts)

    def leave_dorm(self, identity: sqlite3.Row, dorm_id: str) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            member = self._get_active_member_locked(dorm_id, identity["member_id"])
            self._remove_member_internal_locked(
                dorm_id,
                identity["member_id"],
                "MEMBER_LEFT",
                f"{member['display_name']}（{member['masked_phone']}）主动退出了寝室",
                ts,
            )
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def create_kick_proposal(
        self,
        identity: sqlite3.Row,
        dorm_id: str,
        target_member_id: str,
        reason: str = "",
    ) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        target_member_id = _clean_text(target_member_id, "targetMemberId", 128)
        reason = _clean_text(reason, "reason", 80, required=False)
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            initiator = self._get_active_member_locked(dorm_id, identity["member_id"])
            if target_member_id == identity["member_id"]:
                raise ApiError(400, "INVALID_PARAM", "如需离开请直接使用退出寝室")
            active_count = self._conn.execute(
                "SELECT COUNT(*) AS c FROM dorm_members WHERE dorm_id = ? AND status = 'ACTIVE'",
                (dorm_id,),
            ).fetchone()["c"]
            if active_count <= 2:
                raise ApiError(
                    409,
                    "TWO_MEMBER_DORM_USE_LEAVE",
                    "当前寝室仅剩 2 人，无法发起移出投票，如需解除请直接退出寝室",
                )
            target = self._conn.execute(
                "SELECT * FROM dorm_members WHERE dorm_id = ? AND member_id = ? AND status = 'ACTIVE'",
                (dorm_id, target_member_id),
            ).fetchone()
            if target is None:
                raise ApiError(404, "MEMBER_NOT_FOUND", "目标成员不在寝室中")

            existing = self._conn.execute(
                """
                SELECT proposal_id FROM kick_proposals
                WHERE dorm_id = ? AND target_member_id = ? AND status = 'PENDING'
                """,
                (dorm_id, target_member_id),
            ).fetchone()
            if existing is not None:
                raise ApiError(409, "KICK_PROPOSAL_EXISTS", "已存在针对该成员的移出投票")

            proposal_id = f"kick_{secrets.token_hex(10)}"
            self._conn.execute(
                """
                INSERT INTO kick_proposals (
                    proposal_id, dorm_id, target_member_id, target_display_name, target_masked_phone,
                    initiator_member_id, initiator_display_name, reason, status, created_at_ms, expires_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)
                """,
                (
                    proposal_id,
                    dorm_id,
                    target["member_id"],
                    target["display_name"],
                    target["masked_phone"],
                    initiator["member_id"],
                    initiator["display_name"],
                    reason,
                    ts,
                    ts + REQUEST_TTL_MS,
                ),
            )
            # 发起人默认投赞成票
            self._conn.execute(
                """
                INSERT INTO kick_votes (proposal_id, voter_member_id, voter_display_name, decision, created_at_ms)
                VALUES (?, ?, ?, 'APPROVE', ?)
                """,
                (proposal_id, initiator["member_id"], initiator["display_name"], ts),
            )
            self._append_event_locked(
                dorm_id,
                "KICK_PROPOSED",
                f"{initiator['display_name']} 发起移出 {target['display_name']}（{target['masked_phone']}）的投票",
                ts,
            )
            self._try_resolve_kick_locked(dorm_id, proposal_id, ts)
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def vote_kick_proposal(
        self,
        identity: sqlite3.Row,
        dorm_id: str,
        proposal_id: str,
        decision: str,
    ) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        proposal_id = _clean_text(proposal_id, "proposalId", 128)
        decision = _clean_text(decision, "decision", 16).upper()
        if decision not in {"APPROVE", "REJECT"}:
            raise ApiError(400, "INVALID_PARAM", "decision 仅支持 APPROVE 或 REJECT")
        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            voter = self._get_active_member_locked(dorm_id, identity["member_id"])
            proposal = self._conn.execute(
                "SELECT * FROM kick_proposals WHERE proposal_id = ? AND dorm_id = ?",
                (proposal_id, dorm_id),
            ).fetchone()
            if proposal is None:
                raise ApiError(404, "PROPOSAL_NOT_FOUND", "该移出投票不存在")
            if proposal["status"] != "PENDING":
                raise ApiError(409, "PROPOSAL_RESOLVED", "该移出投票已结束")
            if proposal["target_member_id"] == identity["member_id"]:
                raise ApiError(403, "FORBIDDEN", "不能对针对自己的移出提案投票")

            self._conn.execute(
                """
                INSERT OR REPLACE INTO kick_votes (proposal_id, voter_member_id, voter_display_name, decision, created_at_ms)
                VALUES (?, ?, ?, ?, ?)
                """,
                (proposal_id, voter["member_id"], voter["display_name"], decision, ts),
            )
            self._try_resolve_kick_locked(dorm_id, proposal_id, ts)
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def _try_resolve_kick_locked(self, dorm_id: str, proposal_id: str, ts: int) -> None:
        proposal = self._conn.execute(
            "SELECT * FROM kick_proposals WHERE proposal_id = ? AND status = 'PENDING'",
            (proposal_id,),
        ).fetchone()
        if proposal is None:
            return
        eligible = {
            r["member_id"]
            for r in self._conn.execute(
                """
                SELECT member_id FROM dorm_members
                WHERE dorm_id = ? AND status = 'ACTIVE' AND member_id != ?
                """,
                (dorm_id, proposal["target_member_id"]),
            ).fetchall()
        }
        # 纵深防御：可投票人数不足 2 人（即寝室 <= 2 人）时直接取消，防止单人强踢
        if len(eligible) < 2:
            self._conn.execute(
                "UPDATE kick_proposals SET status = 'CANCELLED', resolved_at_ms = ? WHERE proposal_id = ?",
                (ts, proposal_id),
            )
            self._append_event_locked(
                dorm_id,
                "KICK_CANCELLED",
                f"寝室可投票人数不足，移出 {proposal['target_display_name']} 的投票已自动取消",
                ts,
            )
            return
        votes = self._conn.execute(
            "SELECT * FROM kick_votes WHERE proposal_id = ?",
            (proposal_id,),
        ).fetchall()
        approve_votes = [v for v in votes if v["voter_member_id"] in eligible and v["decision"] == "APPROVE"]
        reject_votes = [v for v in votes if v["voter_member_id"] in eligible and v["decision"] == "REJECT"]
        needed = approval_threshold(len(eligible))

        if len(approve_votes) >= needed:
            self._conn.execute(
                "UPDATE kick_proposals SET status = 'EXECUTED', resolved_at_ms = ? WHERE proposal_id = ?",
                (ts, proposal_id),
            )
            names = "、".join(v["voter_display_name"] for v in approve_votes[:3])
            suffix = f" 等 {len(approve_votes)} 人" if len(approve_votes) > 3 else f"（共 {len(approve_votes)} 人）"
            self._remove_member_internal_locked(
                dorm_id,
                proposal["target_member_id"],
                "MEMBER_KICKED",
                f"{proposal['target_display_name']}（{proposal['target_masked_phone']}）已由 {names}{suffix}同意移出寝室",
                ts,
            )
        elif len(eligible) - len(reject_votes) < needed:
            # 剩余可投票人数已不可能达到过半门槛，提前否决
            self._conn.execute(
                "UPDATE kick_proposals SET status = 'REJECTED', resolved_at_ms = ? WHERE proposal_id = ?",
                (ts, proposal_id),
            )
            self._append_event_locked(
                dorm_id,
                "KICK_REJECTED",
                f"移出 {proposal['target_display_name']} 的投票未获过半同意，已终止",
                ts,
            )

    def rotate_room_key(
        self,
        identity: sqlite3.Row,
        dorm_id: str,
        expected_key_version: int,
        expected_member_ids: list[str],
        key_envelopes: dict[str, Any],
        reencrypted_payloads: dict[str, Any],
    ) -> dict[str, Any]:
        dorm_id = _clean_text(dorm_id, "dormId", 128)
        expected_key_version = _clean_int(expected_key_version, "expectedKeyVersion", 1, MAX_KEY_VERSION)
        if not isinstance(expected_member_ids, list) or not expected_member_ids:
            raise ApiError(400, "INVALID_PARAM", "缺少 expectedMemberIds")
        cleaned_expected_ids = [_clean_text(m, "expectedMemberIds[]", 128) for m in expected_member_ids]
        expected_set = set(cleaned_expected_ids)
        if len(expected_set) != len(cleaned_expected_ids):
            raise ApiError(400, "INVALID_PARAM", "expectedMemberIds 包含重复成员")
        if not isinstance(key_envelopes, dict) or not isinstance(reencrypted_payloads, dict):
            raise ApiError(400, "INVALID_PARAM", "缺少轮换密文数据")

        # 严格禁止代写他人密文：仅允许包含调用方本人的 member_id（或为空 {}）
        caller_id = identity["member_id"]
        for mid in reencrypted_payloads:
            if mid != caller_id:
                raise ApiError(
                    403,
                    "FORBIDDEN_PAYLOAD_OVERWRITE",
                    "密钥轮换仅允许重传本人加密账号，不能覆盖其他室友密文",
                )

        ts = now_ms()
        with self._lock, self._conn:
            self._cleanup_expired_locked(ts)
            member = self._get_active_member_locked(dorm_id, caller_id)
            if not member["needs_key_rotation"]:
                raise ApiError(409, "KEY_ROTATION_NOT_NEEDED", "当前寝室无需轮换密钥")
            if expected_key_version != member["key_version"]:
                raise ApiError(409, "STALE_KEY_VERSION", "寝室密钥已被其他成员轮换，请刷新")
            new_version = member["key_version"] + 1
            if new_version > MAX_KEY_VERSION:
                raise ApiError(409, "KEY_VERSION_LIMIT_REACHED", "密钥版本已达上限，请重新创建寝室")

            active_rows = self._conn.execute(
                "SELECT member_id FROM dorm_members WHERE dorm_id = ? AND status = 'ACTIVE'",
                (dorm_id,),
            ).fetchall()
            active_set = {r["member_id"] for r in active_rows}
            if active_set != expected_set:
                raise ApiError(409, "MEMBERS_CHANGED", "寝室成员名单已变化，请刷新后重试")

            if set(key_envelopes.keys()) != active_set:
                raise ApiError(400, "MISSING_ENVELOPE", "新密钥信封成员集合必须与当前在寝成员完全一致")
            validated_envelopes: dict[str, dict[str, Any]] = {}
            for mid in active_set:
                validated_envelopes[mid] = _validate_envelope(key_envelopes[mid], f"keyEnvelopes.{mid}")

            validated_self_payload: dict[str, Any] | None = None
            if caller_id in reencrypted_payloads:
                validated_self_payload = _validate_payload(
                    reencrypted_payloads[caller_id],
                    f"reencryptedPayloads.{caller_id}",
                )

            self._conn.execute(
                """
                UPDATE dorms
                SET key_version = ?, needs_key_rotation = 0, updated_at_ms = ?
                WHERE dorm_id = ?
                """,
                (new_version, ts, dorm_id),
            )
            # 替换所有成员密钥信封为最新版本，旧版本信封彻底清除
            self._conn.execute("DELETE FROM key_envelopes WHERE dorm_id = ?", (dorm_id,))
            for mid, env in validated_envelopes.items():
                self._conn.execute(
                    """
                    INSERT INTO key_envelopes (
                        dorm_id, recipient_member_id, key_version, sender_member_id,
                        ephemeral_public_key_b64, iv_b64, ciphertext_b64, created_at_ms
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        dorm_id,
                        mid,
                        new_version,
                        caller_id,
                        env["ephemeralPublicKeyB64"],
                        env["ivB64"],
                        env["ciphertextB64"],
                        ts,
                    ),
                )
            if validated_self_payload is not None:
                prev = self._conn.execute(
                    "SELECT payload_version FROM member_payloads WHERE dorm_id = ? AND member_id = ?",
                    (dorm_id, caller_id),
                ).fetchone()
                next_pv = (prev["payload_version"] + 1) if prev is not None else 1
                self._conn.execute(
                    """
                    INSERT OR REPLACE INTO member_payloads (
                        dorm_id, member_id, key_version, payload_version, iv_b64, ciphertext_b64,
                        has_face_photos, updated_at_ms
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        dorm_id,
                        caller_id,
                        new_version,
                        next_pv,
                        validated_self_payload["ivB64"],
                        validated_self_payload["ciphertextB64"],
                        1 if validated_self_payload["hasFacePhotos"] else 0,
                        ts,
                    ),
                )
            # 清除旧密钥版本上未完成的入寝审批旧投票信封，提示重新投票以防下发失效旧密钥
            self._conn.execute(
                """
                DELETE FROM join_votes
                WHERE decision = 'APPROVE'
                  AND request_id IN (SELECT request_id FROM join_requests WHERE dorm_id = ? AND status = 'PENDING')
                """,
                (dorm_id,),
            )
            self._append_event_locked(
                dorm_id,
                "KEY_ROTATED",
                f"寝室端到端加密密钥已自动轮换至 v{new_version}（已离开成员无法解密后续更新）",
                ts,
            )
            return self._build_state_for_member_locked(caller_id, ts)

    # ---------- 状态读取 ----------

    def get_my_state(self, identity: sqlite3.Row) -> dict[str, Any]:
        ts = now_ms()
        with self._lock, self._conn:
            # 高频只读轮询节流全局清理写锁开销；过期大厅由 _build_state_for_member_locked 按需即时过滤
            self._cleanup_expired_locked(ts, force=False)
            return self._build_state_for_member_locked(identity["member_id"], ts)

    def _build_state_for_member_locked(self, member_id: str, ts: int) -> dict[str, Any]:
        # 1) 检查是否处于某寝室（LOBBY 或 ACTIVE）
        membership = self._conn.execute(
            """
            SELECT dm.*, d.name AS dorm_name, d.owner_member_id, d.status AS dorm_status,
                   d.max_members, d.is_locked, d.lobby_code, d.lobby_expires_at_ms,
                   d.key_version, d.needs_key_rotation, d.membership_epoch, d.updated_at_ms
            FROM dorm_members dm
            JOIN dorms d ON d.dorm_id = dm.dorm_id
            WHERE dm.member_id = ? AND d.status IN ('LOBBY', 'ACTIVE')
            """,
            (member_id,),
        ).fetchone()

        if membership is not None and membership["dorm_status"] == "LOBBY" and (membership["lobby_expires_at_ms"] or 0) <= ts:
            # 即时清理刚过期的大厅，避免节流窗口内向客户端返回过期 LOBBY 状态
            self._cleanup_expired_locked(ts, force=True, standalone_commit=False)
            membership = None

        if membership is not None:
            dorm_id = membership["dorm_id"]
            if membership["dorm_status"] == "LOBBY":
                members = self._conn.execute(
                    """
                    SELECT member_id, role, display_name, masked_phone, public_key_b64, joined_at_ms
                    FROM dorm_members
                    WHERE dorm_id = ? AND status = 'LOBBY'
                    ORDER BY joined_at_ms ASC
                    """,
                    (dorm_id,),
                ).fetchall()
                return {
                    "status": "LOBBY",
                    "serverTimeMs": ts,
                    "dorm": {
                        "dormId": dorm_id,
                        "dormName": membership["dorm_name"],
                        "ownerMemberId": membership["owner_member_id"],
                        "myRole": membership["role"],
                        "maxMembers": membership["max_members"],
                        "lobbyCode": membership["lobby_code"],
                        "lobbyExpiresAtMs": membership["lobby_expires_at_ms"],
                        "members": [
                            {
                                "memberId": m["member_id"],
                                "role": m["role"],
                                "displayName": m["display_name"],
                                "maskedPhone": m["masked_phone"],
                                "publicKeyB64": m["public_key_b64"],
                                "joinedAtMs": m["joined_at_ms"],
                            }
                            for m in members
                        ],
                    },
                }

            # ACTIVE 寝室完整快照
            members = self._conn.execute(
                """
                SELECT dm.member_id, dm.role, dm.display_name, dm.masked_phone, dm.public_key_b64,
                       dm.joined_at_ms, mp.key_version AS payload_key_version,
                       mp.payload_version, mp.iv_b64, mp.ciphertext_b64,
                       mp.has_face_photos, mp.updated_at_ms AS payload_updated_at_ms
                FROM dorm_members dm
                LEFT JOIN member_payloads mp
                  ON mp.dorm_id = dm.dorm_id AND mp.member_id = dm.member_id
                WHERE dm.dorm_id = ? AND dm.status = 'ACTIVE'
                ORDER BY dm.joined_at_ms ASC
                """,
                (dorm_id,),
            ).fetchall()
            active_ids = {m["member_id"] for m in members}
            active_count = len(active_ids)

            my_envelope = self._conn.execute(
                """
                SELECT key_version, sender_member_id, ephemeral_public_key_b64, iv_b64, ciphertext_b64
                FROM key_envelopes
                WHERE dorm_id = ? AND recipient_member_id = ?
                ORDER BY key_version DESC
                LIMIT 1
                """,
                (dorm_id, member_id),
            ).fetchone()

            active_invite = self._conn.execute(
                """
                SELECT i.token, i.expires_at_ms, idt.display_name AS created_by_name
                FROM invites i
                LEFT JOIN identities idt ON idt.member_id = i.created_by
                WHERE i.dorm_id = ? AND i.is_revoked = 0 AND i.expires_at_ms > ?
                ORDER BY i.created_at_ms DESC
                LIMIT 1
                """,
                (dorm_id, ts),
            ).fetchone()

            pending_join_rows = self._conn.execute(
                """
                SELECT * FROM join_requests
                WHERE dorm_id = ? AND status = 'PENDING' AND expires_at_ms > ?
                ORDER BY created_at_ms ASC
                LIMIT ?
                """,
                (dorm_id, ts, PENDING_LIST_LIMIT),
            ).fetchall()
            pending_joins = []
            req_threshold = approval_threshold(active_count)
            for req in pending_join_rows:
                votes = self._conn.execute(
                    """
                    SELECT voter_member_id, voter_display_name, decision, key_version
                    FROM join_votes
                    WHERE request_id = ?
                    ORDER BY created_at_ms ASC
                    """,
                    (req["request_id"],),
                ).fetchall()
                approvals = [
                    v for v in votes
                    if v["decision"] == "APPROVE"
                    and v["voter_member_id"] in active_ids
                    and v["key_version"] == membership["key_version"]
                ]
                pending_joins.append(
                    {
                        "requestId": req["request_id"],
                        "applicantMemberId": req["applicant_member_id"],
                        "displayName": req["display_name"],
                        "maskedPhone": req["masked_phone"],
                        "publicKeyB64": req["public_key_b64"],
                        "createdAtMs": req["created_at_ms"],
                        "expiresAtMs": req["expires_at_ms"],
                        "approveCount": len(approvals),
                        "requiredApprovals": req_threshold,
                        "approverNames": [v["voter_display_name"] for v in approvals],
                        "hasMyVote": any(v["voter_member_id"] == member_id for v in approvals),
                    }
                )

            pending_kick_rows = self._conn.execute(
                """
                SELECT * FROM kick_proposals
                WHERE dorm_id = ? AND status = 'PENDING' AND expires_at_ms > ?
                ORDER BY created_at_ms ASC
                LIMIT ?
                """,
                (dorm_id, ts, PENDING_LIST_LIMIT),
            ).fetchall()
            pending_kicks = []
            for prop in pending_kick_rows:
                eligible = active_ids - {prop["target_member_id"]}
                votes = self._conn.execute(
                    "SELECT voter_member_id, voter_display_name, decision FROM kick_votes WHERE proposal_id = ?",
                    (prop["proposal_id"],),
                ).fetchall()
                approvals = [v for v in votes if v["voter_member_id"] in eligible and v["decision"] == "APPROVE"]
                rejects = [v for v in votes if v["voter_member_id"] in eligible and v["decision"] == "REJECT"]
                my_vote = next((v["decision"] for v in votes if v["voter_member_id"] == member_id), None)
                pending_kicks.append(
                    {
                        "proposalId": prop["proposal_id"],
                        "targetMemberId": prop["target_member_id"],
                        "targetDisplayName": prop["target_display_name"],
                        "targetMaskedPhone": prop["target_masked_phone"],
                        "initiatorDisplayName": prop["initiator_display_name"],
                        "reason": prop["reason"],
                        "approveCount": len(approvals),
                        "rejectCount": len(rejects),
                        "requiredApprovals": approval_threshold(len(eligible)),
                        "approverNames": [v["voter_display_name"] for v in approvals],
                        "myDecision": my_vote,
                        "canVote": prop["target_member_id"] != member_id,
                        "createdAtMs": prop["created_at_ms"],
                        "expiresAtMs": prop["expires_at_ms"],
                    }
                )

            events = self._conn.execute(
                """
                SELECT event_id, event_type, summary, created_at_ms
                FROM dorm_events
                WHERE dorm_id = ?
                ORDER BY event_id DESC
                LIMIT 30
                """,
                (dorm_id,),
            ).fetchall()

            return {
                "status": "ACTIVE",
                "serverTimeMs": ts,
                "dorm": {
                    "dormId": dorm_id,
                    "dormName": membership["dorm_name"],
                    "ownerMemberId": membership["owner_member_id"],
                    "myRole": membership["role"],
                    "maxMembers": membership["max_members"],
                    "isLocked": bool(membership["is_locked"]),
                    "keyVersion": membership["key_version"],
                    "needsKeyRotation": bool(membership["needs_key_rotation"]),
                    "membershipEpoch": membership["membership_epoch"],
                    "myKeyEnvelope": None
                    if my_envelope is None
                    else {
                        "keyVersion": my_envelope["key_version"],
                        "senderMemberId": my_envelope["sender_member_id"],
                        "ephemeralPublicKeyB64": my_envelope["ephemeral_public_key_b64"],
                        "ivB64": my_envelope["iv_b64"],
                        "ciphertextB64": my_envelope["ciphertext_b64"],
                    },
                    "activeInvite": None
                    if active_invite is None
                    else {
                        "inviteToken": active_invite["token"],
                        "inviteUrl": f"starsign://dorm-join?dormId={urllib.parse.quote(dorm_id)}&token={urllib.parse.quote(active_invite['token'])}",
                        "expiresAtMs": active_invite["expires_at_ms"],
                        "createdByName": active_invite["created_by_name"] or "",
                    },
                    "members": [
                        {
                            "memberId": m["member_id"],
                            "role": m["role"],
                            "displayName": m["display_name"],
                            "maskedPhone": m["masked_phone"],
                            "publicKeyB64": m["public_key_b64"],
                            "joinedAtMs": m["joined_at_ms"],
                            "payload": None
                            if m["ciphertext_b64"] is None
                            else {
                                "keyVersion": m["payload_key_version"],
                                "payloadVersion": m["payload_version"],
                                "ivB64": m["iv_b64"],
                                "ciphertextB64": m["ciphertext_b64"],
                                "hasFacePhotos": bool(m["has_face_photos"]),
                                "updatedAtMs": m["payload_updated_at_ms"],
                            },
                        }
                        for m in members
                    ],
                    "pendingJoinRequests": pending_joins,
                    "pendingKickProposals": pending_kicks,
                    "events": [
                        {
                            "eventId": e["event_id"],
                            "eventType": e["event_type"],
                            "summary": e["summary"],
                            "createdAtMs": e["created_at_ms"],
                        }
                        for e in events
                    ],
                },
            }

        # 2) 检查是否有待审批的入寝申请
        pending_req = self._conn.execute(
            """
            SELECT jr.*, d.name AS dorm_name, d.key_version
            FROM join_requests jr
            JOIN dorms d ON d.dorm_id = jr.dorm_id
            WHERE jr.applicant_member_id = ? AND jr.status = 'PENDING' AND jr.expires_at_ms > ?
            ORDER BY jr.created_at_ms DESC
            LIMIT 1
            """,
            (member_id, ts),
        ).fetchone()
        if pending_req is not None:
            active_members = self._conn.execute(
                "SELECT member_id FROM dorm_members WHERE dorm_id = ? AND status = 'ACTIVE'",
                (pending_req["dorm_id"],),
            ).fetchall()
            active_ids = {r["member_id"] for r in active_members}
            votes = self._conn.execute(
                """
                SELECT voter_member_id, voter_display_name
                FROM join_votes
                WHERE request_id = ? AND decision = 'APPROVE' AND key_version = ?
                ORDER BY created_at_ms ASC
                """,
                (pending_req["request_id"], pending_req["key_version"]),
            ).fetchall()
            valid_votes = [v for v in votes if v["voter_member_id"] in active_ids]
            return {
                "status": "PENDING",
                "serverTimeMs": ts,
                "pendingRequest": {
                    "requestId": pending_req["request_id"],
                    "dormId": pending_req["dorm_id"],
                    "dormName": pending_req["dorm_name"],
                    "approveCount": len(valid_votes),
                    "requiredApprovals": approval_threshold(len(active_ids)),
                    "approverNames": [v["voter_display_name"] for v in valid_votes],
                    "createdAtMs": pending_req["created_at_ms"],
                    "expiresAtMs": pending_req["expires_at_ms"],
                },
            }

        # 3) 检查最近是否被拒绝过（仅未提示过的记录返回一次，随后标记 notified_at_ms 避免重复弹窗）
        recent_rejected = self._conn.execute(
            """
            SELECT jr.request_id, jr.dorm_id, d.name AS dorm_name, jr.resolved_at_ms
            FROM join_requests jr
            LEFT JOIN dorms d ON d.dorm_id = jr.dorm_id
            WHERE jr.applicant_member_id = ?
              AND jr.status = 'REJECTED'
              AND jr.notified_at_ms IS NULL
              AND jr.resolved_at_ms > ?
            ORDER BY jr.resolved_at_ms DESC
            LIMIT 1
            """,
            (member_id, ts - 10 * 60 * 1000),
        ).fetchone()
        if recent_rejected is not None:
            self._conn.execute(
                "UPDATE join_requests SET notified_at_ms = ? WHERE request_id = ?",
                (ts, recent_rejected["request_id"]),
            )
        return {
            "status": "NONE",
            "serverTimeMs": ts,
            "recentRejected": None
            if recent_rejected is None
            else {
                "requestId": recent_rejected["request_id"],
                "dormId": recent_rejected["dorm_id"],
                "dormName": recent_rejected["dorm_name"] or "",
                "resolvedAtMs": recent_rejected["resolved_at_ms"],
            },
        }


class DormHttpServer(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = False
    block_on_close = True
    request_queue_size = 64

    def __init__(
        self,
        server_address: tuple[str, int],
        store: DormStore,
        app_token: str,
        rate_limit_per_min: int = RATE_LIMIT_PER_MIN,
        code_fail_limit_per_min: int = CODE_FAIL_LIMIT_PER_MIN,
        lobby_create_limit_per_min: int = LOBBY_CREATE_LIMIT_PER_MIN,
        register_limit_per_min: int = REGISTER_LIMIT_PER_MIN,
        max_workers: int = MAX_WORKERS,
        request_timeout: float = REQUEST_TIMEOUT_SEC,
        trusted_proxies: str | set[str] | list[str] | None = TRUSTED_PROXIES_RAW,
        ssl_context: ssl.SSLContext | None = None,
    ) -> None:
        super().__init__(server_address, DormRequestHandler)
        if ssl_context is not None:
            # 异步 TLS 握手：accept() 仅返回未握手的 SSLSocket，握手放在工作线程并设超时，防单连接 DoS
            self.socket = ssl_context.wrap_socket(
                self.socket,
                server_side=True,
                do_handshake_on_connect=False,
            )
        self.store = store
        self.app_token = app_token
        self.request_timeout = request_timeout
        self.trusted_proxies = _parse_trusted_proxies(trusted_proxies)
        self.shutting_down = False
        self.general_limiter = SlidingWindowRateLimiter(rate_limit_per_min)
        self.code_fail_limiter = SlidingWindowRateLimiter(code_fail_limit_per_min)
        self.lobby_create_limiter = SlidingWindowRateLimiter(lobby_create_limit_per_min)
        self.register_limiter = SlidingWindowRateLimiter(register_limit_per_min)
        self._worker_sem = threading.BoundedSemaphore(max(1, max_workers))

    def server_bind(self) -> None:
        # 避免 HTTPServer.server_bind() 调用 socket.getfqdn() 在受限地址族沙箱下阻塞或探测 AF_UNIX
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
        handed_off = False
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
            handed_off = True
            super().process_request_thread(request, client_address)
        finally:
            if not handed_off:
                # 已由上方 except 关闭；正常路径由 super().process_request_thread 负责关闭
                pass
            self._worker_sem.release()


def _canonicalize_ip(ip_str: str) -> tuple[ipaddress.IPv4Address | ipaddress.IPv6Address, str] | None:
    try:
        ip_obj = ipaddress.ip_address(ip_str.strip())
    except ValueError:
        return None
    if isinstance(ip_obj, ipaddress.IPv6Address) and ip_obj.ipv4_mapped is not None:
        ip_obj = ip_obj.ipv4_mapped
    return ip_obj, str(ip_obj)


class DormRequestHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = REQUEST_TIMEOUT_SEC
    server: DormHttpServer

    def setup(self) -> None:
        self.timeout = self.server.request_timeout
        self._requests_handled = 0
        self.headers = None  # type: ignore[assignment]
        super().setup()

    def handle_one_request(self) -> None:
        self.headers = None  # type: ignore[assignment]
        self._requests_handled = getattr(self, "_requests_handled", 0) + 1
        try:
            super().handle_one_request()
        finally:
            if self.server.shutting_down or self._requests_handled >= MAX_KEEPALIVE_REQUESTS:
                self.close_connection = True
            self.headers = None  # type: ignore[assignment]

    def version_string(self) -> str:
        return "StarSign-Dorm"

    def log_message(self, format: str, *args: Any) -> None:
        ts = dt.datetime.now(TZ_CN).strftime("%Y-%m-%d %H:%M:%S")
        sys.stderr.write(f"[{ts}] {self._get_client_ip()} {format % args}\n")

    def _is_trusted_proxy(self, ip_str: str) -> bool:
        if not self.server.trusted_proxies:
            return False
        parsed = _canonicalize_ip(ip_str)
        if parsed is None:
            return False
        ip_obj, _ = parsed
        return any(ip_obj in net for net in self.server.trusted_proxies)

    def _get_client_ip(self) -> str:
        raw_peer = self.client_address[0]
        parsed_peer = _canonicalize_ip(raw_peer)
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
            # 合并所有 X-Forwarded-For 头后从右向左取首个非受信任代理的规范化 IP，防多头与左侧伪造绕过
            for candidate in reversed(hops):
                parsed = _canonicalize_ip(candidate)
                if parsed is None:
                    continue
                _, canonical = parsed
                if not self._is_trusted_proxy(canonical):
                    return canonical
        x_real = (headers.get("X-Real-IP") or "").strip()
        if x_real:
            parsed_real = _canonicalize_ip(x_real)
            if parsed_real is not None:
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
            self.end_headers()
            if send_body:
                self.wfile.write(raw)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, TimeoutError, ssl.SSLError, OSError):
            self.close_connection = True

    def _validate_request_framing(self, method: str) -> int:
        """在鉴权与路由前统一校验 HTTP/1.1 帧头，防止 Keep-Alive 请求走私、超长数字 500 与 GET 夹带请求体。"""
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
        if not _ASCII_DIGITS_RE.fullmatch(content_length_raw) or len(content_length_raw) > 12:
            self.close_connection = True
            raise ApiError(400, "INVALID_LENGTH", "非法 Content-Length")
        content_length = int(content_length_raw)
        if method == "GET" and content_length > 0:
            self.close_connection = True
            raise ApiError(400, "UNEXPECTED_BODY", "GET 请求不允许携带请求体")
        if content_length > MAX_BODY_BYTES:
            # 未读完超限 body 时必须关闭连接，避免残余字节污染 Keep-Alive 后续请求
            self.close_connection = True
            raise ApiError(413, "PAYLOAD_TOO_LARGE", "请求体体积超限")
        return content_length

    def _read_json_body(self, content_length: int) -> dict[str, Any]:
        if content_length == 0:
            return {}

        # 为整个请求体读取设置单调总截止时间，防止 Slowloris 慢速滴流长期占用工作线程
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

    def _auth_member(
        self,
        body: dict[str, Any] | None = None,
        *,
        allow_register: bool = False,
        client_ip: str | None = None,
    ) -> sqlite3.Row:
        member_id = self.headers.get("X-Member-Id", "")
        auth_secret = self.headers.get("X-Member-Secret", "")
        profile = (body or {}) if isinstance(body, dict) else {}
        return self.server.store.authenticate(
            member_id,
            auth_secret,
            allow_register=allow_register,
            public_key_b64=profile.get("publicKeyB64"),
            display_name=profile.get("displayName"),
            masked_phone=profile.get("maskedPhone"),
            on_new_registration=self._make_register_quota_guard(client_ip) if (allow_register and client_ip) else None,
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

            # 在任意早退路径（/health、401、429）之前先检查帧头，确保未消费 Body 时强制关连接
            content_length = self._validate_request_framing(method)

            if method == "GET" and path == "/health":
                self._send_json(200, {"ok": True, "service": "starsign-dorm-sync", "serverTimeMs": now_ms()})
                return

            client_ip = self._check_app_token_and_rate()
            parts = [p for p in path.split("/") if p]

            if method == "GET" and path == "/v1/me/state":
                identity = self._auth_member(allow_register=False)
                self._send_json(200, self.server.store.get_my_state(identity))
                return

            if method == "POST":
                body = self._read_json_body(content_length)
                body_consumed = True
            else:
                body = {}

            if method == "POST" and path == "/v1/me/register":
                identity = self._auth_member(body, allow_register=True, client_ip=client_ip)
                self._send_json(200, self.server.store.get_my_state(identity))
                return

            if method == "POST" and path == "/v1/dorms/lobbies":
                if not self.server.lobby_create_limiter.allow(client_ip):
                    raise ApiError(429, "LOBBY_CREATE_RATE_LIMITED", "建寝请求过于频繁，请稍后再试")
                res = self.server.store.create_lobby_with_auth(
                    self.headers.get("X-Member-Id", ""),
                    self.headers.get("X-Member-Secret", ""),
                    public_key_b64=body.get("publicKeyB64"),
                    display_name=body.get("displayName"),
                    masked_phone=body.get("maskedPhone"),
                    dorm_name=body.get("dormName"),
                    max_members=body.get("maxMembers", 12),
                    ttl_minutes=body.get("ttlMinutes", 3),
                    on_new_registration=self._make_register_quota_guard(client_ip),
                )
                self._send_json(200, res)
                return

            if method == "POST" and path == "/v1/dorms/lobbies/join":
                if self.server.code_fail_limiter.is_blocked(client_ip):
                    raise ApiError(429, "CODE_RATE_LIMITED", "建寝码尝试次数过多，请 1 分钟后再试")
                try:
                    res = self.server.store.join_lobby_with_auth(
                        self.headers.get("X-Member-Id", ""),
                        self.headers.get("X-Member-Secret", ""),
                        public_key_b64=body.get("publicKeyB64"),
                        display_name=body.get("displayName"),
                        masked_phone=body.get("maskedPhone"),
                        lobby_code=body.get("lobbyCode"),
                        on_new_registration=self._make_register_quota_guard(client_ip),
                    )
                except ApiError as err:
                    if err.code in {"LOBBY_NOT_FOUND", "INVALID_LOBBY_CODE"}:
                        self.server.code_fail_limiter.record_failure(client_ip)
                    raise
                self._send_json(200, res)
                return

            if method == "POST" and path == "/v1/dorms/invites/preview":
                if self.server.code_fail_limiter.is_blocked(client_ip):
                    raise ApiError(429, "CODE_RATE_LIMITED", "邀请码尝试次数过多，请 1 分钟后再试")
                try:
                    res = self.server.store.preview_invite(body.get("dormId"), body.get("inviteToken"))
                except ApiError as err:
                    if err.code in {"INVITE_INVALID", "DORM_NOT_FOUND"}:
                        self.server.code_fail_limiter.record_failure(client_ip)
                    raise
                self._send_json(200, res)
                return

            if method == "POST" and path == "/v1/dorms/invites/apply":
                if self.server.code_fail_limiter.is_blocked(client_ip):
                    raise ApiError(429, "CODE_RATE_LIMITED", "邀请码尝试次数过多，请 1 分钟后再试")
                try:
                    res = self.server.store.apply_invite_with_auth(
                        self.headers.get("X-Member-Id", ""),
                        self.headers.get("X-Member-Secret", ""),
                        public_key_b64=body.get("publicKeyB64"),
                        display_name=body.get("displayName"),
                        masked_phone=body.get("maskedPhone"),
                        dorm_id=body.get("dormId"),
                        invite_token=body.get("inviteToken"),
                        on_new_registration=self._make_register_quota_guard(client_ip),
                    )
                except ApiError as err:
                    if err.code in {"INVITE_INVALID", "DORM_NOT_FOUND"}:
                        self.server.code_fail_limiter.record_failure(client_ip)
                    raise
                self._send_json(200, res)
                return

            # /v1/requests/{requestId}/cancel
            if method == "POST" and len(parts) == 4 and parts[0] == "v1" and parts[1] == "requests" and parts[3] == "cancel":
                identity = self._auth_member(allow_register=False)
                res = self.server.store.cancel_join_request(identity, parts[2])
                self._send_json(200, res)
                return

            # /v1/dorms/{dormId}/...
            if len(parts) >= 4 and parts[0] == "v1" and parts[1] == "dorms":
                dorm_id = parts[2]
                sub = parts[3:]

                if method == "POST" and sub == ["lobby", "kick"]:
                    identity = self._auth_member(allow_register=False)
                    self._send_json(200, self.server.store.lobby_kick(identity, dorm_id, body.get("targetMemberId")))
                    return

                if method == "POST" and sub == ["lobby", "leave"]:
                    identity = self._auth_member(allow_register=False)
                    self._send_json(200, self.server.store.leave_or_cancel_lobby(identity, dorm_id))
                    return

                if method == "POST" and sub == ["lobby", "seal"]:
                    identity = self._auth_member(allow_register=False)
                    res = self.server.store.seal_lobby(
                        identity,
                        dorm_id=dorm_id,
                        expected_member_ids=body.get("expectedMemberIds"),
                        key_envelopes=body.get("keyEnvelopes"),
                        creator_payload=body.get("creatorPayload"),
                        expected_member_public_keys=body.get("expectedMemberPublicKeys"),
                    )
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["invite"]:
                    identity = self._auth_member(allow_register=False)
                    res = self.server.store.create_invite(identity, dorm_id, body.get("ttlMinutes", 15))
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["invite", "revoke"]:
                    identity = self._auth_member(allow_register=False)
                    self._send_json(200, self.server.store.revoke_invites(identity, dorm_id))
                    return

                if method == "POST" and len(sub) == 3 and sub[0] == "requests" and sub[2] == "vote":
                    identity = self._auth_member(allow_register=False)
                    res = self.server.store.vote_join_request(
                        identity,
                        dorm_id=dorm_id,
                        request_id=sub[1],
                        decision=body.get("decision"),
                        key_version=body.get("keyVersion"),
                        key_envelope=body.get("keyEnvelope"),
                    )
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["payload"]:
                    identity = self._auth_member(allow_register=False)
                    res = self.server.store.upsert_payload(
                        identity,
                        dorm_id=dorm_id,
                        key_version=body.get("keyVersion"),
                        payload=body.get("payload"),
                        is_manual_update=body.get("isManualUpdate", False),
                    )
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["settings"]:
                    identity = self._auth_member(allow_register=False)
                    res = self.server.store.update_settings(
                        identity,
                        dorm_id=dorm_id,
                        is_locked=body.get("isLocked") if "isLocked" in body else None,
                        max_members=body.get("maxMembers") if "maxMembers" in body else None,
                        dorm_name=body.get("dormName") if "dormName" in body else None,
                    )
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["leave"]:
                    identity = self._auth_member(allow_register=False)
                    self._send_json(200, self.server.store.leave_dorm(identity, dorm_id))
                    return

                if method == "POST" and sub == ["kicks"]:
                    identity = self._auth_member(allow_register=False)
                    res = self.server.store.create_kick_proposal(
                        identity,
                        dorm_id=dorm_id,
                        target_member_id=body.get("targetMemberId"),
                        reason=body.get("reason", ""),
                    )
                    self._send_json(200, res)
                    return

                if method == "POST" and len(sub) == 3 and sub[0] == "kicks" and sub[2] == "vote":
                    identity = self._auth_member(allow_register=False)
                    res = self.server.store.vote_kick_proposal(
                        identity,
                        dorm_id=dorm_id,
                        proposal_id=sub[1],
                        decision=body.get("decision"),
                    )
                    self._send_json(200, res)
                    return

                if method == "POST" and sub == ["keys", "rotate"]:
                    identity = self._auth_member(allow_register=False)
                    res = self.server.store.rotate_room_key(
                        identity,
                        dorm_id=dorm_id,
                        expected_key_version=body.get("expectedKeyVersion"),
                        expected_member_ids=body.get("expectedMemberIds"),
                        key_envelopes=body.get("keyEnvelopes"),
                        reencrypted_payloads=body.get("reencryptedPayloads", {}),
                    )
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
            extra_headers={"Allow": "GET, POST"},
            send_body=send_body,
        )

    def do_GET(self) -> None:
        self._dispatch("GET")

    def do_POST(self) -> None:
        self._dispatch("POST")

    def do_HEAD(self) -> None:
        self._method_not_allowed(send_body=False)

    def __getattr__(self, name: str) -> Any:
        # 拦截 PUT/DELETE/PATCH/OPTIONS/TRACE/PROPFIND 等全部非常规方法，统一返回 JSON 405 而非 HTML 501
        if name.startswith("do_"):
            return self._method_not_allowed
        raise AttributeError(name)


def build_tls_context(cert_path: str, key_path: str) -> ssl.SSLContext:
    ssl_ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ssl_ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ssl_ctx.options |= ssl.OP_NO_COMPRESSION
    ssl_ctx.set_ciphers("ECDHE+AESGCM:ECDHE+CHACHA20:DHE+AESGCM:DHE+CHACHA20:!aNULL:!eNULL:!MD5:!DSS:!RC4:!3DES")
    ssl_ctx.load_cert_chain(certfile=cert_path, keyfile=key_path)
    return ssl_ctx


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

    store = DormStore(DB_PATH)
    httpd = DormHttpServer(
        (BIND_HOST, BIND_PORT),
        store,
        APP_TOKEN,
        ssl_context=ssl_ctx,
    )

    # 使用独立管道 + 守护监听线程响应 SIGTERM/SIGINT，避免信号处理器内直接拿锁或建线程导致重入死锁
    wake_r, wake_w = os.pipe()
    shutdown_triggered = False

    def _shutdown_watcher() -> None:
        try:
            sig = os.read(wake_r, 1)
            if sig == b"s":
                httpd.shutdown()
        except OSError:
            pass

    watcher_thread = threading.Thread(target=_shutdown_watcher, daemon=True)
    watcher_thread.start()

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

    sys.stderr.write(f"[INFO] StarSign Dorm Sync listening on {scheme}://{BIND_HOST}:{BIND_PORT} (db={DB_PATH})\n")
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
