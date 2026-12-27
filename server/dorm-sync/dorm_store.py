#!/usr/bin/env python3
"""
StarSign 寝室同步 v2 数据持久层与核心业务事务（SQLite WAL + 8 张轻量表）。

表结构：
1. identities        : 设备身份与加盐鉴权哈希（无公钥、无明文密码/手机号）
2. dorms             : 寝室元数据、单群主 owner_member_id 与 membership_epoch
3. dorm_members      : 真实入群成员表（二期协作底座核心成员表）
4. dorm_accounts     : 共享代签账号池（统一 SELF / PREIMPORTED / NOMINATED 与盲哈希认领）
5. invites           : 群主短时/限次邀请码（可选 requires_approval）
6. join_requests     : 审批制入群请求（批准后单事务激活并立即清空请求表密文）
7. dorm_events       : 轻量动态日志（每寝室最多保留 50 条）
8. dorm_member_stats : 成员签到次数统计表（纯整数计数，用于寝室内代签排行榜）
"""

from __future__ import annotations

import contextlib
import secrets
import sqlite3
import threading
from collections.abc import Callable, Iterator
from pathlib import Path
from typing import Any

from dorm_security import (
    DEFAULT_INVITE_TTL_MINUTES,
    DEFAULT_MAX_MEMBERS,
    MAX_INVITE_MAX_USES,
    MAX_INVITE_TTL_MINUTES,
    MAX_MAX_MEMBERS,
    MIN_INVITE_MAX_USES,
    MIN_INVITE_TTL_MINUTES,
    MIN_MAX_MEMBERS,
    UNIFIED_AUTH_ERROR_MSG,
    ApiError,
    clean_auth_secret,
    clean_bool,
    clean_encrypted_account_input,
    clean_identifier,
    clean_int,
    clean_invite_code,
    clean_sign_stats_input,
    clean_text,
    hash_auth_secret,
    now_ms,
    sha256_hex,
    verify_auth_secret,
)

MAX_TOTAL_DORMS_DEFAULT = 500
MAX_PENDING_PER_DORM_DEFAULT = 20
MAX_EVENTS_PER_DORM = 50
MIN_COMPATIBLE_SCHEMA_VERSION = 2
SCHEMA_VERSION = 3
REQUEST_TTL_MS = 24 * 60 * 60 * 1000
CLEANUP_THROTTLE_MS = 5_000
PURGE_INTERVAL_MS = 10 * 60 * 1000
PURGE_RETENTION_MS = 7 * 24 * 60 * 60 * 1000
UNNOTIFIED_NOTICE_RETENTION_MS = 30 * 24 * 60 * 60 * 1000
LAST_SEEN_UPDATE_INTERVAL_MS = 5 * 60 * 1000
JOIN_REQUEST_RETRY_WINDOW_MS = 10 * 60 * 1000
JOIN_REQUEST_MAX_PER_WINDOW = 3


class DormStore:
    """线程安全的 SQLite 寝室存储与事务引擎。"""

    def __init__(
        self,
        db_path: Path,
        *,
        max_total_dorms: int = MAX_TOTAL_DORMS_DEFAULT,
        max_pending_per_dorm: int = MAX_PENDING_PER_DORM_DEFAULT,
    ) -> None:
        self.db_path = db_path
        self.max_total_dorms = max(1, max_total_dorms)
        self.max_pending_per_dorm = max(1, max_pending_per_dorm)
        db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._last_cleanup_ms = 0
        self._last_purge_ms = 0
        self._pending_cleanup_ms: int | None = None
        self._pending_purge_ms: int | None = None
        self._conn = sqlite3.connect(
            str(db_path),
            check_same_thread=False,
            isolation_level=None,
            timeout=5.0,
        )
        self._conn.row_factory = sqlite3.Row
        try:
            self._init_schema()
        except BaseException:
            self._conn.close()
            raise

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    @contextlib.contextmanager
    def _tx(self) -> Iterator[sqlite3.Connection]:
        with self._lock:
            self._pending_cleanup_ms = None
            self._pending_purge_ms = None
            self._conn.execute("BEGIN IMMEDIATE")
            try:
                yield self._conn
                self._conn.execute("COMMIT")
                if self._pending_cleanup_ms is not None:
                    self._last_cleanup_ms = self._pending_cleanup_ms
                if self._pending_purge_ms is not None:
                    self._last_purge_ms = self._pending_purge_ms
            except BaseException:
                try:
                    self._conn.execute("ROLLBACK")
                except sqlite3.Error:
                    pass
                raise
            finally:
                self._pending_cleanup_ms = None
                self._pending_purge_ms = None

    def _init_schema(self) -> None:
        with self._lock:
            # PRAGMA journal_mode / synchronous 必须在事务外设置
            self._conn.execute("PRAGMA journal_mode = WAL")
            self._conn.execute("PRAGMA synchronous = NORMAL")
            self._conn.execute("PRAGMA busy_timeout = 5000")

            existing_tables = [
                row[0]
                for row in self._conn.execute(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'"
                ).fetchall()
            ]
            current_version = int(self._conn.execute("PRAGMA user_version").fetchone()[0])
            if existing_tables and not (MIN_COMPATIBLE_SCHEMA_VERSION <= current_version <= SCHEMA_VERSION):
                raise RuntimeError(
                    f"检测到不兼容的旧版数据库 Schema（PRAGMA user_version={current_version}，"
                    f"v2 要求 {MIN_COMPATIBLE_SCHEMA_VERSION}..{SCHEMA_VERSION}）。请先备份并清空旧版 v1 SQLite 数据库后再启动服务。"
                )

            self._conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS identities (
                    member_id TEXT PRIMARY KEY,
                    secret_hash TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    masked_phone TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL,
                    last_seen_at_ms INTEGER NOT NULL
                );

                CREATE TABLE IF NOT EXISTS dorms (
                    dorm_id TEXT PRIMARY KEY,
                    dorm_name TEXT NOT NULL,
                    owner_member_id TEXT NOT NULL,
                    max_members INTEGER NOT NULL,
                    is_locked INTEGER NOT NULL DEFAULT 0,
                    membership_epoch INTEGER NOT NULL DEFAULT 1,
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                );

                CREATE TABLE IF NOT EXISTS dorm_members (
                    dorm_id TEXT NOT NULL,
                    member_id TEXT NOT NULL,
                    role TEXT NOT NULL CHECK(role IN ('OWNER', 'MEMBER')),
                    display_name TEXT NOT NULL,
                    masked_phone TEXT NOT NULL,
                    joined_at_ms INTEGER NOT NULL,
                    PRIMARY KEY (dorm_id, member_id),
                    UNIQUE (member_id)
                );

                CREATE TABLE IF NOT EXISTS dorm_accounts (
                    account_id TEXT PRIMARY KEY,
                    dorm_id TEXT NOT NULL,
                    phone_hash TEXT NOT NULL,
                    owner_member_id TEXT,
                    source_type TEXT NOT NULL CHECK(source_type IN ('SELF', 'PREIMPORTED', 'NOMINATED')),
                    uploaded_by_member_id TEXT NOT NULL,
                    status TEXT NOT NULL CHECK(status IN ('ACTIVE', 'PENDING_NOMINATION')),
                    display_name TEXT NOT NULL,
                    masked_phone TEXT NOT NULL,
                    has_face_photos INTEGER NOT NULL DEFAULT 0,
                    iv_b64 TEXT NOT NULL,
                    ciphertext_b64 TEXT NOT NULL,
                    payload_version INTEGER NOT NULL DEFAULT 1,
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL,
                    UNIQUE (dorm_id, phone_hash)
                );

                CREATE UNIQUE INDEX IF NOT EXISTS idx_dorm_accounts_owner
                    ON dorm_accounts (dorm_id, owner_member_id)
                    WHERE owner_member_id IS NOT NULL;

                CREATE INDEX IF NOT EXISTS idx_dorm_accounts_dorm_status
                    ON dorm_accounts (dorm_id, status);

                CREATE TABLE IF NOT EXISTS invites (
                    invite_id TEXT PRIMARY KEY,
                    dorm_id TEXT NOT NULL,
                    token_hash TEXT NOT NULL UNIQUE,
                    created_by_member_id TEXT NOT NULL,
                    requires_approval INTEGER NOT NULL DEFAULT 0,
                    max_uses INTEGER NOT NULL,
                    used_count INTEGER NOT NULL DEFAULT 0,
                    expires_at_ms INTEGER NOT NULL,
                    is_revoked INTEGER NOT NULL DEFAULT 0,
                    created_at_ms INTEGER NOT NULL
                );

                CREATE INDEX IF NOT EXISTS idx_invites_dorm_active
                    ON invites (dorm_id, is_revoked, expires_at_ms);

                CREATE TABLE IF NOT EXISTS join_requests (
                    request_id TEXT PRIMARY KEY,
                    dorm_id TEXT NOT NULL,
                    invite_id TEXT NOT NULL,
                    applicant_member_id TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    masked_phone TEXT NOT NULL,
                    phone_hash TEXT NOT NULL,
                    has_face_photos INTEGER NOT NULL DEFAULT 0,
                    iv_b64 TEXT NOT NULL,
                    ciphertext_b64 TEXT NOT NULL,
                    status TEXT NOT NULL CHECK(status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', 'EXPIRED')),
                    expires_at_ms INTEGER NOT NULL,
                    notified_at_ms INTEGER,
                    created_at_ms INTEGER NOT NULL,
                    resolved_at_ms INTEGER
                );

                CREATE INDEX IF NOT EXISTS idx_join_requests_dorm_status
                    ON join_requests (dorm_id, status);

                CREATE INDEX IF NOT EXISTS idx_join_requests_applicant_status
                    ON join_requests (applicant_member_id, status);

                CREATE TABLE IF NOT EXISTS dorm_events (
                    event_id TEXT PRIMARY KEY,
                    dorm_id TEXT NOT NULL,
                    event_type TEXT NOT NULL,
                    actor_name TEXT NOT NULL,
                    summary TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL
                );

                CREATE INDEX IF NOT EXISTS idx_dorm_events_dorm_time
                    ON dorm_events (dorm_id, created_at_ms DESC, event_id DESC);

                CREATE TABLE IF NOT EXISTS dorm_member_stats (
                    dorm_id TEXT NOT NULL,
                    member_id TEXT NOT NULL,
                    other_user_sign INTEGER NOT NULL DEFAULT 0,
                    photo_sign INTEGER NOT NULL DEFAULT 0,
                    location_sign INTEGER NOT NULL DEFAULT 0,
                    qrcode_sign INTEGER NOT NULL DEFAULT 0,
                    click_sign INTEGER NOT NULL DEFAULT 0,
                    gesture_sign INTEGER NOT NULL DEFAULT 0,
                    password_sign INTEGER NOT NULL DEFAULT 0,
                    updated_at_ms INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (dorm_id, member_id)
                );

                CREATE INDEX IF NOT EXISTS idx_dorm_member_stats_dorm
                    ON dorm_member_stats (dorm_id);
                """
            )
            self._conn.execute(f"PRAGMA user_version = {SCHEMA_VERSION}")

    # ====================== 内部辅助方法（须在事务内调用） ======================

    def _bump_epoch_locked(self, conn: sqlite3.Connection, dorm_id: str, now: int) -> None:
        conn.execute(
            "UPDATE dorms SET membership_epoch = membership_epoch + 1, updated_at_ms = ? WHERE dorm_id = ?",
            (now, dorm_id),
        )

    def _add_event_locked(
        self,
        conn: sqlite3.Connection,
        dorm_id: str,
        event_type: str,
        actor_name: str,
        summary: str,
        now: int,
    ) -> None:
        event_id = f"ev_{secrets.token_hex(10)}"
        conn.execute(
            """
            INSERT INTO dorm_events (event_id, dorm_id, event_type, actor_name, summary, created_at_ms)
            VALUES (?, ?, ?, ?, ?, ?)
            """,
            (event_id, dorm_id, event_type, actor_name[:32], summary[:160], now),
        )
        # 仅保留最近 50 条动态日志
        conn.execute(
            """
            DELETE FROM dorm_events
            WHERE dorm_id = ?
              AND event_id NOT IN (
                  SELECT event_id FROM dorm_events
                  WHERE dorm_id = ?
                  ORDER BY created_at_ms DESC, event_id DESC
                  LIMIT ?
              )
            """,
            (dorm_id, dorm_id, MAX_EVENTS_PER_DORM),
        )

    def _cleanup_dorm_expirations_locked(self, conn: sqlite3.Connection, dorm_id: str, now: int) -> None:
        """清理单个寝室已过期的待审入群请求与已过期邀请码，并递增 membership_epoch 保证 ifEpoch 一致性。"""
        expired_reqs = conn.execute(
            """
            UPDATE join_requests
            SET status = 'EXPIRED', iv_b64 = '', ciphertext_b64 = '', resolved_at_ms = ?
            WHERE dorm_id = ? AND status = 'PENDING' AND expires_at_ms <= ?
            """,
            (now, dorm_id, now),
        ).rowcount
        expired_invites = conn.execute(
            """
            UPDATE invites
            SET is_revoked = 1
            WHERE dorm_id = ? AND is_revoked = 0 AND expires_at_ms <= ?
            """,
            (dorm_id, now),
        ).rowcount
        if expired_reqs > 0 or expired_invites > 0:
            self._bump_epoch_locked(conn, dorm_id, now)

    def _cleanup_global_if_needed_locked(self, conn: sqlite3.Connection, now: int) -> None:
        if now - self._last_cleanup_ms >= CLEANUP_THROTTLE_MS:
            self._pending_cleanup_ms = now
            affected_dorms = {
                row["dorm_id"]
                for row in conn.execute(
                    """
                    SELECT DISTINCT dorm_id FROM join_requests
                    WHERE status = 'PENDING' AND expires_at_ms <= ?
                    UNION
                    SELECT DISTINCT dorm_id FROM invites
                    WHERE is_revoked = 0 AND expires_at_ms <= ?
                    """,
                    (now, now),
                ).fetchall()
            }
            if affected_dorms:
                conn.execute(
                    """
                    UPDATE join_requests
                    SET status = 'EXPIRED', iv_b64 = '', ciphertext_b64 = '', resolved_at_ms = ?
                    WHERE status = 'PENDING' AND expires_at_ms <= ?
                    """,
                    (now, now),
                )
                conn.execute(
                    """
                    UPDATE invites
                    SET is_revoked = 1
                    WHERE is_revoked = 0 AND expires_at_ms <= ?
                    """,
                    (now,),
                )
                for dorm_id in affected_dorms:
                    self._bump_epoch_locked(conn, dorm_id, now)

        if now - self._last_purge_ms >= PURGE_INTERVAL_MS:
            self._pending_purge_ms = now
            cutoff = now - PURGE_RETENTION_MS
            unnotified_cutoff = now - UNNOTIFIED_NOTICE_RETENTION_MS
            conn.execute(
                """
                DELETE FROM join_requests
                WHERE status IN ('APPROVED', 'REJECTED', 'CANCELLED', 'EXPIRED')
                  AND (
                      (COALESCE(resolved_at_ms, created_at_ms) < ?
                       AND (status NOT IN ('REJECTED', 'EXPIRED') OR notified_at_ms IS NOT NULL))
                      OR (status IN ('REJECTED', 'EXPIRED')
                          AND notified_at_ms IS NULL
                          AND COALESCE(resolved_at_ms, created_at_ms) < ?)
                  )
                """,
                (cutoff, unnotified_cutoff),
            )
            conn.execute(
                """
                DELETE FROM invites
                WHERE (is_revoked = 1 OR expires_at_ms < ?) AND created_at_ms < ?
                """,
                (cutoff, cutoff),
            )

    def _expire_member_pending_requests_locked(
        self, conn: sqlite3.Connection, member_id: str, now: int
    ) -> None:
        expired_dorms = [
            row["dorm_id"]
            for row in conn.execute(
                """
                SELECT DISTINCT dorm_id FROM join_requests
                WHERE applicant_member_id = ? AND status = 'PENDING' AND expires_at_ms <= ?
                """,
                (member_id, now),
            ).fetchall()
        ]
        if not expired_dorms:
            return
        conn.execute(
            """
            UPDATE join_requests
            SET status = 'EXPIRED', iv_b64 = '', ciphertext_b64 = '', resolved_at_ms = ?
            WHERE applicant_member_id = ? AND status = 'PENDING' AND expires_at_ms <= ?
            """,
            (now, member_id, now),
        )
        for dorm_id in expired_dorms:
            self._bump_epoch_locked(conn, dorm_id, now)

    def _clear_old_notices_for_member_locked(
        self, conn: sqlite3.Connection, member_id: str, now: int
    ) -> None:
        conn.execute(
            """
            UPDATE join_requests
            SET notified_at_ms = ?
            WHERE applicant_member_id = ?
              AND status IN ('REJECTED', 'EXPIRED')
              AND notified_at_ms IS NULL
            """,
            (now, member_id),
        )

    def _auth_locked(
        self,
        conn: sqlite3.Connection,
        raw_member_id: Any,
        raw_auth_secret: Any,
        *,
        allow_register: bool = False,
        display_name: Any = None,
        masked_phone: Any = None,
        on_new_registration: Callable[[], None] | None = None,
        now: int,
    ) -> sqlite3.Row:
        try:
            member_id = clean_identifier(raw_member_id, "memberId")
            auth_secret = clean_auth_secret(raw_auth_secret)
        except ApiError:
            raise ApiError(401, "AUTH_FAILED", UNIFIED_AUTH_ERROR_MSG)

        row = conn.execute("SELECT * FROM identities WHERE member_id = ?", (member_id,)).fetchone()
        if row is not None:
            if not verify_auth_secret(row["secret_hash"], auth_secret):
                raise ApiError(401, "AUTH_FAILED", UNIFIED_AUTH_ERROR_MSG)
            new_name = (
                clean_text(display_name, "displayName", 32, required=True)
                if display_name is not None
                else row["display_name"]
            )
            new_phone = (
                clean_text(masked_phone, "maskedPhone", 32, required=True)
                if masked_phone is not None
                else row["masked_phone"]
            )
            profile_changed = new_name != row["display_name"] or new_phone != row["masked_phone"]
            needs_last_seen_update = now - int(row["last_seen_at_ms"]) >= LAST_SEEN_UPDATE_INTERVAL_MS
            if profile_changed or needs_last_seen_update:
                conn.execute(
                    """
                    UPDATE identities
                    SET display_name = ?, masked_phone = ?, last_seen_at_ms = ?
                    WHERE member_id = ?
                    """,
                    (new_name, new_phone, now, member_id),
                )
            if profile_changed:
                membership = conn.execute(
                    "SELECT dorm_id FROM dorm_members WHERE member_id = ?",
                    (member_id,),
                ).fetchone()
                if membership is not None:
                    conn.execute(
                        """
                        UPDATE dorm_members
                        SET display_name = ?, masked_phone = ?
                        WHERE dorm_id = ? AND member_id = ?
                        """,
                        (new_name, new_phone, membership["dorm_id"], member_id),
                    )
                    self._bump_epoch_locked(conn, membership["dorm_id"], now)
                return conn.execute("SELECT * FROM identities WHERE member_id = ?", (member_id,)).fetchone()
            return row

        if not allow_register:
            raise ApiError(401, "AUTH_FAILED", UNIFIED_AUTH_ERROR_MSG)

        cleaned_name = clean_text(display_name, "displayName", 32, required=True)
        cleaned_phone = clean_text(masked_phone, "maskedPhone", 32, required=True)
        if on_new_registration is not None:
            on_new_registration()
        secret_hash = hash_auth_secret(auth_secret)
        conn.execute(
            """
            INSERT INTO identities (member_id, secret_hash, display_name, masked_phone, created_at_ms, last_seen_at_ms)
            VALUES (?, ?, ?, ?, ?, ?)
            """,
            (member_id, secret_hash, cleaned_name, cleaned_phone, now, now),
        )
        return conn.execute("SELECT * FROM identities WHERE member_id = ?", (member_id,)).fetchone()

    def _require_member_locked(
        self,
        conn: sqlite3.Connection,
        dorm_id: str,
        member_id: str,
        *,
        require_owner: bool = False,
    ) -> tuple[sqlite3.Row, sqlite3.Row]:
        cleaned_dorm_id = clean_identifier(dorm_id, "dormId")
        dorm = conn.execute("SELECT * FROM dorms WHERE dorm_id = ?", (cleaned_dorm_id,)).fetchone()
        if dorm is None:
            raise ApiError(404, "DORM_NOT_FOUND", "寝室不存在或已解散")
        member = conn.execute(
            "SELECT * FROM dorm_members WHERE dorm_id = ? AND member_id = ?",
            (cleaned_dorm_id, member_id),
        ).fetchone()
        if member is None:
            raise ApiError(403, "NOT_A_MEMBER", "你不是该寝室成员")
        if require_owner and member["role"] != "OWNER":
            raise ApiError(403, "OWNER_REQUIRED", "仅寝室群主可执行此操作")
        return dorm, member

    def _ensure_not_in_any_dorm_or_pending_locked(
        self, conn: sqlite3.Connection, member_id: str, now: int
    ) -> None:
        membership = conn.execute(
            "SELECT dorm_id FROM dorm_members WHERE member_id = ?",
            (member_id,),
        ).fetchone()
        if membership is not None:
            raise ApiError(409, "ALREADY_IN_DORM", "你已在寝室中，请先退出当前寝室")
        self._expire_member_pending_requests_locked(conn, member_id, now)
        pending = conn.execute(
            "SELECT request_id FROM join_requests WHERE applicant_member_id = ? AND status = 'PENDING'",
            (member_id,),
        ).fetchone()
        if pending is not None:
            raise ApiError(409, "REQUEST_ALREADY_PENDING", "你已有待审批的入群申请，请先等待结果或取消原申请")

    def _count_dorm_occupancy_locked(self, conn: sqlite3.Connection, dorm_id: str) -> tuple[int, int]:
        member_count = int(
            conn.execute("SELECT COUNT(*) FROM dorm_members WHERE dorm_id = ?", (dorm_id,)).fetchone()[0]
        )
        active_account_count = int(
            conn.execute(
                "SELECT COUNT(*) FROM dorm_accounts WHERE dorm_id = ? AND status = 'ACTIVE'",
                (dorm_id,),
            ).fetchone()[0]
        )
        return member_count, active_account_count

    def _upsert_or_claim_self_account_locked(
        self,
        conn: sqlite3.Connection,
        dorm: sqlite3.Row,
        member_id: str,
        account_in: dict[str, Any],
        now: int,
    ) -> tuple[str, bool]:
        """
        将成员本人加密账号写入 dorm_accounts；若匹配同寝室未认领托管账号的 phone_hash，
        则在事务内原子升格为 SELF + ACTIVE 并覆盖最新密文。

        返回: (account_id, was_claimed)
        """
        dorm_id = dorm["dorm_id"]
        phone_hash = account_in["phone_hash"]

        existing_by_hash = conn.execute(
            "SELECT * FROM dorm_accounts WHERE dorm_id = ? AND phone_hash = ?",
            (dorm_id, phone_hash),
        ).fetchone()

        if existing_by_hash is not None:
            existing_owner = existing_by_hash["owner_member_id"]
            if existing_owner is not None and existing_owner != member_id:
                raise ApiError(409, "PHONE_ALREADY_CLAIMED", "该手机号已由寝室其他成员认领")

            was_claimed = existing_owner is None
            if was_claimed:
                # 严禁已绑定本人 SELF 槽位的成员借 PUT /accounts/self 认领并覆盖其他未认领托管账号
                existing_self = conn.execute(
                    """
                    SELECT account_id FROM dorm_accounts
                    WHERE dorm_id = ? AND owner_member_id = ? AND account_id != ?
                    """,
                    (dorm_id, member_id, existing_by_hash["account_id"]),
                ).fetchone()
                if existing_self is not None:
                    raise ApiError(
                        409,
                        "CLAIM_NOT_ALLOWED",
                        "当前成员已绑定本人账号，禁止认领或覆盖其他未认领托管账号",
                    )
                # 若原槽位是 PENDING_NOMINATION，升格为 ACTIVE 前校验名额
                if existing_by_hash["status"] != "ACTIVE":
                    _, active_count = self._count_dorm_occupancy_locked(conn, dorm_id)
                    if active_count + 1 > int(dorm["max_members"]):
                        raise ApiError(409, "DORM_FULL", "寝室活跃账号名额已满，请联系群主调高人数上限或清理未认领账号")

            conn.execute(
                """
                UPDATE dorm_accounts
                SET owner_member_id = ?,
                    source_type = 'SELF',
                    uploaded_by_member_id = ?,
                    status = 'ACTIVE',
                    display_name = ?,
                    masked_phone = ?,
                    has_face_photos = ?,
                    iv_b64 = ?,
                    ciphertext_b64 = ?,
                    payload_version = payload_version + 1,
                    updated_at_ms = ?
                WHERE account_id = ?
                """,
                (
                    member_id,
                    member_id,
                    account_in["display_name"],
                    account_in["masked_phone"],
                    account_in["has_face_photos"],
                    account_in["iv_b64"],
                    account_in["ciphertext_b64"],
                    now,
                    existing_by_hash["account_id"],
                ),
            )
            return existing_by_hash["account_id"], was_claimed

        # 不存在同 phone_hash 槽位：检查本人是否已有旧 SELF 槽位
        existing_self = conn.execute(
            "SELECT * FROM dorm_accounts WHERE dorm_id = ? AND owner_member_id = ?",
            (dorm_id, member_id),
        ).fetchone()
        if existing_self is not None:
            conn.execute(
                """
                UPDATE dorm_accounts
                SET phone_hash = ?,
                    source_type = 'SELF',
                    uploaded_by_member_id = ?,
                    status = 'ACTIVE',
                    display_name = ?,
                    masked_phone = ?,
                    has_face_photos = ?,
                    iv_b64 = ?,
                    ciphertext_b64 = ?,
                    payload_version = payload_version + 1,
                    updated_at_ms = ?
                WHERE account_id = ?
                """,
                (
                    phone_hash,
                    member_id,
                    account_in["display_name"],
                    account_in["masked_phone"],
                    account_in["has_face_photos"],
                    account_in["iv_b64"],
                    account_in["ciphertext_b64"],
                    now,
                    existing_self["account_id"],
                ),
            )
            return existing_self["account_id"], False

        _, active_count = self._count_dorm_occupancy_locked(conn, dorm_id)
        if active_count + 1 > int(dorm["max_members"]):
            raise ApiError(409, "DORM_FULL", "寝室活跃账号名额已满，请联系群主调高人数上限或清理未认领账号")

        account_id = self._insert_account_locked(
            conn,
            dorm_id=dorm_id,
            account_in=account_in,
            owner_member_id=member_id,
            source_type="SELF",
            uploaded_by_member_id=member_id,
            status="ACTIVE",
            now=now,
        )
        return account_id, False

    def _insert_account_locked(
        self,
        conn: sqlite3.Connection,
        *,
        dorm_id: str,
        account_in: dict[str, Any],
        owner_member_id: str | None,
        source_type: str,
        uploaded_by_member_id: str,
        status: str,
        now: int,
    ) -> str:
        account_id = f"acc_{secrets.token_hex(10)}"
        conn.execute(
            """
            INSERT INTO dorm_accounts (
                account_id, dorm_id, phone_hash, owner_member_id, source_type,
                uploaded_by_member_id, status, display_name, masked_phone,
                has_face_photos, iv_b64, ciphertext_b64, payload_version,
                created_at_ms, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
            """,
            (
                account_id,
                dorm_id,
                account_in["phone_hash"],
                owner_member_id,
                source_type,
                uploaded_by_member_id,
                status,
                account_in["display_name"],
                account_in["masked_phone"],
                account_in["has_face_photos"],
                account_in["iv_b64"],
                account_in["ciphertext_b64"],
                now,
                now,
            ),
        )
        return account_id

    def _remove_member_records_locked(
        self, conn: sqlite3.Connection, dorm_id: str, member_id: str
    ) -> None:
        conn.execute("DELETE FROM dorm_members WHERE dorm_id = ? AND member_id = ?", (dorm_id, member_id))
        conn.execute("DELETE FROM dorm_member_stats WHERE dorm_id = ? AND member_id = ?", (dorm_id, member_id))
        conn.execute("DELETE FROM dorm_accounts WHERE dorm_id = ? AND owner_member_id = ?", (dorm_id, member_id))
        conn.execute(
            """
            DELETE FROM dorm_accounts
            WHERE dorm_id = ? AND status = 'PENDING_NOMINATION' AND uploaded_by_member_id = ?
            """,
            (dorm_id, member_id),
        )

    def _ensure_dorm_join_slot_locked(
        self, conn: sqlite3.Connection, dorm: sqlite3.Row, phone_hash: str
    ) -> None:
        cid = dorm["dorm_id"]
        member_count, active_account_count = self._count_dorm_occupancy_locked(conn, cid)
        max_members = int(dorm["max_members"])
        if member_count >= max_members:
            raise ApiError(409, "DORM_FULL", "该寝室成员人数已满")
        existing_acc = conn.execute(
            "SELECT owner_member_id, status FROM dorm_accounts WHERE dorm_id = ? AND phone_hash = ?",
            (cid, phone_hash),
        ).fetchone()
        if existing_acc is not None and existing_acc["owner_member_id"] is not None:
            raise ApiError(409, "PHONE_ALREADY_CLAIMED", "该手机号已由寝室其他成员认领")
        will_reuse_active_slot = existing_acc is not None and existing_acc["status"] == "ACTIVE"
        if not will_reuse_active_slot and active_account_count + 1 > max_members:
            raise ApiError(409, "DORM_FULL", "寝室活跃账号名额已满，请联系群主调高人数上限或清理未认领账号")

    @staticmethod
    def _empty_state_dict(
        now: int,
        *,
        status: str = "NONE",
        pending_request: dict[str, Any] | None = None,
        recent_notice: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        return {
            "status": status,
            "serverTimeMs": now,
            "dorm": None,
            "members": [],
            "accounts": [],
            "pendingJoinRequests": [],
            "pendingNominations": [],
            "pendingRequest": pending_request,
            "activeInvite": None,
            "events": [],
            "recentNotice": recent_notice,
        }

    def _dissolve_dorm_locked(self, conn: sqlite3.Connection, dorm_id: str) -> None:
        conn.execute("DELETE FROM dorm_events WHERE dorm_id = ?", (dorm_id,))
        conn.execute("DELETE FROM dorm_member_stats WHERE dorm_id = ?", (dorm_id,))
        conn.execute("DELETE FROM join_requests WHERE dorm_id = ?", (dorm_id,))
        conn.execute("DELETE FROM invites WHERE dorm_id = ?", (dorm_id,))
        conn.execute("DELETE FROM dorm_accounts WHERE dorm_id = ?", (dorm_id,))
        conn.execute("DELETE FROM dorm_members WHERE dorm_id = ?", (dorm_id,))
        conn.execute("DELETE FROM dorms WHERE dorm_id = ?", (dorm_id,))

    def _load_valid_invite_locked(
        self, conn: sqlite3.Connection, dorm_id_raw: Any, invite_code_raw: Any, now: int
    ) -> tuple[sqlite3.Row, sqlite3.Row]:
        dorm_id = clean_identifier(dorm_id_raw, "dormId")
        invite_code = clean_invite_code(invite_code_raw, "inviteCode")
        dorm = conn.execute("SELECT * FROM dorms WHERE dorm_id = ?", (dorm_id,)).fetchone()
        if dorm is None:
            raise ApiError(404, "DORM_NOT_FOUND", "邀请对应的寝室不存在或已解散")
        self._cleanup_dorm_expirations_locked(conn, dorm_id, now)
        token_hash = sha256_hex(invite_code)
        invite = conn.execute(
            "SELECT * FROM invites WHERE dorm_id = ? AND token_hash = ?",
            (dorm_id, token_hash),
        ).fetchone()
        if invite is None or int(invite["is_revoked"]) != 0 or int(invite["expires_at_ms"]) <= now:
            raise ApiError(404, "INVITE_INVALID", "邀请链接无效、已过期或已作废")
        if int(invite["used_count"]) >= int(invite["max_uses"]):
            raise ApiError(409, "INVITE_EXHAUSTED", "该邀请链接的使用次数已达上限")
        return dorm, invite

    def _serialize_invite_locked(self, invite: sqlite3.Row | None) -> dict[str, Any] | None:
        if invite is None:
            return None
        return {
            "inviteId": invite["invite_id"],
            "requiresApproval": bool(invite["requires_approval"]),
            "maxUses": int(invite["max_uses"]),
            "usedCount": int(invite["used_count"]),
            "expiresAtMs": int(invite["expires_at_ms"]),
            "createdAtMs": int(invite["created_at_ms"]),
        }

    def _build_state_dict_locked(
        self,
        conn: sqlite3.Connection,
        member_id: str,
        now: int,
    ) -> dict[str, Any]:
        """构建完整 GET /v2/me/state 快照字典（供所有变更接口与全量查询复用）。"""
        self._cleanup_global_if_needed_locked(conn, now)

        membership = conn.execute(
            "SELECT * FROM dorm_members WHERE member_id = ?",
            (member_id,),
        ).fetchone()
        if membership is not None:
            dorm_id = membership["dorm_id"]
            self._cleanup_dorm_expirations_locked(conn, dorm_id, now)
            dorm = conn.execute("SELECT * FROM dorms WHERE dorm_id = ?", (dorm_id,)).fetchone()
            if dorm is None:
                # 防御性清理异常孤立成员记录
                conn.execute("DELETE FROM dorm_members WHERE member_id = ?", (member_id,))
                conn.execute("DELETE FROM dorm_member_stats WHERE member_id = ?", (member_id,))
            else:
                epoch = int(dorm["membership_epoch"])
                is_owner = membership["role"] == "OWNER"
                member_rows = conn.execute(
                    """
                    SELECT member_id, role, display_name, masked_phone, joined_at_ms
                    FROM dorm_members
                    WHERE dorm_id = ?
                    ORDER BY CASE WHEN role = 'OWNER' THEN 0 ELSE 1 END, joined_at_ms ASC, member_id ASC
                    """,
                    (dorm_id,),
                ).fetchall()
                stat_rows = conn.execute(
                    """
                    SELECT member_id, other_user_sign, photo_sign, location_sign, qrcode_sign,
                           click_sign, gesture_sign, password_sign, updated_at_ms
                    FROM dorm_member_stats
                    WHERE dorm_id = ?
                    """,
                    (dorm_id,),
                ).fetchall()
                stats_by_member = {
                    row["member_id"]: {
                        "otherUserSign": int(row["other_user_sign"]),
                        "photoSign": int(row["photo_sign"]),
                        "locationSign": int(row["location_sign"]),
                        "qrcodeSign": int(row["qrcode_sign"]),
                        "clickSign": int(row["click_sign"]),
                        "gestureSign": int(row["gesture_sign"]),
                        "passwordSign": int(row["password_sign"]),
                        "updatedAtMs": int(row["updated_at_ms"]),
                    }
                    for row in stat_rows
                }
                members = [
                    {
                        "memberId": row["member_id"],
                        "role": row["role"],
                        "displayName": row["display_name"],
                        "maskedPhone": row["masked_phone"],
                        "joinedAtMs": int(row["joined_at_ms"]),
                        "signStats": stats_by_member.get(row["member_id"]),
                    }
                    for row in member_rows
                ]
                member_name_map = {row["member_id"]: row["display_name"] for row in member_rows}

                account_rows = conn.execute(
                    """
                    SELECT * FROM dorm_accounts
                    WHERE dorm_id = ? AND status = 'ACTIVE'
                    ORDER BY created_at_ms ASC, account_id ASC
                    """,
                    (dorm_id,),
                ).fetchall()
                accounts = [
                    {
                        "accountId": row["account_id"],
                        "dormId": row["dorm_id"],
                        "phoneHash": row["phone_hash"],
                        "ownerMemberId": row["owner_member_id"],
                        "sourceType": row["source_type"],
                        "uploadedByMemberId": row["uploaded_by_member_id"],
                        "displayName": row["display_name"],
                        "maskedPhone": row["masked_phone"],
                        "hasFacePhotos": bool(row["has_face_photos"]),
                        "ivB64": row["iv_b64"],
                        "ciphertextB64": row["ciphertext_b64"],
                        "payloadVersion": int(row["payload_version"]),
                        "createdAtMs": int(row["created_at_ms"]),
                        "updatedAtMs": int(row["updated_at_ms"]),
                    }
                    for row in account_rows
                ]

                if is_owner:
                    join_req_rows = conn.execute(
                        """
                        SELECT request_id, dorm_id, applicant_member_id, display_name, masked_phone,
                               phone_hash, has_face_photos, expires_at_ms, created_at_ms
                        FROM join_requests
                        WHERE dorm_id = ? AND status = 'PENDING' AND expires_at_ms > ?
                        ORDER BY created_at_ms ASC
                        """,
                        (dorm_id, now),
                    ).fetchall()
                    pending_join_requests = [
                        {
                            "requestId": row["request_id"],
                            "dormId": row["dorm_id"],
                            "applicantMemberId": row["applicant_member_id"],
                            "displayName": row["display_name"],
                            "maskedPhone": row["masked_phone"],
                            "phoneHash": row["phone_hash"],
                            "hasFacePhotos": bool(row["has_face_photos"]),
                            "expiresAtMs": int(row["expires_at_ms"]),
                            "createdAtMs": int(row["created_at_ms"]),
                        }
                        for row in join_req_rows
                    ]

                    nomination_rows = conn.execute(
                        """
                        SELECT account_id, dorm_id, uploaded_by_member_id, display_name, masked_phone,
                               has_face_photos, created_at_ms
                        FROM dorm_accounts
                        WHERE dorm_id = ? AND status = 'PENDING_NOMINATION'
                        ORDER BY created_at_ms ASC
                        """,
                        (dorm_id,),
                    ).fetchall()
                    invite_row = conn.execute(
                        """
                        SELECT * FROM invites
                        WHERE dorm_id = ? AND is_revoked = 0 AND expires_at_ms > ? AND used_count < max_uses
                        ORDER BY created_at_ms DESC
                        LIMIT 1
                        """,
                        (dorm_id, now),
                    ).fetchone()
                    active_invite = self._serialize_invite_locked(invite_row)
                else:
                    pending_join_requests = []
                    nomination_rows = conn.execute(
                        """
                        SELECT account_id, dorm_id, uploaded_by_member_id, display_name, masked_phone,
                               has_face_photos, created_at_ms
                        FROM dorm_accounts
                        WHERE dorm_id = ? AND status = 'PENDING_NOMINATION' AND uploaded_by_member_id = ?
                        ORDER BY created_at_ms ASC
                        """,
                        (dorm_id, member_id),
                    ).fetchall()
                    active_invite = None

                pending_nominations = [
                    {
                        "accountId": row["account_id"],
                        "dormId": row["dorm_id"],
                        "uploadedByMemberId": row["uploaded_by_member_id"],
                        "uploadedByName": member_name_map.get(row["uploaded_by_member_id"], "寝室成员"),
                        "displayName": row["display_name"],
                        "maskedPhone": row["masked_phone"],
                        "hasFacePhotos": bool(row["has_face_photos"]),
                        "createdAtMs": int(row["created_at_ms"]),
                    }
                    for row in nomination_rows
                ]

                event_rows = conn.execute(
                    """
                    SELECT event_id, event_type, actor_name, summary, created_at_ms
                    FROM dorm_events
                    WHERE dorm_id = ?
                    ORDER BY created_at_ms DESC, event_id DESC
                    LIMIT ?
                    """,
                    (dorm_id, MAX_EVENTS_PER_DORM),
                ).fetchall()
                events = [
                    {
                        "eventId": row["event_id"],
                        "eventType": row["event_type"],
                        "actorName": row["actor_name"],
                        "summary": row["summary"],
                        "createdAtMs": int(row["created_at_ms"]),
                    }
                    for row in event_rows
                ]

                return {
                    "status": "ACTIVE",
                    "serverTimeMs": now,
                    "dorm": {
                        "dormId": dorm["dorm_id"],
                        "dormName": dorm["dorm_name"],
                        "ownerMemberId": dorm["owner_member_id"],
                        "myRole": membership["role"],
                        "maxMembers": int(dorm["max_members"]),
                        "isLocked": bool(dorm["is_locked"]),
                        "membershipEpoch": epoch,
                        "memberCount": len(members),
                        "activeAccountCount": len(accounts),
                        "createdAtMs": int(dorm["created_at_ms"]),
                        "updatedAtMs": int(dorm["updated_at_ms"]),
                    },
                    "members": members,
                    "accounts": accounts,
                    "pendingJoinRequests": pending_join_requests,
                    "pendingNominations": pending_nominations,
                    "pendingRequest": None,
                    "activeInvite": active_invite,
                    "events": events,
                    "recentNotice": None,
                }

        # 检查待审批入群申请
        pending_row = conn.execute(
            """
            SELECT r.*, d.dorm_name AS joined_dorm_name
            FROM join_requests r
            LEFT JOIN dorms d ON r.dorm_id = d.dorm_id
            WHERE r.applicant_member_id = ? AND r.status = 'PENDING'
            ORDER BY r.created_at_ms DESC
            LIMIT 1
            """,
            (member_id,),
        ).fetchone()
        if pending_row is not None:
            if int(pending_row["expires_at_ms"]) <= now or pending_row["joined_dorm_name"] is None:
                new_status = "EXPIRED" if pending_row["joined_dorm_name"] is not None else "CANCELLED"
                conn.execute(
                    """
                    UPDATE join_requests
                    SET status = ?, iv_b64 = '', ciphertext_b64 = '', resolved_at_ms = ?
                    WHERE request_id = ?
                    """,
                    (new_status, now, pending_row["request_id"]),
                )
                if pending_row["joined_dorm_name"] is not None:
                    self._bump_epoch_locked(conn, pending_row["dorm_id"], now)
            else:
                return self._empty_state_dict(
                    now,
                    status="PENDING",
                    pending_request={
                        "requestId": pending_row["request_id"],
                        "dormId": pending_row["dorm_id"],
                        "dormName": pending_row["joined_dorm_name"],
                        "status": "PENDING",
                        "expiresAtMs": int(pending_row["expires_at_ms"]),
                        "createdAtMs": int(pending_row["created_at_ms"]),
                    },
                )

        # NONE 状态：查询一条尚未消费的拒绝/过期通知
        notice_row = conn.execute(
            """
            SELECT r.request_id, r.status, r.resolved_at_ms, r.created_at_ms, d.dorm_name AS joined_dorm_name
            FROM join_requests r
            LEFT JOIN dorms d ON r.dorm_id = d.dorm_id
            WHERE r.applicant_member_id = ?
              AND r.status IN ('REJECTED', 'EXPIRED')
              AND r.notified_at_ms IS NULL
            ORDER BY COALESCE(r.resolved_at_ms, r.created_at_ms) DESC
            LIMIT 1
            """,
            (member_id,),
        ).fetchone()
        recent_notice: dict[str, Any] | None = None
        if notice_row is not None:
            conn.execute(
                "UPDATE join_requests SET notified_at_ms = ? WHERE request_id = ?",
                (now, notice_row["request_id"]),
            )
            dorm_name = notice_row["joined_dorm_name"] or "该寝室"
            if notice_row["status"] == "REJECTED":
                notice_type = "JOIN_REJECTED"
                notice_msg = f"群主拒绝了你加入「{dorm_name}」的申请"
            else:
                notice_type = "JOIN_EXPIRED"
                notice_msg = f"你加入「{dorm_name}」的申请已过期"
            recent_notice = {
                "type": notice_type,
                "dormName": dorm_name,
                "message": notice_msg,
                "createdAtMs": int(notice_row["resolved_at_ms"] or notice_row["created_at_ms"]),
            }

        return self._empty_state_dict(now, status="NONE", recent_notice=recent_notice)

    # ====================== 公开业务接口 ======================

    def register_identity(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        *,
        display_name: Any,
        masked_phone: Any,
        on_new_registration: Callable[[], None] | None = None,
    ) -> dict[str, Any]:
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(
                conn,
                raw_member_id,
                raw_auth_secret,
                allow_register=True,
                display_name=display_name,
                masked_phone=masked_phone,
                on_new_registration=on_new_registration,
                now=now,
            )
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def get_my_state(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        *,
        if_epoch: int | None = None,
        if_dorm_id: str | None = None,
    ) -> tuple[int | None, dict[str, Any] | None, int]:
        now = now_ms()
        # 稳态 304 只读快速路径：不触发 BEGIN IMMEDIATE 写盘事务，仅在 epoch 一致且无待过期项时短路返回
        if if_epoch is not None and if_dorm_id:
            with self._lock:
                try:
                    member_id = clean_identifier(raw_member_id, "memberId")
                    auth_secret = clean_auth_secret(raw_auth_secret)
                except ApiError:
                    raise ApiError(401, "AUTH_FAILED", UNIFIED_AUTH_ERROR_MSG)
                ident = self._conn.execute(
                    "SELECT secret_hash, last_seen_at_ms FROM identities WHERE member_id = ?",
                    (member_id,),
                ).fetchone()
                if ident is None or not verify_auth_secret(ident["secret_hash"], auth_secret):
                    raise ApiError(401, "AUTH_FAILED", UNIFIED_AUTH_ERROR_MSG)
                if now - int(ident["last_seen_at_ms"]) < LAST_SEEN_UPDATE_INTERVAL_MS:
                    membership = self._conn.execute(
                        "SELECT dorm_id FROM dorm_members WHERE member_id = ?",
                        (member_id,),
                    ).fetchone()
                    if membership is not None and membership["dorm_id"] == if_dorm_id:
                        dorm = self._conn.execute(
                            "SELECT membership_epoch FROM dorms WHERE dorm_id = ?",
                            (if_dorm_id,),
                        ).fetchone()
                        if dorm is not None and int(dorm["membership_epoch"]) == if_epoch:
                            has_due_expiration = (
                                self._conn.execute(
                                    """
                                    SELECT 1 FROM join_requests
                                    WHERE dorm_id = ? AND status = 'PENDING' AND expires_at_ms <= ?
                                    LIMIT 1
                                    """,
                                    (if_dorm_id, now),
                                ).fetchone()
                                is not None
                                or self._conn.execute(
                                    """
                                    SELECT 1 FROM invites
                                    WHERE dorm_id = ? AND is_revoked = 0 AND expires_at_ms <= ?
                                    LIMIT 1
                                    """,
                                    (if_dorm_id, now),
                                ).fetchone()
                                is not None
                            )
                            if not has_due_expiration:
                                return if_epoch, None, now

        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            member_id = identity["member_id"]
            if if_epoch is not None and if_dorm_id:
                self._cleanup_global_if_needed_locked(conn, now)
                membership = conn.execute(
                    "SELECT dorm_id FROM dorm_members WHERE member_id = ?",
                    (member_id,),
                ).fetchone()
                if membership is not None and membership["dorm_id"] == if_dorm_id:
                    self._cleanup_dorm_expirations_locked(conn, if_dorm_id, now)
                    dorm = conn.execute(
                        "SELECT membership_epoch FROM dorms WHERE dorm_id = ?",
                        (if_dorm_id,),
                    ).fetchone()
                    if dorm is not None and int(dorm["membership_epoch"]) == if_epoch:
                        return if_epoch, None, now
            return None, self._build_state_dict_locked(conn, member_id, now), now

    def create_dorm(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        *,
        dorm_id_raw: Any,
        dorm_name_raw: Any,
        max_members_raw: Any = DEFAULT_MAX_MEMBERS,
        display_name_raw: Any = None,
        masked_phone_raw: Any = None,
        self_account_raw: Any,
        pre_import_accounts_raw: Any = None,
        on_new_registration: Callable[[], None] | None = None,
    ) -> dict[str, Any]:
        dorm_id = clean_identifier(dorm_id_raw, "dormId")
        if len(dorm_id) < 12:
            raise ApiError(400, "INVALID_PARAM", "dormId 长度至少为 12 位")
        dorm_name = clean_text(dorm_name_raw, "dormName", 32, required=True)
        max_members = clean_int(
            DEFAULT_MAX_MEMBERS if max_members_raw is None else max_members_raw,
            "maxMembers",
            MIN_MAX_MEMBERS,
            MAX_MAX_MEMBERS,
        )
        self_account = clean_encrypted_account_input(self_account_raw, "selfAccount")

        if pre_import_accounts_raw is None:
            pre_imports_list: list[dict[str, Any]] = []
        else:
            if not isinstance(pre_import_accounts_raw, list):
                raise ApiError(400, "INVALID_PARAM", "preImportAccounts 必须是数组")
            if len(pre_import_accounts_raw) > MAX_MAX_MEMBERS - 1:
                raise ApiError(400, "INVALID_PARAM", "首批预导入账号数量超限")
            pre_imports_list = [
                clean_encrypted_account_input(item, f"preImportAccounts[{idx}]")
                for idx, item in enumerate(pre_import_accounts_raw)
            ]

        if 1 + len(pre_imports_list) > max_members:
            raise ApiError(400, "DORM_FULL", f"群主与首批预导入账号总数超过人数上限（{max_members}）")

        seen_hashes = {self_account["phone_hash"]}
        for item in pre_imports_list:
            if item["phone_hash"] in seen_hashes:
                raise ApiError(400, "DUPLICATE_PHONE_HASH", "提交的账号列表中存在重复手机号哈希")
            seen_hashes.add(item["phone_hash"])

        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(
                conn,
                raw_member_id,
                raw_auth_secret,
                allow_register=True,
                display_name=self_account["display_name"] if display_name_raw is None else display_name_raw,
                masked_phone=self_account["masked_phone"] if masked_phone_raw is None else masked_phone_raw,
                on_new_registration=on_new_registration,
                now=now,
            )
            self._cleanup_global_if_needed_locked(conn, now)
            member_id = identity["member_id"]
            self._ensure_not_in_any_dorm_or_pending_locked(conn, member_id, now)
            self._clear_old_notices_for_member_locked(conn, member_id, now)

            total_dorms = int(conn.execute("SELECT COUNT(*) FROM dorms").fetchone()[0])
            if total_dorms >= self.max_total_dorms:
                raise ApiError(503, "DORM_QUOTA_EXCEEDED", "服务端寝室数量已达上限，请稍后再试")

            if conn.execute("SELECT 1 FROM dorms WHERE dorm_id = ?", (dorm_id,)).fetchone() is not None:
                raise ApiError(409, "DORM_ID_CONFLICT", "寝室标识已存在，请重试")

            conn.execute(
                """
                INSERT INTO dorms (dorm_id, dorm_name, owner_member_id, max_members, is_locked, membership_epoch, created_at_ms, updated_at_ms)
                VALUES (?, ?, ?, ?, 0, 1, ?, ?)
                """,
                (dorm_id, dorm_name, member_id, max_members, now, now),
            )
            conn.execute(
                """
                INSERT INTO dorm_members (dorm_id, member_id, role, display_name, masked_phone, joined_at_ms)
                VALUES (?, ?, 'OWNER', ?, ?, ?)
                """,
                (dorm_id, member_id, identity["display_name"], identity["masked_phone"], now),
            )

            self._insert_account_locked(
                conn,
                dorm_id=dorm_id,
                account_in=self_account,
                owner_member_id=member_id,
                source_type="SELF",
                uploaded_by_member_id=member_id,
                status="ACTIVE",
                now=now,
            )
            for pre_acc in pre_imports_list:
                self._insert_account_locked(
                    conn,
                    dorm_id=dorm_id,
                    account_in=pre_acc,
                    owner_member_id=None,
                    source_type="PREIMPORTED",
                    uploaded_by_member_id=member_id,
                    status="ACTIVE",
                    now=now,
                )

            extra_tip = f"并预导入了 {len(pre_imports_list)} 位室友" if pre_imports_list else ""
            self._add_event_locked(
                conn,
                dorm_id,
                "DORM_CREATED",
                identity["display_name"],
                f"{identity['display_name']} 创建了寝室「{dorm_name}」{extra_tip}",
                now,
            )
            state = self._build_state_dict_locked(conn, member_id, now)
            return state

    def update_settings(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        dorm_id: str,
        *,
        dorm_name_raw: Any = None,
        max_members_raw: Any = None,
        is_locked_raw: Any = None,
    ) -> dict[str, Any]:
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)

            new_name = (
                clean_text(dorm_name_raw, "dormName", 32, required=True)
                if dorm_name_raw is not None
                else dorm["dorm_name"]
            )
            new_max = (
                clean_int(max_members_raw, "maxMembers", MIN_MAX_MEMBERS, MAX_MAX_MEMBERS)
                if max_members_raw is not None
                else int(dorm["max_members"])
            )
            new_locked = (
                1 if clean_bool(is_locked_raw, "isLocked") else 0
                if is_locked_raw is not None
                else int(dorm["is_locked"])
            )

            member_count, active_acc_count = self._count_dorm_occupancy_locked(conn, dorm["dorm_id"])
            min_required = max(member_count, active_acc_count)
            if new_max < min_required:
                raise ApiError(
                    400,
                    "MAX_MEMBERS_TOO_LOW",
                    f"人数上限不能低于当前已占用名额（{min_required}）",
                )

            changes: list[str] = []
            if new_name != dorm["dorm_name"]:
                changes.append(f"寝室名改为「{new_name}」")
            if new_max != int(dorm["max_members"]):
                changes.append(f"人数上限调整为 {new_max} 人")
            if new_locked != int(dorm["is_locked"]):
                changes.append("已锁定入寝" if new_locked else "已解除入寝锁定")

            if changes:
                conn.execute(
                    """
                    UPDATE dorms
                    SET dorm_name = ?, max_members = ?, is_locked = ?,
                        membership_epoch = membership_epoch + 1, updated_at_ms = ?
                    WHERE dorm_id = ?
                    """,
                    (new_name, new_max, new_locked, now, dorm["dorm_id"]),
                )
                if new_locked:
                    conn.execute(
                        "UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0",
                        (dorm["dorm_id"],),
                    )
                self._add_event_locked(
                    conn,
                    dorm["dorm_id"],
                    "SETTINGS_UPDATED",
                    identity["display_name"],
                    f"{identity['display_name']} 更新设置：{'、'.join(changes)}",
                    now,
                )

            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def leave_dorm(self, raw_member_id: Any, raw_auth_secret: Any, dorm_id: str) -> dict[str, Any]:
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, member = self._require_member_locked(conn, dorm_id, identity["member_id"])
            cid = dorm["dorm_id"]
            member_id = identity["member_id"]

            self._remove_member_records_locked(conn, cid, member_id)

            next_owner = conn.execute(
                """
                SELECT * FROM dorm_members
                WHERE dorm_id = ?
                ORDER BY joined_at_ms ASC, member_id ASC
                LIMIT 1
                """,
                (cid,),
            ).fetchone()

            if next_owner is None:
                self._dissolve_dorm_locked(conn, cid)
            else:
                self._add_event_locked(
                    conn,
                    cid,
                    "MEMBER_LEFT",
                    identity["display_name"],
                    f"{identity['display_name']} 退出了寝室",
                    now,
                )
                if member["role"] == "OWNER":
                    conn.execute(
                        "UPDATE dorm_members SET role = 'OWNER' WHERE dorm_id = ? AND member_id = ?",
                        (cid, next_owner["member_id"]),
                    )
                    conn.execute(
                        "UPDATE dorms SET owner_member_id = ? WHERE dorm_id = ?",
                        (next_owner["member_id"], cid),
                    )
                    # 原群主退出时自动作废其创建的有效邀请码
                    conn.execute("UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0", (cid,))
                    self._add_event_locked(
                        conn,
                        cid,
                        "OWNER_TRANSFERRED",
                        identity["display_name"],
                        f"群主身份已自动顺延给 {next_owner['display_name']}",
                        now + 1,
                    )
                self._bump_epoch_locked(conn, cid, now)

            state = self._build_state_dict_locked(conn, member_id, now)
            return state

    def dissolve_dorm(self, raw_member_id: Any, raw_auth_secret: Any, dorm_id: str) -> dict[str, Any]:
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            self._dissolve_dorm_locked(conn, dorm["dorm_id"])
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def transfer_owner(
        self, raw_member_id: Any, raw_auth_secret: Any, dorm_id: str, target_member_id_raw: Any
    ) -> dict[str, Any]:
        target_id = clean_identifier(target_member_id_raw, "targetMemberId")
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            if target_id == identity["member_id"]:
                raise ApiError(400, "INVALID_TARGET", "不能将群主转让给自己")
            target = conn.execute(
                "SELECT * FROM dorm_members WHERE dorm_id = ? AND member_id = ?",
                (dorm["dorm_id"], target_id),
            ).fetchone()
            if target is None:
                raise ApiError(404, "MEMBER_NOT_FOUND", "目标成员不在本寝室中")

            conn.execute(
                "UPDATE dorm_members SET role = 'MEMBER' WHERE dorm_id = ? AND member_id = ?",
                (dorm["dorm_id"], identity["member_id"]),
            )
            conn.execute(
                "UPDATE dorm_members SET role = 'OWNER' WHERE dorm_id = ? AND member_id = ?",
                (dorm["dorm_id"], target_id),
            )
            conn.execute(
                "UPDATE dorms SET owner_member_id = ?, membership_epoch = membership_epoch + 1, updated_at_ms = ? WHERE dorm_id = ?",
                (target_id, now, dorm["dorm_id"]),
            )
            # 转让群主时自动作废原群主生成的有效邀请码
            conn.execute("UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0", (dorm["dorm_id"],))
            self._add_event_locked(
                conn,
                dorm["dorm_id"],
                "OWNER_TRANSFERRED",
                identity["display_name"],
                f"{identity['display_name']} 将群主转让给了 {target['display_name']}",
                now,
            )
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def kick_member(
        self, raw_member_id: Any, raw_auth_secret: Any, dorm_id: str, target_member_id_raw: Any
    ) -> dict[str, Any]:
        target_id = clean_identifier(target_member_id_raw, "targetMemberId")
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            if target_id == identity["member_id"]:
                raise ApiError(400, "INVALID_TARGET", "不能移出自己，请使用退出寝室功能")
            target = conn.execute(
                "SELECT * FROM dorm_members WHERE dorm_id = ? AND member_id = ?",
                (dorm["dorm_id"], target_id),
            ).fetchone()
            if target is None:
                raise ApiError(404, "MEMBER_NOT_FOUND", "目标成员不在本寝室中")

            cid = dorm["dorm_id"]
            self._remove_member_records_locked(conn, cid, target_id)
            # 移出成员时自动作废当前有效邀请码，防止被踢成员凭原链接直接重进
            conn.execute("UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0", (cid,))
            self._bump_epoch_locked(conn, cid, now)
            self._add_event_locked(
                conn,
                cid,
                "MEMBER_KICKED",
                identity["display_name"],
                f"群主 {identity['display_name']} 移出了成员 {target['display_name']}",
                now,
            )
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def upsert_self_account(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        dorm_id: str,
        account_raw: Any,
    ) -> dict[str, Any]:
        account_in = clean_encrypted_account_input(account_raw, "account")
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(
                conn,
                raw_member_id,
                raw_auth_secret,
                allow_register=False,
                display_name=account_in["display_name"],
                masked_phone=account_in["masked_phone"],
                now=now,
            )
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"])
            _, was_claimed = self._upsert_or_claim_self_account_locked(
                conn, dorm, identity["member_id"], account_in, now
            )
            self._bump_epoch_locked(conn, dorm["dorm_id"], now)
            if was_claimed:
                self._add_event_locked(
                    conn,
                    dorm["dorm_id"],
                    "ACCOUNT_CLAIMED",
                    identity["display_name"],
                    f"{identity['display_name']} 自动认领并接管了托管账号",
                    now,
                )
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def upsert_self_stats(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        dorm_id: str,
        stats_raw: Any,
    ) -> dict[str, Any]:
        stats_in = clean_sign_stats_input(stats_raw, "stats")
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"])
            cid = dorm["dorm_id"]
            member_id = identity["member_id"]
            existing = conn.execute(
                """
                SELECT other_user_sign, photo_sign, location_sign, qrcode_sign,
                       click_sign, gesture_sign, password_sign
                FROM dorm_member_stats
                WHERE dorm_id = ? AND member_id = ?
                """,
                (cid, member_id),
            ).fetchone()
            is_unchanged = existing is not None and (
                int(existing["other_user_sign"]) == stats_in["other_user_sign"]
                and int(existing["photo_sign"]) == stats_in["photo_sign"]
                and int(existing["location_sign"]) == stats_in["location_sign"]
                and int(existing["qrcode_sign"]) == stats_in["qrcode_sign"]
                and int(existing["click_sign"]) == stats_in["click_sign"]
                and int(existing["gesture_sign"]) == stats_in["gesture_sign"]
                and int(existing["password_sign"]) == stats_in["password_sign"]
            )
            if not is_unchanged:
                conn.execute(
                    """
                    INSERT INTO dorm_member_stats (
                        dorm_id, member_id, other_user_sign, photo_sign, location_sign,
                        qrcode_sign, click_sign, gesture_sign, password_sign, updated_at_ms
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(dorm_id, member_id) DO UPDATE SET
                        other_user_sign = excluded.other_user_sign,
                        photo_sign = excluded.photo_sign,
                        location_sign = excluded.location_sign,
                        qrcode_sign = excluded.qrcode_sign,
                        click_sign = excluded.click_sign,
                        gesture_sign = excluded.gesture_sign,
                        password_sign = excluded.password_sign,
                        updated_at_ms = excluded.updated_at_ms
                    """,
                    (
                        cid,
                        member_id,
                        stats_in["other_user_sign"],
                        stats_in["photo_sign"],
                        stats_in["location_sign"],
                        stats_in["qrcode_sign"],
                        stats_in["click_sign"],
                        stats_in["gesture_sign"],
                        stats_in["password_sign"],
                        now,
                    ),
                )
                self._bump_epoch_locked(conn, cid, now)
            return self._build_state_dict_locked(conn, member_id, now)

    def preimport_accounts(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        dorm_id: str,
        accounts_raw: Any,
    ) -> dict[str, Any]:
        if not isinstance(accounts_raw, list) or not accounts_raw:
            raise ApiError(400, "INVALID_PARAM", "accounts 必须为非空数组")
        if len(accounts_raw) > MAX_MAX_MEMBERS:
            raise ApiError(400, "INVALID_PARAM", f"单次最多预导入 {MAX_MAX_MEMBERS} 个账号")
        cleaned_list = [
            clean_encrypted_account_input(item, f"accounts[{idx}]")
            for idx, item in enumerate(accounts_raw)
        ]

        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            cid = dorm["dorm_id"]
            max_members = int(dorm["max_members"])

            imported_count = 0
            updated_count = 0
            skipped_count = 0
            seen_in_batch: set[str] = set()

            for item in cleaned_list:
                phone_hash = item["phone_hash"]
                if phone_hash in seen_in_batch:
                    skipped_count += 1
                    continue
                seen_in_batch.add(phone_hash)

                existing = conn.execute(
                    "SELECT * FROM dorm_accounts WHERE dorm_id = ? AND phone_hash = ?",
                    (cid, phone_hash),
                ).fetchone()
                if existing is not None:
                    if existing["owner_member_id"] is not None:
                        # 已由真实入群成员认领，不覆盖本人同步的凭证
                        skipped_count += 1
                        continue
                    was_pending = existing["status"] == "PENDING_NOMINATION"
                    if was_pending:
                        _, active_count = self._count_dorm_occupancy_locked(conn, cid)
                        if active_count + 1 > max_members:
                            raise ApiError(409, "DORM_FULL", f"寝室活跃账号名额已满（上限 {max_members}）")
                    conn.execute(
                        """
                        UPDATE dorm_accounts
                        SET source_type = 'PREIMPORTED',
                            uploaded_by_member_id = ?,
                            status = 'ACTIVE',
                            display_name = ?,
                            masked_phone = ?,
                            has_face_photos = ?,
                            iv_b64 = ?,
                            ciphertext_b64 = ?,
                            payload_version = payload_version + 1,
                            updated_at_ms = ?
                        WHERE account_id = ?
                        """,
                        (
                            identity["member_id"],
                            item["display_name"],
                            item["masked_phone"],
                            item["has_face_photos"],
                            item["iv_b64"],
                            item["ciphertext_b64"],
                            now,
                            existing["account_id"],
                        ),
                    )
                    if was_pending:
                        imported_count += 1
                    else:
                        updated_count += 1
                else:
                    _, active_count = self._count_dorm_occupancy_locked(conn, cid)
                    if active_count + 1 > max_members:
                        raise ApiError(409, "DORM_FULL", f"寝室活跃账号名额已满（上限 {max_members}）")
                    self._insert_account_locked(
                        conn,
                        dorm_id=cid,
                        account_in=item,
                        owner_member_id=None,
                        source_type="PREIMPORTED",
                        uploaded_by_member_id=identity["member_id"],
                        status="ACTIVE",
                        now=now,
                    )
                    imported_count += 1

            if imported_count > 0 or updated_count > 0:
                self._bump_epoch_locked(conn, cid, now)
                summary_parts = []
                if imported_count > 0:
                    summary_parts.append(f"预导入了 {imported_count} 位室友")
                if updated_count > 0:
                    summary_parts.append(f"刷新了 {updated_count} 个托管账号")
                self._add_event_locked(
                    conn,
                    cid,
                    "ACCOUNTS_PREIMPORTED",
                    identity["display_name"],
                    f"群主 {identity['display_name']} {'并'.join(summary_parts)}",
                    now,
                )

            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return {
                "importedCount": imported_count,
                "updatedCount": updated_count,
                "skippedCount": skipped_count,
                "state": state,
            }

    def delete_unclaimed_account(
        self, raw_member_id: Any, raw_auth_secret: Any, dorm_id: str, account_id_raw: Any
    ) -> dict[str, Any]:
        account_id = clean_identifier(account_id_raw, "accountId")
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            account = conn.execute(
                "SELECT * FROM dorm_accounts WHERE dorm_id = ? AND account_id = ?",
                (dorm["dorm_id"], account_id),
            ).fetchone()
            if account is None:
                raise ApiError(404, "ACCOUNT_NOT_FOUND", "托管账号不存在或已被移除")
            if account["owner_member_id"] is not None:
                raise ApiError(400, "CANNOT_DELETE_MEMBER_ACCOUNT", "该账号已由真实成员认领，请通过移出成员操作处理")
            if account["status"] != "ACTIVE":
                raise ApiError(400, "INVALID_PARAM", "待审批的推荐账号请通过推荐审批操作处理")

            conn.execute("DELETE FROM dorm_accounts WHERE account_id = ?", (account_id,))
            self._bump_epoch_locked(conn, dorm["dorm_id"], now)
            self._add_event_locked(
                conn,
                dorm["dorm_id"],
                "ACCOUNT_REMOVED",
                identity["display_name"],
                f"群主移除了未认领的托管账号 {account['display_name']}（{account['masked_phone']}）",
                now,
            )
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def create_nominations(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        dorm_id: str,
        body: dict[str, Any],
    ) -> dict[str, Any]:
        """普通成员推荐本地室友导入账号池（支持单条对象或 accounts 批量数组）。"""
        if "accounts" in body:
            raw_list = body.get("accounts")
            if not isinstance(raw_list, list) or not raw_list:
                raise ApiError(400, "INVALID_PARAM", "accounts 必须为非空数组")
            if len(raw_list) > MAX_MAX_MEMBERS:
                raise ApiError(400, "INVALID_PARAM", f"单次最多推荐 {MAX_MAX_MEMBERS} 个账号")
            items = [clean_encrypted_account_input(x, f"accounts[{i}]") for i, x in enumerate(raw_list)]
            is_batch = True
        else:
            items = [clean_encrypted_account_input(body, "nomination")]
            is_batch = False

        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, member = self._require_member_locked(conn, dorm_id, identity["member_id"])
            if member["role"] == "OWNER":
                raise ApiError(400, "OWNER_USE_PREIMPORT", "群主无需推荐审批，请直接使用预导入功能")

            cid = dorm["dorm_id"]
            _, active_count = self._count_dorm_occupancy_locked(conn, cid)
            if active_count >= int(dorm["max_members"]):
                raise ApiError(409, "DORM_FULL", "寝室账号名额已满，请联系群主调高人数上限")

            pending_nom_count = int(
                conn.execute(
                    "SELECT COUNT(*) FROM dorm_accounts WHERE dorm_id = ? AND status = 'PENDING_NOMINATION'",
                    (cid,),
                ).fetchone()[0]
            )

            submitted_count = 0
            skipped_count = 0
            seen_hashes: set[str] = set()

            for item in items:
                phone_hash = item["phone_hash"]
                if phone_hash in seen_hashes:
                    skipped_count += 1
                    continue
                seen_hashes.add(phone_hash)

                existing = conn.execute(
                    "SELECT status FROM dorm_accounts WHERE dorm_id = ? AND phone_hash = ?",
                    (cid, phone_hash),
                ).fetchone()
                if existing is not None:
                    if not is_batch:
                        if existing["status"] == "ACTIVE":
                            raise ApiError(409, "ACCOUNT_ALREADY_EXISTS", "该室友账号已在寝室账号池中")
                        raise ApiError(409, "NOMINATION_ALREADY_PENDING", "该室友账号已在等待群主审批")
                    skipped_count += 1
                    continue

                if pending_nom_count + submitted_count >= self.max_pending_per_dorm:
                    raise ApiError(409, "PENDING_LIMIT_REACHED", "待审批推荐导入数量已达上限，请等待群主处理")

                self._insert_account_locked(
                    conn,
                    dorm_id=cid,
                    account_in=item,
                    owner_member_id=None,
                    source_type="NOMINATED",
                    uploaded_by_member_id=identity["member_id"],
                    status="PENDING_NOMINATION",
                    now=now,
                )
                submitted_count += 1

            if submitted_count > 0:
                self._bump_epoch_locked(conn, cid, now)
                self._add_event_locked(
                    conn,
                    cid,
                    "NOMINATION_SUBMITTED",
                    identity["display_name"],
                    f"{identity['display_name']} 推荐了 {submitted_count} 位室友账号，等待群主审批",
                    now,
                )

            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return {
                "submittedCount": submitted_count,
                "skippedCount": skipped_count,
                "state": state,
            }

    def decide_nomination(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        dorm_id: str,
        account_id_raw: Any,
        decision_raw: Any,
    ) -> dict[str, Any]:
        account_id = clean_identifier(account_id_raw, "accountId")
        decision = clean_text(decision_raw, "decision", 16, required=True).upper()
        if decision not in {"APPROVE", "REJECT"}:
            raise ApiError(400, "INVALID_PARAM", "decision 必须为 APPROVE 或 REJECT")

        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            cid = dorm["dorm_id"]

            account = conn.execute(
                "SELECT * FROM dorm_accounts WHERE dorm_id = ? AND account_id = ? AND status = 'PENDING_NOMINATION'",
                (cid, account_id),
            ).fetchone()
            if account is None:
                raise ApiError(404, "NOMINATION_NOT_FOUND", "该推荐导入申请不存在或已被处理")

            if decision == "APPROVE":
                _, active_count = self._count_dorm_occupancy_locked(conn, cid)
                if active_count + 1 > int(dorm["max_members"]):
                    raise ApiError(409, "DORM_FULL", "寝室活跃账号名额已满，请先调高人数上限或移除未认领账号")
                conn.execute(
                    """
                    UPDATE dorm_accounts
                    SET status = 'ACTIVE', payload_version = payload_version + 1, updated_at_ms = ?
                    WHERE account_id = ?
                    """,
                    (now, account_id),
                )
                self._add_event_locked(
                    conn,
                    cid,
                    "NOMINATION_APPROVED",
                    identity["display_name"],
                    f"群主同意导入推荐账号 {account['display_name']}（{account['masked_phone']}）",
                    now,
                )
            else:
                conn.execute("DELETE FROM dorm_accounts WHERE account_id = ?", (account_id,))
                self._add_event_locked(
                    conn,
                    cid,
                    "NOMINATION_REJECTED",
                    identity["display_name"],
                    f"群主拒绝了推荐账号 {account['display_name']}（{account['masked_phone']}）",
                    now,
                )

            self._bump_epoch_locked(conn, cid, now)
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def create_invite(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        dorm_id: str,
        *,
        ttl_minutes_raw: Any = None,
        max_uses_raw: Any = None,
        requires_approval_raw: Any = False,
    ) -> dict[str, Any]:
        ttl_minutes = clean_int(
            DEFAULT_INVITE_TTL_MINUTES if ttl_minutes_raw is None else ttl_minutes_raw,
            "ttlMinutes",
            MIN_INVITE_TTL_MINUTES,
            MAX_INVITE_TTL_MINUTES,
        )
        requires_approval = clean_bool(requires_approval_raw, "requiresApproval", default=False)

        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            cid = dorm["dorm_id"]

            if int(dorm["is_locked"]) != 0:
                raise ApiError(409, "DORM_LOCKED", "寝室已锁定，请先解除锁定后再生成邀请链接")

            default_uses = int(dorm["max_members"])
            max_uses = clean_int(
                default_uses if max_uses_raw is None else max_uses_raw,
                "maxUses",
                MIN_INVITE_MAX_USES,
                MAX_INVITE_MAX_USES,
            )

            # 生成新邀请码时自动作废旧邀请码
            conn.execute("UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND is_revoked = 0", (cid,))

            invite_id = f"inv_{secrets.token_hex(10)}"
            invite_code = secrets.token_urlsafe(18)
            token_hash = sha256_hex(invite_code)
            expires_at_ms = now + ttl_minutes * 60 * 1000

            conn.execute(
                """
                INSERT INTO invites (
                    invite_id, dorm_id, token_hash, created_by_member_id,
                    requires_approval, max_uses, used_count, expires_at_ms, is_revoked, created_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, 0, ?, 0, ?)
                """,
                (
                    invite_id,
                    cid,
                    token_hash,
                    identity["member_id"],
                    1 if requires_approval else 0,
                    max_uses,
                    expires_at_ms,
                    now,
                ),
            )
            self._bump_epoch_locked(conn, cid, now)
            mode_label = "需群主审批" if requires_approval else "免审批直进"
            self._add_event_locked(
                conn,
                cid,
                "INVITE_CREATED",
                identity["display_name"],
                f"群主生成了新邀请链接（{mode_label}，限 {max_uses} 次）",
                now,
            )

            invite_row = conn.execute("SELECT * FROM invites WHERE invite_id = ?", (invite_id,)).fetchone()
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return {
                "inviteCode": invite_code,
                "invite": self._serialize_invite_locked(invite_row),
                "state": state,
            }

    def revoke_invite(
        self, raw_member_id: Any, raw_auth_secret: Any, dorm_id: str, invite_id_raw: Any
    ) -> dict[str, Any]:
        invite_id = clean_identifier(invite_id_raw, "inviteId")
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            cid = dorm["dorm_id"]

            updated = conn.execute(
                "UPDATE invites SET is_revoked = 1 WHERE dorm_id = ? AND invite_id = ? AND is_revoked = 0",
                (cid, invite_id),
            ).rowcount
            if updated > 0:
                self._bump_epoch_locked(conn, cid, now)
                self._add_event_locked(
                    conn,
                    cid,
                    "INVITE_REVOKED",
                    identity["display_name"],
                    "群主作废了当前邀请链接",
                    now,
                )
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state

    def preview_invite(self, dorm_id_raw: Any, invite_code_raw: Any) -> dict[str, Any]:
        now = now_ms()
        with self._tx() as conn:
            dorm, invite = self._load_valid_invite_locked(conn, dorm_id_raw, invite_code_raw, now)
            member_count, active_account_count = self._count_dorm_occupancy_locked(conn, dorm["dorm_id"])
            owner_row = conn.execute(
                "SELECT display_name FROM dorm_members WHERE dorm_id = ? AND member_id = ?",
                (dorm["dorm_id"], dorm["owner_member_id"]),
            ).fetchone()
            max_members = int(dorm["max_members"])
            return {
                "dormId": dorm["dorm_id"],
                "dormName": dorm["dorm_name"],
                "ownerName": owner_row["display_name"] if owner_row is not None else "寝室群主",
                "memberCount": member_count,
                "activeAccountCount": active_account_count,
                "maxMembers": max_members,
                "isLocked": bool(dorm["is_locked"]),
                "isFull": member_count >= max_members,
                "canClaimOnly": member_count < max_members and active_account_count >= max_members,
                "requiresApproval": bool(invite["requires_approval"]),
                "expiresAtMs": int(invite["expires_at_ms"]),
                "remainingUses": max(0, int(invite["max_uses"]) - int(invite["used_count"])),
            }

    def join_by_invite(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        *,
        dorm_id_raw: Any,
        invite_code_raw: Any,
        display_name_raw: Any = None,
        masked_phone_raw: Any = None,
        account_raw: Any,
        on_new_registration: Callable[[], None] | None = None,
    ) -> dict[str, Any]:
        account_in = clean_encrypted_account_input(account_raw, "account")
        now = now_ms()
        with self._tx() as conn:
            dorm, invite = self._load_valid_invite_locked(conn, dorm_id_raw, invite_code_raw, now)
            cid = dorm["dorm_id"]
            if int(dorm["is_locked"]) != 0:
                raise ApiError(409, "DORM_LOCKED", "该寝室已锁定，暂不接受新成员加入")

            identity = self._auth_locked(
                conn,
                raw_member_id,
                raw_auth_secret,
                allow_register=True,
                display_name=account_in["display_name"] if display_name_raw is None else display_name_raw,
                masked_phone=account_in["masked_phone"] if masked_phone_raw is None else masked_phone_raw,
                on_new_registration=on_new_registration,
                now=now,
            )
            member_id = identity["member_id"]
            self._ensure_not_in_any_dorm_or_pending_locked(conn, member_id, now)
            self._clear_old_notices_for_member_locked(conn, member_id, now)

            self._ensure_dorm_join_slot_locked(conn, dorm, account_in["phone_hash"])

            if int(invite["requires_approval"]) == 0:
                # 免审批一步直进：单事务完成成员入寝 + 自动认领/写入加密账号
                conn.execute(
                    "UPDATE invites SET used_count = used_count + 1 WHERE invite_id = ?",
                    (invite["invite_id"],),
                )
                conn.execute(
                    """
                    INSERT INTO dorm_members (dorm_id, member_id, role, display_name, masked_phone, joined_at_ms)
                    VALUES (?, ?, 'MEMBER', ?, ?, ?)
                    """,
                    (cid, member_id, identity["display_name"], identity["masked_phone"], now),
                )
                _, was_claimed = self._upsert_or_claim_self_account_locked(conn, dorm, member_id, account_in, now)
                self._bump_epoch_locked(conn, cid, now)
                event_summary = (
                    f"{identity['display_name']} 加入寝室并自动认领了托管账号"
                    if was_claimed
                    else f"{identity['display_name']} 加入了寝室"
                )
                self._add_event_locked(
                    conn,
                    cid,
                    "MEMBER_JOINED_AND_CLAIMED" if was_claimed else "MEMBER_JOINED",
                    identity["display_name"],
                    event_summary,
                    now,
                )
            else:
                # 需群主审批：加密载荷随申请一并暂存，待群主批准后自动激活
                recent_attempts = int(
                    conn.execute(
                        """
                        SELECT COUNT(*) FROM join_requests
                        WHERE dorm_id = ? AND applicant_member_id = ? AND created_at_ms >= ?
                        """,
                        (cid, member_id, now - JOIN_REQUEST_RETRY_WINDOW_MS),
                    ).fetchone()[0]
                )
                if recent_attempts >= JOIN_REQUEST_MAX_PER_WINDOW:
                    raise ApiError(429, "REQUEST_RATE_LIMITED", "提交入群申请过于频繁，请稍后再试")

                pending_count = int(
                    conn.execute(
                        "SELECT COUNT(*) FROM join_requests WHERE dorm_id = ? AND status = 'PENDING'",
                        (cid,),
                    ).fetchone()[0]
                )
                if pending_count >= self.max_pending_per_dorm:
                    raise ApiError(409, "PENDING_LIMIT_REACHED", "该寝室待审批人数已达上限，请稍后再试")

                request_id = f"req_{secrets.token_hex(10)}"
                conn.execute(
                    """
                    INSERT INTO join_requests (
                        request_id, dorm_id, invite_id, applicant_member_id,
                        display_name, masked_phone, phone_hash, has_face_photos,
                        iv_b64, ciphertext_b64, status, expires_at_ms, notified_at_ms,
                        created_at_ms, resolved_at_ms
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, NULL, ?, NULL)
                    """,
                    (
                        request_id,
                        cid,
                        invite["invite_id"],
                        member_id,
                        identity["display_name"],
                        identity["masked_phone"],
                        account_in["phone_hash"],
                        account_in["has_face_photos"],
                        account_in["iv_b64"],
                        account_in["ciphertext_b64"],
                        now + REQUEST_TTL_MS,
                        now,
                    ),
                )
                self._bump_epoch_locked(conn, cid, now)
                self._add_event_locked(
                    conn,
                    cid,
                    "JOIN_REQUESTED",
                    identity["display_name"],
                    f"{identity['display_name']}（{identity['masked_phone']}）申请加入寝室，等待群主审批",
                    now,
                )

            state = self._build_state_dict_locked(conn, member_id, now)
            return state

    def decide_join_request(
        self,
        raw_member_id: Any,
        raw_auth_secret: Any,
        dorm_id: str,
        request_id_raw: Any,
        decision_raw: Any,
    ) -> dict[str, Any]:
        request_id = clean_identifier(request_id_raw, "requestId")
        decision = clean_text(decision_raw, "decision", 16, required=True).upper()
        if decision not in {"APPROVE", "REJECT"}:
            raise ApiError(400, "INVALID_PARAM", "decision 必须为 APPROVE 或 REJECT")

        applicant_already_in_dorm = False
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            dorm, _ = self._require_member_locked(conn, dorm_id, identity["member_id"], require_owner=True)
            cid = dorm["dorm_id"]
            self._cleanup_dorm_expirations_locked(conn, cid, now)

            req = conn.execute(
                "SELECT * FROM join_requests WHERE dorm_id = ? AND request_id = ? AND status = 'PENDING'",
                (cid, request_id),
            ).fetchone()
            if req is None:
                raise ApiError(404, "REQUEST_NOT_FOUND", "入群申请不存在、已过期或已被处理")

            if decision == "REJECT":
                conn.execute(
                    """
                    UPDATE join_requests
                    SET status = 'REJECTED', iv_b64 = '', ciphertext_b64 = '', resolved_at_ms = ?
                    WHERE request_id = ?
                    """,
                    (now, request_id),
                )
                self._bump_epoch_locked(conn, cid, now)
                self._add_event_locked(
                    conn,
                    cid,
                    "JOIN_REJECTED",
                    identity["display_name"],
                    f"群主拒绝了 {req['display_name']}（{req['masked_phone']}）的入群申请",
                    now,
                )
            else:
                applicant_id = req["applicant_member_id"]
                if (
                    conn.execute("SELECT 1 FROM dorm_members WHERE member_id = ?", (applicant_id,)).fetchone()
                    is not None
                ):
                    conn.execute(
                        """
                        UPDATE join_requests
                        SET status = 'CANCELLED', iv_b64 = '', ciphertext_b64 = '',
                            resolved_at_ms = ?, notified_at_ms = ?
                        WHERE request_id = ?
                        """,
                        (now, now, request_id),
                    )
                    self._bump_epoch_locked(conn, cid, now)
                    applicant_already_in_dorm = True
                else:
                    if int(dorm["is_locked"]) != 0:
                        raise ApiError(409, "DORM_LOCKED", "寝室已锁定，请先解除锁定后再批准入群申请")

                    invite_row = conn.execute(
                        "SELECT used_count, max_uses FROM invites WHERE invite_id = ?",
                        (req["invite_id"],),
                    ).fetchone()
                    if invite_row is not None and int(invite_row["used_count"]) >= int(invite_row["max_uses"]):
                        raise ApiError(409, "INVITE_EXHAUSTED", "该邀请链接使用次数已达上限，请重新生成邀请或拒绝申请")

                    self._ensure_dorm_join_slot_locked(conn, dorm, req["phone_hash"])

                    # 单事务内激活成员并写入/认领申请人提交的加密账号，同时清空请求表密文
                    conn.execute(
                        """
                        INSERT INTO dorm_members (dorm_id, member_id, role, display_name, masked_phone, joined_at_ms)
                        VALUES (?, ?, 'MEMBER', ?, ?, ?)
                        """,
                        (cid, applicant_id, req["display_name"], req["masked_phone"], now),
                    )
                    _, was_claimed = self._upsert_or_claim_self_account_locked(
                        conn,
                        dorm,
                        applicant_id,
                        {
                            "phone_hash": req["phone_hash"],
                            "display_name": req["display_name"],
                            "masked_phone": req["masked_phone"],
                            "has_face_photos": int(req["has_face_photos"]),
                            "iv_b64": req["iv_b64"],
                            "ciphertext_b64": req["ciphertext_b64"],
                        },
                        now,
                    )
                    conn.execute(
                        """
                        UPDATE join_requests
                        SET status = 'APPROVED', iv_b64 = '', ciphertext_b64 = '',
                            resolved_at_ms = ?, notified_at_ms = ?
                        WHERE request_id = ?
                        """,
                        (now, now, request_id),
                    )
                    conn.execute(
                        "UPDATE invites SET used_count = used_count + 1 WHERE invite_id = ?",
                        (req["invite_id"],),
                    )
                    self._bump_epoch_locked(conn, cid, now)
                    summary = (
                        f"群主同意 {req['display_name']} 入寝并自动认领了托管账号"
                        if was_claimed
                        else f"群主同意 {req['display_name']} 加入寝室"
                    )
                    self._add_event_locked(conn, cid, "JOIN_APPROVED", identity["display_name"], summary, now)

            if not applicant_already_in_dorm:
                state = self._build_state_dict_locked(conn, identity["member_id"], now)
                return state

        raise ApiError(409, "APPLICANT_ALREADY_IN_DORM", "申请人已加入其他寝室，已自动清理该申请")

    def cancel_join_request(
        self, raw_member_id: Any, raw_auth_secret: Any, request_id_raw: Any
    ) -> dict[str, Any]:
        request_id = clean_identifier(request_id_raw, "requestId")
        now = now_ms()
        with self._tx() as conn:
            identity = self._auth_locked(conn, raw_member_id, raw_auth_secret, allow_register=False, now=now)
            self._expire_member_pending_requests_locked(conn, identity["member_id"], now)
            req = conn.execute(
                """
                SELECT * FROM join_requests
                WHERE request_id = ? AND applicant_member_id = ? AND status = 'PENDING'
                """,
                (request_id, identity["member_id"]),
            ).fetchone()
            if req is None:
                raise ApiError(404, "REQUEST_NOT_FOUND", "待审批申请不存在或已处理")

            conn.execute(
                """
                UPDATE join_requests
                SET status = 'CANCELLED', iv_b64 = '', ciphertext_b64 = '',
                    resolved_at_ms = ?, notified_at_ms = ?
                WHERE request_id = ?
                """,
                (now, now, request_id),
            )
            self._bump_epoch_locked(conn, req["dorm_id"], now)
            self._add_event_locked(
                conn,
                req["dorm_id"],
                "JOIN_CANCELLED",
                identity["display_name"],
                f"{identity['display_name']} 取消了入群申请",
                now,
            )
            state = self._build_state_dict_locked(conn, identity["member_id"], now)
            return state
