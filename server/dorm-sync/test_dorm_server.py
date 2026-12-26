#!/usr/bin/env python3
"""StarSign 寝室同步服务端单元、安全与全路由 HTTP 集成测试。"""

from __future__ import annotations

import base64
import hashlib
import json
import socket
import sqlite3
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

import dorm_server

_P256_P = dorm_server.P256_P
_P256_GX = 0x6B17D1F2E12C4247F8BCE6E563A440F277037D812DEB33A0F4A13945D898C296
_P256_GY = 0x4FE342E2FE1A7F9B8EE7EB4A7C0F9E162BCE33576B315ECECBB6406837BF51F5


def _p256_add(
    p1: tuple[int, int] | None,
    p2: tuple[int, int] | None,
) -> tuple[int, int] | None:
    if p1 is None:
        return p2
    if p2 is None:
        return p1
    x1, y1 = p1
    x2, y2 = p2
    if x1 == x2:
        if (y1 + y2) % _P256_P == 0:
            return None
        lam = (3 * x1 * x1 - 3) * pow((2 * y1) % _P256_P, -1, _P256_P) % _P256_P
    else:
        lam = (y2 - y1) * pow((x2 - x1) % _P256_P, -1, _P256_P) % _P256_P
    x3 = (lam * lam - x1 - x2) % _P256_P
    y3 = (lam * (x1 - x3) - y1) % _P256_P
    return (x3, y3)


def make_p256_public_key_b64(seed: int) -> str:
    """用纯标准库椭圆曲线标量乘 k*G 生成合法的 91 字节 P-256 SPKI 公钥。"""
    k = max(1, seed)
    acc: tuple[int, int] | None = None
    addend: tuple[int, int] | None = (_P256_GX, _P256_GY)
    while k > 0:
        if k & 1:
            acc = _p256_add(acc, addend)
        addend = _p256_add(addend, addend)
        k >>= 1
    assert acc is not None
    x, y = acc
    der = dorm_server.P256_SPKI_PREFIX + x.to_bytes(32, "big") + y.to_bytes(32, "big")
    return base64.b64encode(der).decode("ascii")


def _tag_bytes(tag: str, length: int) -> bytes:
    out = bytearray()
    counter = 0
    while len(out) < length:
        out.extend(hashlib.sha256(f"{tag}:{counter}".encode("utf-8")).digest())
        counter += 1
    return bytes(out[:length])


def dummy_envelope(tag: str) -> dict[str, str]:
    seed = int.from_bytes(hashlib.sha256(tag.encode("utf-8")).digest()[:4], "big") % 100_000 + 1
    return {
        "ephemeralPublicKeyB64": make_p256_public_key_b64(seed),
        "ivB64": base64.b64encode(_tag_bytes(f"iv_{tag}", 12)).decode("ascii"),
        "ciphertextB64": base64.b64encode(_tag_bytes(f"wrapped_{tag}", 48)).decode("ascii"),
    }


def dummy_payload(tag: str, has_face: bool = True) -> dict[str, object]:
    return {
        "ivB64": base64.b64encode(_tag_bytes(f"piv_{tag}", 12)).decode("ascii"),
        "ciphertextB64": base64.b64encode(_tag_bytes(f"enc_account_{tag}", 64)).decode("ascii"),
        "hasFacePhotos": has_face,
    }


class DormStoreTests(unittest.TestCase):
    def setUp(self) -> None:
        self._tmpdir = tempfile.TemporaryDirectory()
        self.db_path = Path(self._tmpdir.name) / "dorm.sqlite3"
        self.store = dorm_server.DormStore(self.db_path)

    def tearDown(self) -> None:
        self.store.close()
        self._tmpdir.cleanup()

    def _register(self, idx: int) -> sqlite3.Row:
        return self.store.authenticate(
            f"mem_{idx}",
            f"secret_token_{idx:08d}",
            allow_register=True,
            public_key_b64=make_p256_public_key_b64(idx + 10),
            display_name=f"室友{idx}",
            masked_phone=f"138****{idx:04d}",
        )

    def _create_sealed_dorm(self, users: list[sqlite3.Row], *, name: str = "测试寝室", max_members: int = 12) -> str:
        lobby = self.store.create_lobby(users[0], name, max_members=max_members, ttl_minutes=5)
        dorm_id = lobby["dorm"]["dormId"]
        code = lobby["dorm"]["lobbyCode"]
        for u in users[1:]:
            self.store.join_lobby(u, code)
        self.store.seal_lobby(
            users[0],
            dorm_id,
            expected_member_ids=[u["member_id"] for u in users],
            expected_member_public_keys={u["member_id"]: u["public_key_b64"] for u in users},
            key_envelopes={u["member_id"]: dummy_envelope(u["member_id"]) for u in users},
            creator_payload=dummy_payload(users[0]["member_id"]),
        )
        return dorm_id

    def test_approval_threshold_rules(self) -> None:
        expected = {
            1: 1,
            2: 2,
            3: 2,
            4: 3,
            5: 3,
            6: 4,
            8: 5,
            10: 6,
            11: 6,
            12: 7,
        }
        for count, want in expected.items():
            self.assertEqual(dorm_server.approval_threshold(count), want, f"count={count}")

    def test_face_to_face_lobby_kick_toctou_and_seal(self) -> None:
        u1 = self._register(1)
        u2 = self._register(2)
        u3 = self._register(3)
        stranger = self._register(99)

        lobby_state = self.store.create_lobby(u1, "5栋302", max_members=12, ttl_minutes=3)
        self.assertEqual(lobby_state["status"], "LOBBY")
        dorm_id = lobby_state["dorm"]["dormId"]
        code = lobby_state["dorm"]["lobbyCode"]
        self.assertEqual(len(code), 6)
        self.assertTrue(code.isdigit())

        self.store.join_lobby(u2, code)
        self.store.join_lobby(stranger, code)
        after_kick = self.store.lobby_kick(u1, dorm_id, "mem_99")
        self.assertEqual([m["memberId"] for m in after_kick["dorm"]["members"]], ["mem_1", "mem_2"])

        # 防 TOCTOU：封口瞬间 u3 加入，使用旧名单 [mem_1, mem_2] 应被 409 拒绝
        self.store.join_lobby(u3, code)
        with self.assertRaises(dorm_server.ApiError) as ctx:
            self.store.seal_lobby(
                u1,
                dorm_id,
                expected_member_ids=["mem_1", "mem_2"],
                key_envelopes={"mem_1": dummy_envelope("1"), "mem_2": dummy_envelope("2")},
                creator_payload=dummy_payload("1"),
            )
        self.assertEqual(ctx.exception.status, 409)
        self.assertEqual(ctx.exception.code, "LOBBY_MEMBERS_CHANGED")

        # 防公钥替换 TOCTOU：expectedMemberPublicKeys 与大厅成员公钥不一致时被 409 拒绝
        with self.assertRaises(dorm_server.ApiError) as pk_ctx:
            self.store.seal_lobby(
                u1,
                dorm_id,
                expected_member_ids=["mem_1", "mem_2", "mem_3"],
                expected_member_public_keys={
                    "mem_1": u1["public_key_b64"],
                    "mem_2": make_p256_public_key_b64(9999),
                    "mem_3": u3["public_key_b64"],
                },
                key_envelopes={
                    "mem_1": dummy_envelope("1"),
                    "mem_2": dummy_envelope("2"),
                    "mem_3": dummy_envelope("3"),
                },
                creator_payload=dummy_payload("1"),
            )
        self.assertEqual(pk_ctx.exception.status, 409)
        self.assertEqual(pk_ctx.exception.code, "LOBBY_MEMBERS_CHANGED")

        # 核对最新名单及公钥后封口成功
        sealed = self.store.seal_lobby(
            u1,
            dorm_id,
            expected_member_ids=["mem_1", "mem_2", "mem_3"],
            expected_member_public_keys={
                "mem_1": u1["public_key_b64"],
                "mem_2": u2["public_key_b64"],
                "mem_3": u3["public_key_b64"],
            },
            key_envelopes={
                "mem_1": dummy_envelope("1"),
                "mem_2": dummy_envelope("2"),
                "mem_3": dummy_envelope("3"),
            },
            creator_payload=dummy_payload("1"),
        )
        self.assertEqual(sealed["status"], "ACTIVE")
        self.assertEqual(sealed["dorm"]["keyVersion"], 1)
        self.assertFalse(sealed["dorm"]["isLocked"])

        # 并发场景：大厅已封口为 ACTIVE 后成员误点退大厅，返回真实 ACTIVE 状态而非裸 NONE
        concurrent_leave = self.store.leave_or_cancel_lobby(u2, dorm_id)
        self.assertEqual(concurrent_leave["status"], "ACTIVE")
        self.assertEqual(concurrent_leave["dorm"]["dormId"], dorm_id)

        # 室友 u2 拉取状态能拿到自己的信封并上传加密账号
        u2_state = self.store.get_my_state(u2)
        self.assertEqual(u2_state["status"], "ACTIVE")
        self.assertEqual(u2_state["dorm"]["myKeyEnvelope"]["ciphertextB64"], dummy_envelope("2")["ciphertextB64"])
        self.store.upsert_payload(u2, dorm_id, 1, dummy_payload("2"), is_manual_update=False)

        # 确认旧建寝码立即失效
        u4 = self._register(4)
        with self.assertRaises(dorm_server.ApiError) as ctx2:
            self.store.join_lobby(u4, code)
        self.assertEqual(ctx2.exception.code, "LOBBY_NOT_FOUND")

    def test_invite_majority_approval_auto_lock_veto_and_single_shot_reject(self) -> None:
        users = [self._register(i) for i in range(1, 7)]
        dorm_id = self._create_sealed_dorm(users[:4], name="大寝室", max_members=5)

        invite = self.store.create_invite(users[0], dorm_id, ttl_minutes=15)
        token = invite["inviteToken"]

        preview = self.store.preview_invite(dorm_id, token)
        self.assertEqual(preview["memberCount"], 4)
        self.assertEqual(preview["requiredApprovals"], 3)
        self.store.apply_invite(users[5], dorm_id, token)

        # 待审批期间公钥锁定，禁止换公钥
        with self.assertRaises(dorm_server.ApiError) as lock_ctx:
            self.store.authenticate(
                "mem_6",
                "secret_token_00000006",
                public_key_b64=make_p256_public_key_b64(777),
            )
        self.assertEqual(lock_ctx.exception.code, "PUBLIC_KEY_LOCKED")

        u1_view = self.store.get_my_state(users[0])
        req_stranger = u1_view["dorm"]["pendingJoinRequests"][0]["requestId"]

        # 1 人同意后，另 1 人点“不认识”一票否决
        self.store.vote_join_request(users[0], dorm_id, req_stranger, "APPROVE", 1, dummy_envelope("6_from_1"))
        self.store.vote_join_request(users[1], dorm_id, req_stranger, "REJECT", None, None)

        # recentRejected 仅提示一次，二次拉取不再重复弹窗
        u6_first = self.store.get_my_state(users[5])
        self.assertEqual(u6_first["status"], "NONE")
        self.assertIsNotNone(u6_first["recentRejected"])
        u6_second = self.store.get_my_state(users[5])
        self.assertEqual(u6_second["status"], "NONE")
        self.assertIsNone(u6_second["recentRejected"])

        # 被拒绝的陌生人不能拿同一个邀请码反复刷申请
        with self.assertRaises(dorm_server.ApiError) as reject_retry:
            self.store.apply_invite(users[5], dorm_id, token)
        self.assertEqual(reject_retry.exception.code, "REQUEST_REJECTED")

        # 真室友 5 申请：前 2 票仍处于待审批，第 3 票通过并自动锁门（满 5 人）
        self.store.apply_invite(users[4], dorm_id, token)
        req_real = self.store.get_my_state(users[0])["dorm"]["pendingJoinRequests"][0]["requestId"]

        self.store.vote_join_request(users[0], dorm_id, req_real, "APPROVE", 1, dummy_envelope("5_from_1"))
        self.store.vote_join_request(users[1], dorm_id, req_real, "APPROVE", 1, dummy_envelope("5_from_2"))
        u5_mid = self.store.get_my_state(users[4])
        self.assertEqual(u5_mid["status"], "PENDING")
        self.assertEqual(u5_mid["pendingRequest"]["approveCount"], 2)
        self.assertEqual(u5_mid["pendingRequest"]["requiredApprovals"], 3)

        after_pass = self.store.vote_join_request(users[2], dorm_id, req_real, "APPROVE", 1, dummy_envelope("5_from_3"))
        self.assertTrue(after_pass["dorm"]["isLocked"])
        self.assertEqual(len(after_pass["dorm"]["members"]), 5)

        # APPROVED 后 join_votes 中的冗余密钥信封密文应已清空
        leftover_envs = self.store._conn.execute(
            "SELECT ciphertext_b64 FROM join_votes WHERE request_id = ? AND ciphertext_b64 IS NOT NULL",
            (req_real,),
        ).fetchall()
        self.assertEqual(leftover_envs, [])

        u5_active = self.store.get_my_state(users[4])
        self.assertEqual(u5_active["status"], "ACTIVE")
        self.assertEqual(
            u5_active["dorm"]["myKeyEnvelope"]["ciphertextB64"],
            dummy_envelope("5_from_3")["ciphertextB64"],
        )

        # 满员锁定后旧邀请码失效
        with self.assertRaises(dorm_server.ApiError) as ctx:
            self.store.preview_invite(dorm_id, token)
        self.assertEqual(ctx.exception.code, "INVITE_INVALID")

    def test_locked_dorm_blocks_approve_and_applicant_already_in_dorm_persists_cancel(self) -> None:
        users = [self._register(i) for i in range(1, 6)]
        dorm_id = self._create_sealed_dorm(users[:3], name="寝室A", max_members=6)
        invite = self.store.create_invite(users[0], dorm_id, ttl_minutes=15)

        # u4 申请加入寝室 A
        self.store.apply_invite(users[3], dorm_id, invite["inviteToken"])
        req_id = self.store.get_my_state(users[0])["dorm"]["pendingJoinRequests"][0]["requestId"]

        # 室长锁定寝室后，审批 APPROVE 必须被 409 DORM_LOCKED 拒绝
        self.store.update_settings(users[0], dorm_id, is_locked=True)
        with self.assertRaises(dorm_server.ApiError) as lock_err:
            self.store.vote_join_request(users[0], dorm_id, req_id, "APPROVE", 1, dummy_envelope("locked"))
        self.assertEqual(lock_err.exception.status, 409)
        self.assertEqual(lock_err.exception.code, "DORM_LOCKED")

        # 解锁后 1 人先同意，同时模拟申请人已进入另一寝室（直接插入 dorm_members），第 2 票触发 APPLICANT_ALREADY_IN_DORM
        self.store.update_settings(users[0], dorm_id, is_locked=False)
        self.store.vote_join_request(users[0], dorm_id, req_id, "APPROVE", 1, dummy_envelope("a1"))
        dorm_b = self._create_sealed_dorm([users[4]], name="寝室B", max_members=4)
        with self.store._conn:
            self.store._conn.execute(
                """
                INSERT INTO dorm_members (
                    dorm_id, member_id, role, status, display_name, masked_phone, public_key_b64, joined_at_ms
                ) VALUES (?, ?, 'MEMBER', 'ACTIVE', ?, ?, ?, ?)
                """,
                (dorm_b, users[3]["member_id"], users[3]["display_name"], users[3]["masked_phone"], users[3]["public_key_b64"], dorm_server.now_ms()),
            )

        with self.assertRaises(dorm_server.ApiError) as already_err:
            self.store.vote_join_request(users[1], dorm_id, req_id, "APPROVE", 1, dummy_envelope("a2"))
        self.assertEqual(already_err.exception.status, 409)
        self.assertEqual(already_err.exception.code, "APPLICANT_ALREADY_IN_DORM")

        # 关键回归：CANCELLED 状态与 join_votes 清理已真实持久化，不能被异常回滚成僵尸 PENDING
        req_row = self.store._conn.execute("SELECT status FROM join_requests WHERE request_id = ?", (req_id,)).fetchone()
        self.assertEqual(req_row["status"], "CANCELLED")
        votes_left = self.store._conn.execute("SELECT COUNT(*) AS c FROM join_votes WHERE request_id = ?", (req_id,)).fetchone()["c"]
        self.assertEqual(votes_left, 0)

    def test_leave_owner_transfer_kick_rotation_rules_and_two_member_guard(self) -> None:
        users = [self._register(i) for i in range(1, 5)]
        dorm_id = self._create_sealed_dorm(users, name="测试寝室", max_members=12)
        for i in range(2, 5):
            self.store.upsert_payload(users[i - 1], dorm_id, 1, dummy_payload(str(i)), is_manual_update=False)

        # 未触发轮换标记时禁止任意轮换密钥
        with self.assertRaises(dorm_server.ApiError) as no_rot:
            self.store.rotate_room_key(
                users[0],
                dorm_id,
                expected_key_version=1,
                expected_member_ids=["mem_1", "mem_2", "mem_3", "mem_4"],
                key_envelopes={f"mem_{i}": dummy_envelope(f"x{i}") for i in range(1, 5)},
                reencrypted_payloads={"mem_1": dummy_payload("x1")},
            )
        self.assertEqual(no_rot.exception.code, "KEY_ROTATION_NOT_NEEDED")

        # 室长 u1 主动退出 -> 权限移交给 u2，标记需要密钥轮换，清除 u1 密文
        left_state = self.store.leave_dorm(users[0], dorm_id)
        self.assertEqual(left_state["status"], "NONE")
        u2_state = self.store.get_my_state(users[1])
        self.assertEqual(u2_state["dorm"]["ownerMemberId"], "mem_2")
        self.assertTrue(u2_state["dorm"]["needsKeyRotation"])
        self.assertEqual([m["memberId"] for m in u2_state["dorm"]["members"]], ["mem_2", "mem_3", "mem_4"])

        # 轮换时严禁代写他人密文
        with self.assertRaises(dorm_server.ApiError) as overwrite_err:
            self.store.rotate_room_key(
                users[1],
                dorm_id,
                expected_key_version=1,
                expected_member_ids=["mem_2", "mem_3", "mem_4"],
                key_envelopes={f"mem_{i}": dummy_envelope(f"{i}_v2") for i in range(2, 5)},
                reencrypted_payloads={
                    "mem_2": dummy_payload("2_v2"),
                    "mem_3": dummy_payload("tampered_3"),
                },
            )
        self.assertEqual(overwrite_err.exception.status, 403)
        self.assertEqual(overwrite_err.exception.code, "FORBIDDEN_PAYLOAD_OVERWRITE")

        # u2 仅重传本人密文完成轮换，u3/u4 既有密文保持原样不受篡改
        rotated = self.store.rotate_room_key(
            users[1],
            dorm_id,
            expected_key_version=1,
            expected_member_ids=["mem_2", "mem_3", "mem_4"],
            key_envelopes={f"mem_{i}": dummy_envelope(f"{i}_v2") for i in range(2, 5)},
            reencrypted_payloads={"mem_2": dummy_payload("2_v2")},
        )
        self.assertEqual(rotated["dorm"]["keyVersion"], 2)
        self.assertFalse(rotated["dorm"]["needsKeyRotation"])
        members_by_id = {m["memberId"]: m for m in rotated["dorm"]["members"]}
        self.assertEqual(members_by_id["mem_2"]["payload"]["keyVersion"], 2)
        self.assertEqual(members_by_id["mem_3"]["payload"]["keyVersion"], 1)
        self.assertEqual(members_by_id["mem_3"]["payload"]["ciphertextB64"], dummy_payload("3")["ciphertextB64"])

        # 剩余 3 人中，u2 发起移出 u4（可投票者为 u2、u3 共 2 人，需 2 票同意）
        kicked_pending = self.store.create_kick_proposal(users[1], dorm_id, "mem_4", reason="换寝室")
        prop_id = kicked_pending["dorm"]["pendingKickProposals"][0]["proposalId"]
        self.assertEqual(kicked_pending["dorm"]["pendingKickProposals"][0]["requiredApprovals"], 2)
        with self.assertRaises(dorm_server.ApiError):
            self.store.vote_kick_proposal(users[3], dorm_id, prop_id, "REJECT")
        after_kick = self.store.vote_kick_proposal(users[2], dorm_id, prop_id, "APPROVE")
        self.assertEqual([m["memberId"] for m in after_kick["dorm"]["members"]], ["mem_2", "mem_3"])
        self.assertTrue(after_kick["dorm"]["needsKeyRotation"])
        self.assertEqual(self.store.get_my_state(users[3])["status"], "NONE")

        # 仅剩 2 人时禁止发起移出投票，引导直接退出
        with self.assertRaises(dorm_server.ApiError) as two_err:
            self.store.create_kick_proposal(users[1], dorm_id, "mem_3", reason="测试")
        self.assertEqual(two_err.exception.status, 409)
        self.assertEqual(two_err.exception.code, "TWO_MEMBER_DORM_USE_LEAVE")

    def test_member_departure_reevaluates_pending_kick_proposals(self) -> None:
        # 场景 1：4 人寝室（u1..u4）中 u1+u2 同意移出 u4（需 2/3 -> 待定? 3 人过半是 2，改为 5 人需 3 票）
        users = [self._register(i) for i in range(1, 6)]
        dorm_id = self._create_sealed_dorm(users, name="五人寝", max_members=6)
        # 5 人中踢 u5：可投票 4 人，需 3 票。u1 发起(1) + u2 同意(2) -> 仍 PENDING
        st = self.store.create_kick_proposal(users[0], dorm_id, "mem_5", reason="换宿")
        prop_id = st["dorm"]["pendingKickProposals"][0]["proposalId"]
        self.store.vote_kick_proposal(users[1], dorm_id, prop_id, "APPROVE")
        self.assertEqual(len(self.store.get_my_state(users[0])["dorm"]["pendingKickProposals"]), 1)

        # u3 主动离寝 -> 剩余 4 人（踢 u5 的可投票人数变为 3 人，门槛降为 2 票，现有 2 票立即生效移出 u5）
        self.store.leave_dorm(users[2], dorm_id)
        remaining = [m["memberId"] for m in self.store.get_my_state(users[0])["dorm"]["members"]]
        self.assertEqual(remaining, ["mem_1", "mem_2", "mem_4"])

        # 场景 2：3 人寝室（u1, u2, u4）中 u1 发起移出 u4（1/2 PENDING），随后 u2 离寝 -> 仅剩 2 人，原提案应自动取消
        st2 = self.store.create_kick_proposal(users[0], dorm_id, "mem_4", reason="测试")
        prop_id2 = st2["dorm"]["pendingKickProposals"][0]["proposalId"]
        self.store.leave_dorm(users[1], dorm_id)
        prop_row = self.store._conn.execute("SELECT status FROM kick_proposals WHERE proposal_id = ?", (prop_id2,)).fetchone()
        self.assertEqual(prop_row["status"], "CANCELLED")
        self.assertEqual([m["memberId"] for m in self.store.get_my_state(users[0])["dorm"]["members"]], ["mem_1", "mem_4"])

    def test_update_settings_auto_locks_when_lowering_max_and_logs_events(self) -> None:
        users = [self._register(i) for i in range(1, 4)]
        dorm_id = self._create_sealed_dorm(users, name="旧名", max_members=6)
        invite = self.store.create_invite(users[0], dorm_id, ttl_minutes=15)

        updated = self.store.update_settings(users[0], dorm_id, dorm_name="新名302", max_members=3)
        self.assertEqual(updated["dorm"]["dormName"], "新名302")
        self.assertEqual(updated["dorm"]["maxMembers"], 3)
        self.assertTrue(updated["dorm"]["isLocked"])
        event_types = {e["eventType"] for e in updated["dorm"]["events"]}
        self.assertIn("DORM_NAME_CHANGED", event_types)
        self.assertIn("DORM_MAX_MEMBERS_CHANGED", event_types)
        self.assertIn("DORM_AUTO_LOCKED", event_types)
        with self.assertRaises(dorm_server.ApiError) as inv_err:
            self.store.preview_invite(dorm_id, invite["inviteToken"])
        self.assertEqual(inv_err.exception.code, "INVITE_INVALID")

    def test_crypto_validation_auth_hashing_key_version_cap_and_migration(self) -> None:
        # 1) 非法公钥与密文格式拦截
        bad_keys = [
            "not-base64!!!",
            base64.b64encode(b"\x00" * 91).decode("ascii"),
            base64.b64encode(dorm_server.P256_SPKI_PREFIX + b"\x00" * 64).decode("ascii"),
            base64.b64encode(dorm_server.P256_SPKI_PREFIX + b"\x01" * 64).decode("ascii"),  # 不在 P-256 曲线上
        ]
        for bad_pk in bad_keys:
            with self.assertRaises(dorm_server.ApiError) as err:
                self.store.authenticate(
                    "mem_bad",
                    "secret_token_valid_length",
                    allow_register=True,
                    public_key_b64=bad_pk,
                    display_name="坏公钥",
                    masked_phone="138****0000",
                )
            self.assertEqual(err.exception.status, 400)

        # 2) 短密钥注册被拒，统一 401 文案防枚举，且兼容历史 64 hex SHA-256 哈希
        with self.assertRaises(dorm_server.ApiError) as short_err:
            self.store.authenticate(
                "mem_short",
                "short",
                allow_register=True,
                public_key_b64=make_p256_public_key_b64(50),
                display_name="短密",
                masked_phone="138****0050",
            )
        self.assertEqual(short_err.exception.status, 400)

        u1 = self._register(1)
        self.assertTrue(u1["auth_secret_hash"].startswith("v2$"))
        with self.assertRaises(dorm_server.ApiError) as e_unknown:
            self.store.authenticate("mem_nobody", "secret_token_00000001")
        with self.assertRaises(dorm_server.ApiError) as e_wrong:
            self.store.authenticate("mem_1", "wrong_secret_token_0000")
        self.assertEqual(e_unknown.exception.message, e_wrong.exception.message)

        # 兼容旧 64 hex 哈希
        legacy_secret = "legacy_secret_token_123456"
        with self.store._conn:
            self.store._conn.execute(
                "UPDATE identities SET auth_secret_hash = ? WHERE member_id = 'mem_1'",
                (dorm_server.sha256_hex(legacy_secret),),
            )
        authed = self.store.authenticate("mem_1", legacy_secret)
        self.assertEqual(authed["member_id"], "mem_1")
        # 机会式自动升级历史无盐哈希为 v2$ 随机盐格式
        self.assertTrue(authed["auth_secret_hash"].startswith("v2$"))

        # 非规范 Base64 尾位（非零填充位）必须被拒绝
        raw_pk = base64.b64decode(make_p256_public_key_b64(55))
        canon_pk = base64.b64encode(raw_pk).decode("ascii")
        # 91 字节 % 3 == 1，末尾为 'X=='，其中 X 低 4 bit 为未使用填充位，翻转最低位后解码字节相同但非规范
        b64_alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        non_canon_char = b64_alphabet[b64_alphabet.index(canon_pk[-3]) ^ 1]
        non_canon_pk = canon_pk[:-3] + non_canon_char + "=="
        self.assertEqual(base64.b64decode(non_canon_pk, validate=True), raw_pk)
        self.assertNotEqual(non_canon_pk, canon_pk)
        with self.assertRaises(dorm_server.ApiError) as nc_err:
            self.store.authenticate(
                "mem_non_canon",
                "secret_token_non_canon_1234",
                allow_register=True,
                public_key_b64=non_canon_pk,
                display_name="非规范",
                masked_phone="138****9999",
            )
        self.assertEqual(nc_err.exception.status, 400)

        # 3) MAX_KEY_VERSION 封顶防变砖
        u2 = self._register(2)
        dorm_id = self._create_sealed_dorm([u1, u2])

        # 在寝室中禁止修改 maskedPhone 与 displayName（防绕过客户端防劫持校验）
        with self.assertRaises(dorm_server.ApiError) as prof_err:
            self.store.authenticate(
                "mem_2",
                "secret_token_00000002",
                masked_phone="139****8888",
            )
        self.assertEqual(prof_err.exception.code, "PROFILE_LOCKED")
        with self.assertRaises(dorm_server.ApiError) as name_err:
            self.store.authenticate(
                "mem_2",
                "secret_token_00000002",
                display_name="冒充室友",
            )
        self.assertEqual(name_err.exception.code, "PROFILE_LOCKED")

        # 已过期未封口大厅不应误锁公钥或资料修改
        u_exp = self._register(88)
        exp_lobby = self.store.create_lobby(u_exp, "超时大厅", max_members=4, ttl_minutes=1)
        with self.store._conn:
            self.store._conn.execute(
                "UPDATE dorms SET lobby_expires_at_ms = ? WHERE dorm_id = ?",
                (dorm_server.now_ms() - 10_000, exp_lobby["dorm"]["dormId"]),
            )
        refreshed_exp = self.store.authenticate(
            "mem_88",
            "secret_token_00000088",
            public_key_b64=make_p256_public_key_b64(888),
            masked_phone="137****8888",
        )
        self.assertEqual(refreshed_exp["masked_phone"], "137****8888")
        with self.store._conn:
            self.store._conn.execute(
                "UPDATE dorms SET key_version = ?, needs_key_rotation = 1 WHERE dorm_id = ?",
                (dorm_server.MAX_KEY_VERSION, dorm_id),
            )
        with self.assertRaises(dorm_server.ApiError) as cap_err:
            self.store.rotate_room_key(
                u1,
                dorm_id,
                expected_key_version=dorm_server.MAX_KEY_VERSION,
                expected_member_ids=["mem_1", "mem_2"],
                key_envelopes={"mem_1": dummy_envelope("cap1"), "mem_2": dummy_envelope("cap2")},
                reencrypted_payloads={},
            )
        self.assertEqual(cap_err.exception.code, "KEY_VERSION_LIMIT_REACHED")

        # 4) 过期 join_requests 清理时清空 join_votes 密文
        u3 = self._register(3)
        with self.store._conn:
            self.store._conn.execute(
                "UPDATE dorms SET key_version = 1, needs_key_rotation = 0, is_locked = 0 WHERE dorm_id = ?",
                (dorm_id,),
            )
        inv = self.store.create_invite(u1, dorm_id, ttl_minutes=10)
        self.store.apply_invite(u3, dorm_id, inv["inviteToken"])
        req_id = self.store.get_my_state(u1)["dorm"]["pendingJoinRequests"][0]["requestId"]
        self.store.vote_join_request(u1, dorm_id, req_id, "APPROVE", 1, dummy_envelope("exp1"))
        with self.store._conn:
            self.store._conn.execute("UPDATE join_requests SET expires_at_ms = 1 WHERE request_id = ?", (req_id,))
            self.store._cleanup_expired_locked(dorm_server.now_ms(), force=True)
        expired_status = self.store._conn.execute("SELECT status FROM join_requests WHERE request_id = ?", (req_id,)).fetchone()["status"]
        self.assertEqual(expired_status, "EXPIRED")
        scrubbed = self.store._conn.execute(
            "SELECT ciphertext_b64 FROM join_votes WHERE request_id = ? AND ciphertext_b64 IS NOT NULL",
            (req_id,),
        ).fetchall()
        self.assertEqual(scrubbed, [])

        # 5) 历史 SQLite 库缺少 notified_at_ms 列时自动迁移至 user_version = 1
        legacy_db = Path(self._tmpdir.name) / "legacy.sqlite3"
        conn = sqlite3.connect(str(legacy_db))
        conn.execute(
            """
            CREATE TABLE join_requests (
                request_id TEXT PRIMARY KEY,
                dorm_id TEXT NOT NULL,
                invite_token TEXT NOT NULL,
                applicant_member_id TEXT NOT NULL,
                display_name TEXT NOT NULL,
                masked_phone TEXT NOT NULL,
                public_key_b64 TEXT NOT NULL,
                status TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                expires_at_ms INTEGER NOT NULL,
                resolved_at_ms INTEGER
            )
            """
        )
        conn.commit()
        conn.close()
        migrated_store = dorm_server.DormStore(legacy_db)
        try:
            cols = {r["name"] for r in migrated_store._conn.execute("PRAGMA table_info(join_requests)").fetchall()}
            self.assertIn("notified_at_ms", cols)
            uv = migrated_store._conn.execute("PRAGMA user_version").fetchone()[0]
            self.assertEqual(uv, 1)
        finally:
            migrated_store.close()

    def test_rate_limiter_does_not_leak_keys_and_respects_max_keys(self) -> None:
        limiter = dorm_server.SlidingWindowRateLimiter(limit_per_minute=2, max_keys=16)
        for i in range(100):
            self.assertFalse(limiter.is_blocked(f"10.0.0.{i}"))
        self.assertEqual(len(limiter._hits), 0)
        # 活跃封禁 IP 在 LRU 策略下不会被后来少量不活跃 IP 挤掉
        self.assertTrue(limiter.allow("203.0.113.1"))
        self.assertTrue(limiter.allow("203.0.113.1"))
        self.assertFalse(limiter.allow("203.0.113.1"))
        for i in range(15):
            limiter.allow(f"192.168.1.{i}")
        # 刷新被封禁 IP 的 LRU 热度后再注入新 IP，应驱逐更早的普通 IP 而非被封禁 IP
        self.assertTrue(limiter.is_blocked("203.0.113.1"))
        limiter.allow("192.168.1.99")
        self.assertTrue(limiter.is_blocked("203.0.113.1"))
        for i in range(50):
            limiter.allow(f"192.168.2.{i}")
        self.assertLessEqual(len(limiter._hits), 16)


class DormHttpIntegrationTests(unittest.TestCase):
    def setUp(self) -> None:
        self._tmpdir = tempfile.TemporaryDirectory()
        self.store = dorm_server.DormStore(Path(self._tmpdir.name) / "http.sqlite3")
        self.app_token = "test_app_token_xyz"
        self.httpd = dorm_server.DormHttpServer(
            ("127.0.0.1", 0),
            self.store,
            app_token=self.app_token,
            code_fail_limit_per_min=3,
            rate_limit_per_min=300,
            lobby_create_limit_per_min=50,
            register_limit_per_min=100,
        )
        self.port = self.httpd.server_address[1]
        self._thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self._thread.start()

    def tearDown(self) -> None:
        self.httpd.shutdown()
        self.httpd.server_close()
        self.store.close()
        self._tmpdir.cleanup()

    def _member_headers(self, idx: int) -> dict[str, str]:
        return {
            "X-Member-Id": f"http_mem_{idx}",
            "X-Member-Secret": f"http_secret_token_{idx:08d}",
        }

    def _profile_body(self, idx: int) -> dict[str, object]:
        return {
            "displayName": f"测试同学{idx}",
            "maskedPhone": f"139****{idx:04d}",
            "publicKeyB64": make_p256_public_key_b64(200 + idx),
        }

    def _request(
        self,
        method: str,
        path: str,
        body: dict | None = None,
        headers: dict[str, str] | None = None,
    ) -> tuple[int, dict, dict[str, str]]:
        data = None if body is None else json.dumps(body).encode("utf-8")
        req_headers = {"X-App-Token": self.app_token}
        if data is not None:
            req_headers["Content-Type"] = "application/json"
        if headers:
            req_headers.update(headers)
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.port}{path}",
            data=data,
            headers=req_headers,
            method=method,
        )
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                resp_headers = {k.lower(): v for k, v in resp.headers.items()}
                return resp.status, json.loads(resp.read().decode("utf-8")), resp_headers
        except urllib.error.HTTPError as err:
            resp_headers = {k.lower(): v for k, v in err.headers.items()}
            return err.code, json.loads(err.read().decode("utf-8")), resp_headers

    def _raw_http_exchange(self, raw_request: bytes) -> bytes:
        with socket.create_connection(("127.0.0.1", self.port), timeout=5) as sock:
            sock.sendall(raw_request)
            chunks = []
            while True:
                data = sock.recv(4096)
                if not data:
                    break
                chunks.append(data)
            return b"".join(chunks)

    def test_auth_and_lobby_code_bruteforce_without_polluting_identities(self) -> None:
        status, health, headers = self._request("GET", "/health", headers={"X-App-Token": ""})
        self.assertEqual(status, 200)
        self.assertTrue(health["ok"])
        self.assertEqual(headers.get("server"), "StarSign-Dorm")

        status, err, _ = self._request("GET", "/v1/me/state", headers={"X-App-Token": "wrong"})
        self.assertEqual(status, 401)
        self.assertEqual(err["error"], "INVALID_APP_TOKEN")

        # 非 ASCII X-App-Token 返回 401 而非 500 TypeError
        raw_non_ascii = (
            f"GET /v1/me/state HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"X-App-Token: \u4e2d\u6587Token\r\n"
            f"Connection: close\r\n\r\n"
        ).encode("utf-8")
        raw_resp = self._raw_http_exchange(raw_non_ascii)
        self.assertIn(b"401 Unauthorized", raw_resp)
        self.assertIn(b"INVALID_APP_TOKEN", raw_resp)

        h = self._member_headers(1)
        body_req = {"lobbyCode": "999999", **self._profile_body(1)}
        for _ in range(3):
            code, body, _ = self._request("POST", "/v1/dorms/lobbies/join", body=body_req, headers=h)
            self.assertEqual(code, 404)
            self.assertEqual(body["error"], "LOBBY_NOT_FOUND")
        # 失败探测不能向 identities 表写入僵尸记录
        count = self.store._conn.execute("SELECT COUNT(*) AS c FROM identities").fetchone()["c"]
        self.assertEqual(count, 0)

        code, body, _ = self._request("POST", "/v1/dorms/lobbies/join", body=body_req, headers=h)
        self.assertEqual(code, 429)
        self.assertEqual(body["error"], "CODE_RATE_LIMITED")

    def test_invites_apply_rate_limit_and_no_identity_pollution(self) -> None:
        h = self._member_headers(50)
        req_body = {"dormId": "dorm_missing", "inviteToken": "bad_token", **self._profile_body(50)}
        for _ in range(3):
            code, body, _ = self._request("POST", "/v1/dorms/invites/apply", body=req_body, headers=h)
            self.assertEqual(code, 404)
            self.assertEqual(body["error"], "INVITE_INVALID")
        self.assertEqual(self.store._conn.execute("SELECT COUNT(*) AS c FROM identities").fetchone()["c"], 0)
        code, body, _ = self._request("POST", "/v1/dorms/invites/apply", body=req_body, headers=h)
        self.assertEqual(code, 429)
        self.assertEqual(body["error"], "CODE_RATE_LIMITED")

    def test_malformed_types_http_framing_and_unsupported_methods(self) -> None:
        h1 = self._member_headers(10)
        code, _, _ = self._request("POST", "/v1/me/register", body=self._profile_body(10), headers=h1)
        self.assertEqual(code, 200)

        # displayName 非字符串 -> 400 (不是 500)
        code, body, _ = self._request(
            "POST",
            "/v1/me/register",
            body={"displayName": 123, "maskedPhone": "139****0010", "publicKeyB64": make_p256_public_key_b64(210)},
            headers=h1,
        )
        self.assertEqual(code, 400)
        self.assertEqual(body["error"], "INVALID_PARAM")

        # ttlMinutes 类型混淆 ([1], True, 3.0) -> 全部 400
        for bad_ttl in ([1], True, 3.0):
            code, body, _ = self._request(
                "POST",
                "/v1/dorms/lobbies",
                body={"dormName": "畸形测试", "maxMembers": 4, "ttlMinutes": bad_ttl, **self._profile_body(10)},
                headers=h1,
            )
            self.assertEqual(code, 400, f"bad_ttl={bad_ttl!r}")

        # 创建有效寝室以测试 keyVersion=true、isLocked="false"、isManualUpdate="yes"
        code, lobby, _ = self._request(
            "POST",
            "/v1/dorms/lobbies",
            body={"dormName": "校验寝室", "maxMembers": 4, "ttlMinutes": 3, **self._profile_body(10)},
            headers=h1,
        )
        self.assertEqual(code, 200)
        dorm_id = lobby["dorm"]["dormId"]
        code, _, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_id}/lobby/seal",
            body={
                "expectedMemberIds": ["http_mem_10"],
                "expectedMemberPublicKeys": {"http_mem_10": make_p256_public_key_b64(210)},
                "keyEnvelopes": {"http_mem_10": dummy_envelope("10")},
                "creatorPayload": dummy_payload("10"),
            },
            headers=h1,
        )
        self.assertEqual(code, 200)

        code, _, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_id}/payload",
            body={"keyVersion": True, "payload": dummy_payload("10b"), "isManualUpdate": True},
            headers=h1,
        )
        self.assertEqual(code, 400)

        code, _, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_id}/payload",
            body={"keyVersion": 1, "payload": dummy_payload("10b"), "isManualUpdate": "yes"},
            headers=h1,
        )
        self.assertEqual(code, 400)

        code, _, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_id}/settings",
            body={"isLocked": "false"},
            headers=h1,
        )
        self.assertEqual(code, 400)

        # 不支持的 HTTP 方法返回 JSON 405 + Allow
        code, err_body, err_headers = self._request("PUT", "/v1/me/state", body={}, headers=h1)
        self.assertEqual(code, 405)
        self.assertEqual(err_body["error"], "METHOD_NOT_ALLOWED")
        self.assertEqual(err_headers.get("allow"), "GET, POST")

        # Transfer-Encoding: chunked 拒绝并强制 Connection: close
        raw_chunked = (
            f"POST /v1/me/register HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"X-App-Token: {self.app_token}\r\n"
            f"Transfer-Encoding: chunked\r\n\r\n"
            f"2\r\n{{}}\r\n0\r\n\r\n"
        ).encode("ascii")
        resp_chunked = self._raw_http_exchange(raw_chunked)
        self.assertIn(b"400 Bad Request", resp_chunked)
        self.assertIn(b"UNSUPPORTED_TRANSFER_ENCODING", resp_chunked)
        self.assertIn(b"Connection: close", resp_chunked)

        # 重复 Content-Length 拒绝并关闭连接
        raw_dup_cl = (
            f"POST /v1/me/register HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"X-App-Token: {self.app_token}\r\n"
            f"Content-Length: 2\r\n"
            f"Content-Length: 2\r\n\r\n{{}}"
        ).encode("ascii")
        resp_dup = self._raw_http_exchange(raw_dup_cl)
        self.assertIn(b"400 Bad Request", resp_dup)
        self.assertIn(b"INVALID_LENGTH", resp_dup)
        self.assertIn(b"Connection: close", resp_dup)

        # 413 PAYLOAD_TOO_LARGE 必须带 Connection: close 防止 Keep-Alive 走私
        raw_413 = (
            f"POST /v1/me/register HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"X-App-Token: {self.app_token}\r\n"
            f"Content-Length: {dorm_server.MAX_BODY_BYTES + 100}\r\n\r\n"
        ).encode("ascii")
        resp_413 = self._raw_http_exchange(raw_413)
        self.assertIn(b"413", resp_413)
        self.assertIn(b"PAYLOAD_TOO_LARGE", resp_413)
        self.assertIn(b"Connection: close", resp_413)

        # Keep-Alive POST 触发 401 时必须带 Connection: close，不能将未读 Body 当作第二条请求执行
        smuggled_get = f"GET /health HTTP/1.1\r\nHost: 127.0.0.1:{self.port}\r\nConnection: close\r\n\r\n".encode("ascii")
        raw_401_smuggle = (
            f"POST /v1/me/register HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"X-App-Token: wrong_token\r\n"
            f"Content-Length: {len(smuggled_get)}\r\n\r\n"
        ).encode("ascii") + smuggled_get
        resp_401_smuggle = self._raw_http_exchange(raw_401_smuggle)
        self.assertIn(b"401 Unauthorized", resp_401_smuggle)
        self.assertIn(b"Connection: close", resp_401_smuggle)
        self.assertNotIn(b"200 OK", resp_401_smuggle)

        # GET 携带非零 Content-Length 必须 400 + Connection: close，防止 Keep-Alive 走私
        raw_get_body = (
            f"GET /health HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"Content-Length: {len(smuggled_get)}\r\n\r\n"
        ).encode("ascii") + smuggled_get
        resp_get_body = self._raw_http_exchange(raw_get_body)
        self.assertIn(b"400 Bad Request", resp_get_body)
        self.assertIn(b"UNEXPECTED_BODY", resp_get_body)
        self.assertIn(b"Connection: close", resp_get_body)
        self.assertNotIn(b"200 OK", resp_get_body)

        # 超长 Content-Length（>4300 位数字）返回 400 而非 500 ValueError
        raw_huge_digits = (
            f"POST /v1/me/register HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"X-App-Token: {self.app_token}\r\n"
            f"Content-Length: {'0' * 5000}\r\n\r\n"
        ).encode("ascii")
        resp_huge_digits = self._raw_http_exchange(raw_huge_digits)
        self.assertIn(b"400 Bad Request", resp_huge_digits)
        self.assertIn(b"INVALID_LENGTH", resp_huge_digits)
        self.assertIn(b"Connection: close", resp_huge_digits)

        # 非常规 HTTP 方法（如 TRACE）统一返回 JSON 405 而非 HTML 501
        raw_trace = (
            f"TRACE /health HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"Connection: close\r\n\r\n"
        ).encode("ascii")
        resp_trace = self._raw_http_exchange(raw_trace)
        self.assertIn(b"405", resp_trace)
        self.assertIn(b"METHOD_NOT_ALLOWED", resp_trace)

        # 非法 URL（损坏 IPv6）返回 400 INVALID_URL 而非 500
        raw_bad_url = (
            f"GET http://[::1 HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{self.port}\r\n"
            f"Connection: close\r\n\r\n"
        ).encode("ascii")
        resp_bad_url = self._raw_http_exchange(raw_bad_url)
        self.assertIn(b"400 Bad Request", resp_bad_url)
        self.assertIn(b"INVALID_URL", resp_bad_url)

        # 业务 POST 接口（如 /payload）夹带 maskedPhone/displayName 不得篡改成员档案
        c, payload_ok, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_id}/payload",
            body={
                "keyVersion": 1,
                "payload": dummy_payload("10_clean"),
                "isManualUpdate": True,
                "maskedPhone": "130****9999",
                "displayName": "冒充他人",
            },
            headers=h1,
        )
        self.assertEqual(c, 200)
        self.assertEqual(payload_ok["dorm"]["members"][0]["maskedPhone"], "139****0010")
        self.assertEqual(payload_ok["dorm"]["members"][0]["displayName"], "测试同学10")

        # member_id 存在性预言机回归：已注册但口令错误 + 无效建寝码与未注册一致返回 404
        wrong_secret_existing = {
            "X-Member-Id": "http_mem_10",
            "X-Member-Secret": "wrong_secret_token_99999999",
        }
        c_exist, b_exist, _ = self._request(
            "POST",
            "/v1/dorms/lobbies/join",
            body={"lobbyCode": "987654", **self._profile_body(10)},
            headers=wrong_secret_existing,
        )
        self.assertEqual(c_exist, 404)
        self.assertEqual(b_exist["error"], "LOBBY_NOT_FOUND")

    def test_full_http_lifecycle_and_cross_dorm_idor_matrix(self) -> None:
        # 寝室 A：u1, u2, u3；寝室 B：outsider (u9)
        h1, h2, h3, h4, h9 = [self._member_headers(i) for i in (1, 2, 3, 4, 9)]
        code, lobby_a, _ = self._request(
            "POST",
            "/v1/dorms/lobbies",
            body={"dormName": "A301", "maxMembers": 5, "ttlMinutes": 5, **self._profile_body(1)},
            headers=h1,
        )
        self.assertEqual(code, 200)
        dorm_a = lobby_a["dorm"]["dormId"]
        code_a = lobby_a["dorm"]["lobbyCode"]

        # u2、u3、u4 加入大厅，u1 踢出 u4
        for idx, h in ((2, h2), (3, h3), (4, h4)):
            c, _, _ = self._request("POST", "/v1/dorms/lobbies/join", body={"lobbyCode": code_a, **self._profile_body(idx)}, headers=h)
            self.assertEqual(c, 200)
        # 非房主踢人 -> 403
        c, _, _ = self._request("POST", f"/v1/dorms/{dorm_a}/lobby/kick", body={"targetMemberId": "http_mem_4"}, headers=h2)
        self.assertEqual(c, 403)
        # 房主踢 u4 -> 200
        c, _, _ = self._request("POST", f"/v1/dorms/{dorm_a}/lobby/kick", body={"targetMemberId": "http_mem_4"}, headers=h1)
        self.assertEqual(c, 200)

        # 封口建寝 A
        c, sealed, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_a}/lobby/seal",
            body={
                "expectedMemberIds": ["http_mem_1", "http_mem_2", "http_mem_3"],
                "expectedMemberPublicKeys": {
                    "http_mem_1": make_p256_public_key_b64(201),
                    "http_mem_2": make_p256_public_key_b64(202),
                    "http_mem_3": make_p256_public_key_b64(203),
                },
                "keyEnvelopes": {
                    "http_mem_1": dummy_envelope("h1"),
                    "http_mem_2": dummy_envelope("h2"),
                    "http_mem_3": dummy_envelope("h3"),
                },
                "creatorPayload": dummy_payload("h1"),
            },
            headers=h1,
        )
        self.assertEqual(c, 200)
        self.assertEqual(sealed["status"], "ACTIVE")

        # 消除 join_lobby 409/404 预言机：已在寝室 A 的 u2 用任意不存在建寝码应返回 409 ALREADY_IN_DORM
        c, oracle_body, _ = self._request(
            "POST",
            "/v1/dorms/lobbies/join",
            body={"lobbyCode": "000000", **self._profile_body(2)},
            headers=h2,
        )
        self.assertEqual(c, 409)
        self.assertEqual(oracle_body["error"], "ALREADY_IN_DORM")

        # 建寝室 B（u9）用于跨寝室 IDOR 越权矩阵测试
        c, lobby_b, _ = self._request(
            "POST",
            "/v1/dorms/lobbies",
            body={"dormName": "B404", "maxMembers": 4, "ttlMinutes": 3, **self._profile_body(9)},
            headers=h9,
        )
        self.assertEqual(c, 200)
        dorm_b = lobby_b["dorm"]["dormId"]
        c, _, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_b}/lobby/seal",
            body={
                "expectedMemberIds": ["http_mem_9"],
                "keyEnvelopes": {"http_mem_9": dummy_envelope("h9")},
                "creatorPayload": dummy_payload("h9"),
            },
            headers=h9,
        )
        self.assertEqual(c, 200)

        # 生成寝室 A 邀请 -> u4 预览 -> 申请 -> 撤回 -> 再申请 -> u1 & u2 同意入寝
        c, inv, _ = self._request("POST", f"/v1/dorms/{dorm_a}/invite", body={"ttlMinutes": 15}, headers=h1)
        self.assertEqual(c, 200)
        c, prev, _ = self._request(
            "POST",
            "/v1/dorms/invites/preview",
            body={"dormId": dorm_a, "inviteToken": inv["inviteToken"]},
        )
        self.assertEqual(c, 200)
        self.assertEqual(prev["memberCount"], 3)

        c, applied, _ = self._request(
            "POST",
            "/v1/dorms/invites/apply",
            body={"dormId": dorm_a, "inviteToken": inv["inviteToken"], **self._profile_body(4)},
            headers=h4,
        )
        self.assertEqual(c, 200)
        req_cancel_id = applied["pendingRequest"]["requestId"]
        c, cancelled, _ = self._request("POST", f"/v1/requests/{req_cancel_id}/cancel", body={}, headers=h4)
        self.assertEqual(c, 200)
        self.assertEqual(cancelled["status"], "NONE")

        # 再次申请并保留等待测试 IDOR 与投票
        c, applied2, _ = self._request(
            "POST",
            "/v1/dorms/invites/apply",
            body={"dormId": dorm_a, "inviteToken": inv["inviteToken"], **self._profile_body(4)},
            headers=h4,
        )
        self.assertEqual(c, 200)
        req_id = applied2["pendingRequest"]["requestId"]

        # u1 发起针对 u3 的踢人提案以供 IDOR 测试
        c, kick_state, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_a}/kicks",
            body={"targetMemberId": "http_mem_3", "reason": "测试"},
            headers=h1,
        )
        self.assertEqual(c, 200)
        prop_id = kick_state["dorm"]["pendingKickProposals"][0]["proposalId"]

        # 跨寝室 IDOR 矩阵：寝室 B 的 u9 尝试操作寝室 A 的所有敏感接口，必须全部 403 NOT_ACTIVE_MEMBER
        idor_calls = [
            (f"/v1/dorms/{dorm_a}/invite", {"ttlMinutes": 10}),
            (f"/v1/dorms/{dorm_a}/invite/revoke", {}),
            (f"/v1/dorms/{dorm_a}/requests/{req_id}/vote", {"decision": "REJECT"}),
            (f"/v1/dorms/{dorm_a}/payload", {"keyVersion": 1, "payload": dummy_payload("idor"), "isManualUpdate": True}),
            (f"/v1/dorms/{dorm_a}/settings", {"isLocked": True}),
            (f"/v1/dorms/{dorm_a}/leave", {}),
            (f"/v1/dorms/{dorm_a}/kicks", {"targetMemberId": "http_mem_2"}),
            (f"/v1/dorms/{dorm_a}/kicks/{prop_id}/vote", {"decision": "APPROVE"}),
            (
                f"/v1/dorms/{dorm_a}/keys/rotate",
                {
                    "expectedKeyVersion": 1,
                    "expectedMemberIds": ["http_mem_1", "http_mem_2", "http_mem_3"],
                    "keyEnvelopes": {"http_mem_1": dummy_envelope("x")},
                    "reencryptedPayloads": {},
                },
            ),
        ]
        for path, payload in idor_calls:
            code, err_b, _ = self._request("POST", path, body=payload, headers=h9)
            self.assertEqual(code, 403, f"IDOR failed for {path}: {code} {err_b}")
            self.assertEqual(err_b["error"], "NOT_ACTIVE_MEMBER", f"IDOR wrong code for {path}")

        # 正常流转：u2 反对踢 u3 -> 提案被否决；u1+u2 同意 u4 入寝；u1 关闭邀请码；u3 退出；u1 轮换密钥
        c, _, _ = self._request("POST", f"/v1/dorms/{dorm_a}/kicks/{prop_id}/vote", body={"decision": "REJECT"}, headers=h2)
        self.assertEqual(c, 200)
        c, _, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_a}/requests/{req_id}/vote",
            body={"decision": "APPROVE", "keyVersion": 1, "keyEnvelope": dummy_envelope("u4_1")},
            headers=h1,
        )
        self.assertEqual(c, 200)
        c, _, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_a}/requests/{req_id}/vote",
            body={"decision": "APPROVE", "keyVersion": 1, "keyEnvelope": dummy_envelope("u4_2")},
            headers=h2,
        )
        self.assertEqual(c, 200)
        c, _, _ = self._request("POST", f"/v1/dorms/{dorm_a}/invite/revoke", body={}, headers=h1)
        self.assertEqual(c, 200)
        c, _, _ = self._request("POST", f"/v1/dorms/{dorm_a}/leave", body={}, headers=h3)
        self.assertEqual(c, 200)
        c, rotated, _ = self._request(
            "POST",
            f"/v1/dorms/{dorm_a}/keys/rotate",
            body={
                "expectedKeyVersion": 1,
                "expectedMemberIds": ["http_mem_1", "http_mem_2", "http_mem_4"],
                "keyEnvelopes": {
                    "http_mem_1": dummy_envelope("r1"),
                    "http_mem_2": dummy_envelope("r2"),
                    "http_mem_4": dummy_envelope("r4"),
                },
                "reencryptedPayloads": {"http_mem_1": dummy_payload("r1_self")},
            },
            headers=h1,
        )
        self.assertEqual(c, 200)
        self.assertEqual(rotated["dorm"]["keyVersion"], 2)

    def test_trusted_proxies_controls_xff_rate_limit_key(self) -> None:
        # 默认未配置 trusted_proxies 时，伪造 X-Forwarded-For 不能绕过按对端 IP 的限流
        h = self._member_headers(77)
        for i in range(3):
            code, _, _ = self._request(
                "POST",
                "/v1/dorms/invites/preview",
                body={"dormId": "dorm_missing", "inviteToken": "bad"},
                headers={**h, "X-Forwarded-For": f"203.0.113.{i + 1}"},
            )
            self.assertEqual(code, 404)
        code, body, _ = self._request(
            "POST",
            "/v1/dorms/invites/preview",
            body={"dormId": "dorm_missing", "inviteToken": "bad"},
            headers={**h, "X-Forwarded-For": "203.0.113.99"},
        )
        self.assertEqual(code, 429)
        self.assertEqual(body["error"], "CODE_RATE_LIMITED")

        # 显式信任 127.0.0.1 代理时，取右侧首个非受信任客户端 IP 进行独立限流
        proxy_server = dorm_server.DormHttpServer(
            ("127.0.0.1", 0),
            self.store,
            app_token=self.app_token,
            code_fail_limit_per_min=2,
            trusted_proxies="127.0.0.1",
        )
        proxy_port = proxy_server.server_address[1]
        proxy_thread = threading.Thread(target=proxy_server.serve_forever, daemon=True)
        proxy_thread.start()
        try:
            def call_proxy(xff: str) -> int:
                req = urllib.request.Request(
                    f"http://127.0.0.1:{proxy_port}/v1/dorms/invites/preview",
                    data=json.dumps({"dormId": "dorm_missing", "inviteToken": "bad"}).encode("utf-8"),
                    headers={
                        "X-App-Token": self.app_token,
                        "Content-Type": "application/json",
                        "X-Forwarded-For": xff,
                    },
                    method="POST",
                )
                try:
                    with urllib.request.urlopen(req, timeout=5) as resp:
                        return resp.status
                except urllib.error.HTTPError as err:
                    err.read()
                    return err.code

            # 客户端 198.51.100.10 连续 2 次失败后第 3 次被 429，即使伪造左侧 IP 也无法绕过
            self.assertEqual(call_proxy("1.1.1.1, 198.51.100.10"), 404)
            self.assertEqual(call_proxy("2.2.2.2, 198.51.100.10"), 404)
            self.assertEqual(call_proxy("3.3.3.3, 198.51.100.10"), 429)
            # 另一真实客户端 198.51.100.11 不受影响
            self.assertEqual(call_proxy("198.51.100.11"), 404)

            # 多条 X-Forwarded-For 头场景（首条伪造、第二条代理追加真实 IP）不可绕过限流
            def call_proxy_multi_xff(spoofed_ip: str, real_ip: str) -> bytes:
                body_bytes = json.dumps({"dormId": "dorm_missing", "inviteToken": "bad"}).encode("utf-8")
                raw_req = (
                    f"POST /v1/dorms/invites/preview HTTP/1.1\r\n"
                    f"Host: 127.0.0.1:{proxy_port}\r\n"
                    f"X-App-Token: {self.app_token}\r\n"
                    f"Content-Type: application/json\r\n"
                    f"Content-Length: {len(body_bytes)}\r\n"
                    f"X-Forwarded-For: {spoofed_ip}\r\n"
                    f"X-Forwarded-For: {real_ip}\r\n"
                    f"Connection: close\r\n\r\n"
                ).encode("ascii") + body_bytes
                with socket.create_connection(("127.0.0.1", proxy_port), timeout=5) as sock:
                    sock.sendall(raw_req)
                    chunks = []
                    while True:
                        d = sock.recv(4096)
                        if not d:
                            break
                        chunks.append(d)
                    return b"".join(chunks)

            self.assertIn(b"404 Not Found", call_proxy_multi_xff("198.51.100.201", "198.51.100.55"))
            self.assertIn(b"404 Not Found", call_proxy_multi_xff("198.51.100.202", "198.51.100.55"))
            self.assertIn(b"429", call_proxy_multi_xff("198.51.100.203", "198.51.100.55"))

            # 反代场景下畸形请求行在 headers 解析前触发 send_error 不得抛 AttributeError 导致 0 字节断连
            with socket.create_connection(("127.0.0.1", proxy_port), timeout=5) as sock:
                sock.sendall(b"BADREQUESTLINE\r\n\r\n")
                err_resp = sock.recv(4096)
            self.assertIn(b"400", err_resp)
        finally:
            proxy_server.shutdown()
            proxy_server.server_close()


if __name__ == "__main__":
    unittest.main(verbosity=2)
