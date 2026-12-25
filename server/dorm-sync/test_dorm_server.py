#!/usr/bin/env python3
"""StarSign 寝室同步服务端单元与 HTTP 集成测试。"""

from __future__ import annotations

import base64
import hashlib
import json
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
        # 发起人踢出误入的陌生人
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

        # 核对最新名单后封口成功
        sealed = self.store.seal_lobby(
            u1,
            dorm_id,
            expected_member_ids=["mem_1", "mem_2", "mem_3"],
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

    def test_invite_majority_approval_auto_lock_and_veto(self) -> None:
        # 建一个上限 5 人的寝室，初始 4 人（过半需要 3 票同意）
        users = [self._register(i) for i in range(1, 7)]
        lobby = self.store.create_lobby(users[0], "大寝室", max_members=5, ttl_minutes=5)
        dorm_id = lobby["dorm"]["dormId"]
        code = lobby["dorm"]["lobbyCode"]
        for u in users[1:4]:
            self.store.join_lobby(u, code)
        self.store.seal_lobby(
            users[0],
            dorm_id,
            expected_member_ids=["mem_1", "mem_2", "mem_3", "mem_4"],
            key_envelopes={f"mem_{i}": dummy_envelope(str(i)) for i in range(1, 5)},
            creator_payload=dummy_payload("1"),
        )

        invite = self.store.create_invite(users[0], dorm_id, ttl_minutes=15)
        token = invite["inviteToken"]

        # 陌生人 6 申请，预览可见脱敏名单
        preview = self.store.preview_invite(dorm_id, token)
        self.assertEqual(preview["memberCount"], 4)
        self.assertEqual(preview["requiredApprovals"], 3)
        self.store.apply_invite(users[5], dorm_id, token)
        u1_view = self.store.get_my_state(users[0])
        req_stranger = u1_view["dorm"]["pendingJoinRequests"][0]["requestId"]

        # 1 人同意后，另 1 人点“不认识”一票否决
        self.store.vote_join_request(users[0], dorm_id, req_stranger, "APPROVE", 1, dummy_envelope("6_from_1"))
        self.store.vote_join_request(users[1], dorm_id, req_stranger, "REJECT", None, None)
        u6_view = self.store.get_my_state(users[5])
        self.assertEqual(u6_view["status"], "NONE")
        self.assertIsNotNone(u6_view["recentRejected"])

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

    def test_leave_owner_transfer_kick_and_key_rotation(self) -> None:
        users = [self._register(i) for i in range(1, 5)]
        lobby = self.store.create_lobby(users[0], "测试寝室", max_members=12, ttl_minutes=1)
        dorm_id = lobby["dorm"]["dormId"]
        code = lobby["dorm"]["lobbyCode"]
        for u in users[1:]:
            self.store.join_lobby(u, code)
        self.store.seal_lobby(
            users[0],
            dorm_id,
            expected_member_ids=["mem_1", "mem_2", "mem_3", "mem_4"],
            key_envelopes={f"mem_{i}": dummy_envelope(str(i)) for i in range(1, 5)},
            creator_payload=dummy_payload("1"),
        )
        for i in range(2, 5):
            self.store.upsert_payload(users[i - 1], dorm_id, 1, dummy_payload(str(i)), is_manual_update=False)

        # 室长 u1 主动退出 -> 权限移交给 u2，标记需要密钥轮换，清除 u1 密文
        left_state = self.store.leave_dorm(users[0], dorm_id)
        self.assertEqual(left_state["status"], "NONE")
        u2_state = self.store.get_my_state(users[1])
        self.assertEqual(u2_state["dorm"]["ownerMemberId"], "mem_2")
        self.assertTrue(u2_state["dorm"]["needsKeyRotation"])
        self.assertEqual([m["memberId"] for m in u2_state["dorm"]["members"]], ["mem_2", "mem_3", "mem_4"])

        # u2 轮换密钥至 v2（仅允许重传本人密文，不能代写其他室友密文）
        rotated = self.store.rotate_room_key(
            users[1],
            dorm_id,
            expected_key_version=1,
            expected_member_ids=["mem_2", "mem_3", "mem_4"],
            key_envelopes={
                "mem_2": dummy_envelope("2_v2"),
                "mem_3": dummy_envelope("3_v2"),
                "mem_4": dummy_envelope("4_v2"),
            },
            reencrypted_payloads={
                "mem_2": dummy_payload("2_v2"),
            },
        )
        self.assertEqual(rotated["dorm"]["keyVersion"], 2)
        self.assertFalse(rotated["dorm"]["needsKeyRotation"])

        # 剩余 3 人中，u2 发起移出 u4（可投票者为 u2、u3 共 2 人，需 2 票同意）
        kicked_pending = self.store.create_kick_proposal(users[1], dorm_id, "mem_4", reason="换寝室")
        prop_id = kicked_pending["dorm"]["pendingKickProposals"][0]["proposalId"]
        self.assertEqual(kicked_pending["dorm"]["pendingKickProposals"][0]["requiredApprovals"], 2)
        # 目标 u4 不可投票
        with self.assertRaises(dorm_server.ApiError):
            self.store.vote_kick_proposal(users[3], dorm_id, prop_id, "REJECT")
        # u3 同意 -> u4 被移出且触发密钥轮换标记
        after_kick = self.store.vote_kick_proposal(users[2], dorm_id, prop_id, "APPROVE")
        self.assertEqual([m["memberId"] for m in after_kick["dorm"]["members"]], ["mem_2", "mem_3"])
        self.assertTrue(after_kick["dorm"]["needsKeyRotation"])
        self.assertEqual(self.store.get_my_state(users[3])["status"], "NONE")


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
        )
        self.port = self.httpd.server_address[1]
        self._thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self._thread.start()

    def tearDown(self) -> None:
        self.httpd.shutdown()
        self.httpd.server_close()
        self.store.close()
        self._tmpdir.cleanup()

    def _request(
        self,
        method: str,
        path: str,
        body: dict | None = None,
        headers: dict[str, str] | None = None,
    ) -> tuple[int, dict]:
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
                return resp.status, json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as err:
            return err.code, json.loads(err.read().decode("utf-8"))

    def test_auth_and_lobby_code_bruteforce_protection(self) -> None:
        status, health = self._request("GET", "/health", headers={"X-App-Token": ""})
        self.assertEqual(status, 200)
        self.assertTrue(health["ok"])

        status, err = self._request("GET", "/v1/me/state", headers={"X-App-Token": "wrong"})
        self.assertEqual(status, 401)
        self.assertEqual(err["error"], "INVALID_APP_TOKEN")

        h = {"X-Member-Id": "m1", "X-Member-Secret": "secret_member_token_001"}
        valid_pk = make_p256_public_key_b64(101)
        # 连续 3 次无效建寝码触发 429 限流
        for _ in range(3):
            code, body = self._request(
                "POST",
                "/v1/dorms/lobbies/join",
                body={
                    "lobbyCode": "999999",
                    "displayName": "测试",
                    "maskedPhone": "138****0001",
                    "publicKeyB64": valid_pk,
                },
                headers=h,
            )
            self.assertEqual(code, 404)
        code, body = self._request(
            "POST",
            "/v1/dorms/lobbies/join",
            body={
                "lobbyCode": "999999",
                "displayName": "测试",
                "maskedPhone": "138****0001",
                "publicKeyB64": valid_pk,
            },
            headers=h,
        )
        self.assertEqual(code, 429)
        self.assertEqual(body["error"], "CODE_RATE_LIMITED")


if __name__ == "__main__":
    unittest.main(verbosity=2)
