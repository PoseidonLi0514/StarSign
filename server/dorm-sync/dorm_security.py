#!/usr/bin/env python3
"""
StarSign 寝室同步 v2 安全原语、参数校验与限流模块（零第三方依赖）。

职责：
- 统一业务异常模型 ApiError；
- 高熵设备密钥加盐 HMAC-SHA256 哈希与常量时间比对；
- 带 LRU 内存上限的 60 秒滑动窗口限流器；
- 受信任反代 CIDR 解析与规范化 IP 提取；
- 严格请求参数、盲哈希 phoneHash 与 AES-256-GCM 密文格式校验（无任何明文业务数据或曲线运算）；
- 加固 TLS 1.2+ 上下文构建。
"""

from __future__ import annotations

import base64
import binascii
import collections
import hashlib
import hmac
import ipaddress
import re
import secrets
import ssl
import sys
import threading
import time
from typing import Any

# ====================== 协议常量 ======================

MIN_MAX_MEMBERS = 2
MAX_MAX_MEMBERS = 12
DEFAULT_MAX_MEMBERS = 6

MIN_INVITE_TTL_MINUTES = 5
MAX_INVITE_TTL_MINUTES = 7 * 24 * 60  # 7 天
DEFAULT_INVITE_TTL_MINUTES = 60

MIN_INVITE_MAX_USES = 1
MAX_INVITE_MAX_USES = 20

MIN_AUTH_SECRET_LEN = 16
MAX_AUTH_SECRET_LEN = 128

GCM_IV_BYTES = 12
MIN_PAYLOAD_CIPHERTEXT_BYTES = 17
MAX_PAYLOAD_CIPHERTEXT_BYTES = 65536
MAX_SIGN_STAT_COUNT = 1_000_000

UNIFIED_AUTH_ERROR_MSG = "设备身份未注册或鉴权失败"

_ASCII_CTRL_RE = re.compile(r"[\x00-\x1f\x7f]")
_ASCII_DIGITS_RE = re.compile(r"^[0-9]+$")
_ID_RE = re.compile(r"^[A-Za-z0-9_-]{4,64}$")
_HEX_64_RE = re.compile(r"^[0-9a-f]{64}$")
_INVITE_CODE_RE = re.compile(r"^[A-Za-z0-9_-]{12,64}$")


class ApiError(Exception):
    """可预期业务/鉴权异常，由 HTTP 路由层统一转为 JSON 错误响应。"""

    def __init__(self, status: int, code: str, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


def now_ms() -> int:
    return int(time.time() * 1000)


def sha256_hex(raw: str) -> str:
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def hash_auth_secret(auth_secret: str) -> str:
    """使用 16 字节随机盐 + HMAC-SHA256 哈希设备密钥，避免静态哈希跨库关联。"""
    salt = secrets.token_bytes(16)
    digest = hmac.new(salt, auth_secret.encode("utf-8"), hashlib.sha256).hexdigest()
    return f"v2${salt.hex()}${digest}"


def verify_auth_secret(stored_hash: str, auth_secret: str) -> bool:
    """常量时间校验设备密钥哈希。"""
    if not stored_hash.startswith("v2$"):
        return False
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


def parse_trusted_proxies(
    raw: str | set[str] | list[str] | None,
) -> list[ipaddress.IPv4Network | ipaddress.IPv6Network]:
    if not raw:
        return []
    entries = raw.split(",") if isinstance(raw, str) else list(raw)
    networks: list[ipaddress.IPv4Network | ipaddress.IPv6Network] = []
    for item in entries:
        text = str(item).strip()
        if not text:
            continue
        try:
            net = ipaddress.ip_network(text, strict=False)
            # 与 canonicalize_ip 对齐：将 IPv4-mapped IPv6 网段（如 ::ffff:127.0.0.1/128）规整为 IPv4 网段
            if (
                isinstance(net, ipaddress.IPv6Network)
                and net.prefixlen >= 96
                and net.network_address.ipv4_mapped is not None
            ):
                net = ipaddress.IPv4Network((net.network_address.ipv4_mapped, net.prefixlen - 96), strict=False)
            networks.append(net)
        except ValueError:
            sys.stderr.write(f"[WARN] 忽略非法 DORM_TRUSTED_PROXIES 配置项: {text}\n")
    return networks


def canonicalize_ip(ip_str: str) -> tuple[ipaddress.IPv4Address | ipaddress.IPv6Address, str] | None:
    try:
        ip_obj = ipaddress.ip_address(ip_str.strip())
    except ValueError:
        return None
    if isinstance(ip_obj, ipaddress.IPv6Address) and ip_obj.ipv4_mapped is not None:
        ip_obj = ip_obj.ipv4_mapped
    return ip_obj, str(ip_obj)


class SlidingWindowRateLimiter:
    """带 LRU 内存上限与惰性清理的 60 秒滑动窗口限流器，防伪造源 IP 撑爆内存。"""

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
            for key, queue in self._hits.items():
                while queue and queue[0] < cutoff:
                    queue.popleft()
                if not queue:
                    expired_keys.append(key)
            for key in expired_keys:
                del self._hits[key]
        while len(self._hits) >= self._max_keys:
            self._hits.popitem(last=False)

    def allow(self, key: str) -> bool:
        now = time.monotonic()
        cutoff = now - 60.0
        with self._lock:
            queue = self._hits.get(key)
            if queue is not None:
                while queue and queue[0] < cutoff:
                    queue.popleft()
                self._hits.move_to_end(key)
                if len(queue) >= self._limit:
                    return False
                queue.append(now)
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
            queue = self._hits.get(key)
            if queue is None:
                return False
            while queue and queue[0] < cutoff:
                queue.popleft()
            if not queue:
                del self._hits[key]
                return False
            self._hits.move_to_end(key)
            return len(queue) >= self._limit


# ====================== 输入校验原语 ======================

def is_ascii_digits(raw: str) -> bool:
    return bool(_ASCII_DIGITS_RE.fullmatch(raw))


def clean_text(value: Any, field: str, max_len: int, required: bool = True) -> str:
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


def clean_int(value: Any, field: str, min_val: int, max_val: int) -> int:
    if isinstance(value, bool) or not isinstance(value, int):
        raise ApiError(400, "INVALID_PARAM", f"整数字段格式错误：{field}")
    if value < min_val or value > max_val:
        raise ApiError(400, "INVALID_PARAM", f"字段 {field} 必须在 {min_val}..{max_val} 之间")
    return value


def clean_bool(value: Any, field: str, default: bool | None = None) -> bool:
    if value is None:
        if default is not None:
            return default
        raise ApiError(400, "INVALID_PARAM", f"缺少布尔字段：{field}")
    if not isinstance(value, bool):
        raise ApiError(400, "INVALID_PARAM", f"布尔字段格式错误：{field}")
    return value


def clean_identifier(value: Any, field: str) -> str:
    cleaned = clean_text(value, field, 64, required=True)
    if not _ID_RE.fullmatch(cleaned):
        raise ApiError(400, "INVALID_PARAM", f"标识符格式非法：{field}")
    return cleaned


def clean_auth_secret(value: Any) -> str:
    cleaned = clean_text(value, "authSecret", MAX_AUTH_SECRET_LEN, required=True)
    if len(cleaned) < MIN_AUTH_SECRET_LEN:
        raise ApiError(401, "AUTH_FAILED", UNIFIED_AUTH_ERROR_MSG)
    return cleaned


def clean_invite_code(value: Any, field: str = "inviteCode") -> str:
    cleaned = clean_text(value, field, 64, required=True)
    if not _INVITE_CODE_RE.fullmatch(cleaned):
        raise ApiError(404, "INVITE_INVALID", "邀请链接无效或已失效")
    return cleaned


def clean_phone_hash(value: Any, field: str = "phoneHash") -> str:
    cleaned = clean_text(value, field, 64, required=True).lower()
    if not _HEX_64_RE.fullmatch(cleaned):
        raise ApiError(400, "INVALID_PARAM", f"手机号盲哈希格式非法：{field}")
    return cleaned


def clean_base64_bytes(
    value: Any,
    field: str,
    *,
    exact_len: int | None = None,
    min_len: int | None = None,
    max_len: int | None = None,
) -> str:
    cleaned = clean_text(value, field, 131072, required=True)
    try:
        decoded = base64.b64decode(cleaned, validate=True)
    except (binascii.Error, ValueError):
        raise ApiError(400, "INVALID_PARAM", f"Base64 编码非法：{field}")
    length = len(decoded)
    if exact_len is not None and length != exact_len:
        raise ApiError(400, "INVALID_PARAM", f"字段长度不合法：{field}")
    if min_len is not None and length < min_len:
        raise ApiError(400, "INVALID_PARAM", f"字段长度不足：{field}")
    if max_len is not None and length > max_len:
        raise ApiError(400, "INVALID_PARAM", f"字段长度超限：{field}")
    return base64.b64encode(decoded).decode("ascii")


def clean_encrypted_account_input(raw: Any, field_prefix: str = "account") -> dict[str, Any]:
    """校验客户端上传的单条端到端加密账号输入（盲哈希 + 脱敏展示 + AES-256-GCM 密文）。"""
    if not isinstance(raw, dict):
        raise ApiError(400, "INVALID_PARAM", f"加密账号对象格式错误：{field_prefix}")
    phone_hash = clean_phone_hash(raw.get("phoneHash"), f"{field_prefix}.phoneHash")
    display_name = clean_text(raw.get("displayName"), f"{field_prefix}.displayName", 32, required=True)
    masked_phone = clean_text(raw.get("maskedPhone"), f"{field_prefix}.maskedPhone", 32, required=True)
    has_face_photos = clean_bool(raw.get("hasFacePhotos"), f"{field_prefix}.hasFacePhotos", default=False)
    iv_b64 = clean_base64_bytes(raw.get("ivB64"), f"{field_prefix}.ivB64", exact_len=GCM_IV_BYTES)
    ciphertext_b64 = clean_base64_bytes(
        raw.get("ciphertextB64"),
        f"{field_prefix}.ciphertextB64",
        min_len=MIN_PAYLOAD_CIPHERTEXT_BYTES,
        max_len=MAX_PAYLOAD_CIPHERTEXT_BYTES,
    )
    return {
        "phone_hash": phone_hash,
        "display_name": display_name,
        "masked_phone": masked_phone,
        "has_face_photos": 1 if has_face_photos else 0,
        "iv_b64": iv_b64,
        "ciphertext_b64": ciphertext_b64,
    }


def clean_sign_stats_input(raw: Any, field_prefix: str = "stats") -> dict[str, int]:
    """校验客户端上传的纯整数签到次数统计（不含任何 PII）。"""
    if not isinstance(raw, dict):
        raise ApiError(400, "INVALID_PARAM", f"签到统计对象格式错误：{field_prefix}")
    return {
        "other_user_sign": clean_int(raw.get("otherUserSign"), f"{field_prefix}.otherUserSign", 0, MAX_SIGN_STAT_COUNT),
        "photo_sign": clean_int(raw.get("photoSign"), f"{field_prefix}.photoSign", 0, MAX_SIGN_STAT_COUNT),
        "location_sign": clean_int(raw.get("locationSign"), f"{field_prefix}.locationSign", 0, MAX_SIGN_STAT_COUNT),
        "qrcode_sign": clean_int(raw.get("qrcodeSign"), f"{field_prefix}.qrcodeSign", 0, MAX_SIGN_STAT_COUNT),
        "click_sign": clean_int(raw.get("clickSign"), f"{field_prefix}.clickSign", 0, MAX_SIGN_STAT_COUNT),
        "gesture_sign": clean_int(raw.get("gestureSign"), f"{field_prefix}.gestureSign", 0, MAX_SIGN_STAT_COUNT),
        "password_sign": clean_int(raw.get("passwordSign"), f"{field_prefix}.passwordSign", 0, MAX_SIGN_STAT_COUNT),
    }


def build_tls_context(cert_path: str, key_path: str) -> ssl.SSLContext:
    """构建仅允许 TLS 1.2+ 且禁用压缩、重协商与弱套件的服务端 SSLContext。"""
    ssl_ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ssl_ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ssl_ctx.options |= ssl.OP_NO_COMPRESSION
    if hasattr(ssl, "OP_NO_RENEGOTIATION"):
        ssl_ctx.options |= ssl.OP_NO_RENEGOTIATION
    ssl_ctx.set_ciphers(
        "ECDHE+AESGCM:ECDHE+CHACHA20:DHE+AESGCM:DHE+CHACHA20:!aNULL:!eNULL:!MD5:!DSS:!RC4:!3DES"
    )
    ssl_ctx.load_cert_chain(certfile=cert_path, keyfile=key_path)
    return ssl_ctx
