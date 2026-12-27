#!/usr/bin/env python3
"""StarSign 寝室同步 v2 服务端全量单测与回归测试。"""

from __future__ import annotations

import base64
import hashlib
import hmac
import http.client
import json
import secrets
import tempfile
import threading
import unittest
from pathlib import Path
from typing import Any

from dorm_security import now_ms
from dorm_server import DormHttpServer
from dorm_store import DormStore


def make_phone_hash(room_key: bytes, dorm_id: str, phone: str) -> str:
    msg = f"starsign-dorm-phone:v2:{dorm_id}:{phone.strip()}".encode("utf-8")
    return hmac.new(room_key, msg, hashlib.sha256).hexdigest()


def make_encrypted_account(
    room_key: bytes,
    dorm_id: str,
    phone: str,
    display_name: str,
    *,
    has_face_photos: bool = False,
    tag_byte: int = 1,
) -> dict[str, Any]:
    masked = f"{phone[:3]}****{phone[-4:]}"
    iv = bytes([tag_byte % 256]) * 12
    ciphertext = bytes([(tag_byte + 1) % 256]) * 48
    return {
        "phoneHash": make_phone_hash(room_key, dorm_id, phone),
        "displayName": display_name,
        "maskedPhone": masked,
        "hasFacePhotos": has_face_photos,
        "ivB64": base64.b64encode(iv).decode("ascii"),
        "ciphertextB64": base64.b64encode(ciphertext).decode("ascii"),
    }


class DormServerV2Test(unittest.TestCase):
    def setUp(self) -> None:
        temp_root = Path(__file__).resolve().parents[2] / ".temp"
        temp_root.mkdir(parents=True, exist_ok=True)
        self._tmp = tempfile.TemporaryDirectory(dir=temp_root)
        self.db_path = Path(self._tmp.name) / "dorm_v2.sqlite3"
        self.app_token = "test-app-token-v2-secret"
        self.store = DormStore(self.db_path, max_total_dorms=50, max_pending_per_dorm=20)
        self.server = DormHttpServer(
            ("127.0.0.1", 0),
            self.store,
            self.app_token,
            rate_limit_per_min=500,
            code_fail_limit_per_min=6,
            dorm_create_limit_per_min=50,
            register_limit_per_min=50,
            trusted_proxies="127.0.0.1",
        )
        self.port = self.server.server_port
        self._thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self._thread.start()

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self._thread.join(timeout=3)
        self.store.close()
        self._tmp.cleanup()

    def request(
        self,
        method: str,
        path: str,
        *,
        body: dict[str, Any] | None = None,
        member: tuple[str, str] | None = None,
        app_token: str | None = ...,  # type: ignore[assignment]
        extra_headers: dict[str, str] | None = None,
    ) -> tuple[int, dict[str, Any] | None, dict[str, str]]:
        headers: dict[str, str] = {}
        if app_token is ...:
            headers["X-App-Token"] = self.app_token
        elif app_token is not None:
            headers["X-App-Token"] = app_token
        if member is not None:
            headers["X-Member-Id"] = member[0]
            headers["X-Member-Secret"] = member[1]
        if extra_headers:
            headers.update(extra_headers)

        raw_body: bytes | None = None
        if body is not None:
            raw_body = json.dumps(body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"

        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        try:
            conn.request(method, path, body=raw_body, headers=headers)
            resp = conn.getresponse()
            raw = resp.read()
            resp_headers = {k.lower(): v for k, v in resp.getheaders()}
            parsed = json.loads(raw.decode("utf-8")) if raw else None
            return resp.status, parsed, resp_headers
        finally:
            conn.close()

    def new_member(self, prefix: str = "mem") -> tuple[str, str]:
        return f"{prefix}_{secrets.token_hex(8)}", secrets.token_urlsafe(24)

    def create_sample_dorm(
        self,
        owner: tuple[str, str],
        *,
        dorm_name: str = "302寝室",
        max_members: int = 6,
        owner_phone: str = "13800000001",
        owner_name: str = "群主张三",
        pre_imports: list[tuple[str, str]] | None = None,
    ) -> tuple[str, bytes, dict[str, Any]]:
        dorm_id = f"dorm_{secrets.token_hex(10)}"
        room_key = secrets.token_bytes(32)
        pre_list = [
            make_encrypted_account(room_key, dorm_id, phone, name, tag_byte=i + 2)
            for i, (phone, name) in enumerate(pre_imports or [])
        ]
        status, data, _ = self.request(
            "POST",
            "/v2/dorms",
            member=owner,
            body={
                "dormId": dorm_id,
                "dormName": dorm_name,
                "maxMembers": max_members,
                "displayName": owner_name,
                "maskedPhone": f"{owner_phone[:3]}****{owner_phone[-4:]}",
                "selfAccount": make_encrypted_account(
                    room_key, dorm_id, owner_phone, owner_name, has_face_photos=True, tag_byte=1
                ),
                "preImportAccounts": pre_list,
            },
        )
        self.assertEqual(status, 200, data)
        assert data is not None
        return dorm_id, room_key, data

    # ====================== 1. 健康检查与 /v1 410 拦截 ======================

    def test_health_and_v1_gone_and_method_not_allowed(self) -> None:
        status, data, _ = self.request("GET", "/health", app_token=None)
        self.assertEqual(status, 200)
        assert data is not None
        self.assertTrue(data["ok"])
        self.assertEqual(data["protocolVersion"], 2)

        for method, path in [
            ("GET", "/v1/me/state"),
            ("POST", "/v1/dorms/lobbies"),
            ("POST", "/v1/dorms/invites/preview"),
        ]:
            status, data, _ = self.request(method, path)
            self.assertEqual(status, 410, (method, path, data))
            assert data is not None
            self.assertEqual(data["error"], "UPGRADE_REQUIRED")

        status, data, headers = self.request("OPTIONS", "/v2/me/state")
        self.assertEqual(status, 405)
        self.assertIn("PATCH", headers.get("allow", ""))

        # 无效 AppToken 拦截
        status, data, _ = self.request("GET", "/v2/me/state", app_token="wrong-token")
        self.assertEqual(status, 401)
        assert data is not None
        self.assertEqual(data["error"], "INVALID_APP_TOKEN")

    # ====================== 2. 身份注册、建寝与一步直进 + 盲哈希认领 ======================

    def test_create_dorm_with_preimports_and_direct_join_claim_when_slots_full(self) -> None:
        owner = self.new_member("owner")
        mate_a = self.new_member("mateA")
        mate_b = self.new_member("mateB")

        # 2 人寝室：群主 + 1 位预导入室友 => activeAccountCount == 2 == maxMembers
        dorm_id, room_key, state = self.create_sample_dorm(
            owner,
            max_members=2,
            owner_phone="13800000001",
            pre_imports=[("13800000002", "室友李四")],
        )
        self.assertEqual(state["status"], "ACTIVE")
        self.assertEqual(state["dorm"]["myRole"], "OWNER")
        self.assertEqual(state["dorm"]["memberCount"], 1)
        self.assertEqual(state["dorm"]["activeAccountCount"], 2)

        # 生成免审批邀请码
        status, inv_res, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/invites",
            member=owner,
            body={"ttlMinutes": 60, "maxUses": 3, "requiresApproval": False},
        )
        self.assertEqual(status, 200, inv_res)
        assert inv_res is not None
        invite_code = inv_res["inviteCode"]
        self.assertFalse(inv_res["invite"]["requiresApproval"])

        # 预览邀请：活跃账号已满但成员未满，canClaimOnly=True, isFull=False
        status, preview, _ = self.request(
            "POST",
            "/v2/dorms/invites/preview",
            body={"dormId": dorm_id, "inviteCode": invite_code},
        )
        self.assertEqual(status, 200, preview)
        assert preview is not None
        self.assertFalse(preview["isFull"])
        self.assertTrue(preview["canClaimOnly"])
        self.assertFalse(preview["requiresApproval"])

        # 非预导入的第三人尝试加入 -> 因活跃账号池已满被拒绝
        status, err, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=mate_b,
            body={
                "dormId": dorm_id,
                "inviteCode": invite_code,
                "displayName": "路人王五",
                "maskedPhone": "138****0003",
                "account": make_encrypted_account(room_key, dorm_id, "13800000003", "路人王五", tag_byte=9),
            },
        )
        self.assertEqual(status, 409, err)
        assert err is not None
        self.assertEqual(err["error"], "DORM_FULL")

        # 预导入室友李四本人扫码加入 -> 一步直进 + 自动凭 phoneHash 认领原 PREIMPORTED 槽位！
        status, joined, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=mate_a,
            body={
                "dormId": dorm_id,
                "inviteCode": invite_code,
                "displayName": "室友李四本人",
                "maskedPhone": "138****0002",
                "account": make_encrypted_account(
                    room_key, dorm_id, "13800000002", "室友李四本人", has_face_photos=True, tag_byte=12
                ),
            },
        )
        self.assertEqual(status, 200, joined)
        assert joined is not None
        self.assertEqual(joined["status"], "ACTIVE")
        self.assertEqual(joined["dorm"]["myRole"], "MEMBER")
        self.assertEqual(joined["dorm"]["memberCount"], 2)
        self.assertEqual(joined["dorm"]["activeAccountCount"], 2)
        claimed_acc = next(a for a in joined["accounts"] if a["ownerMemberId"] == mate_a[0])
        self.assertEqual(claimed_acc["sourceType"], "SELF")
        self.assertEqual(claimed_acc["payloadVersion"], 2)
        self.assertTrue(claimed_acc["hasFacePhotos"])
        # 普通成员不可见 activeInvite
        self.assertIsNone(joined["activeInvite"])

    # ====================== 3. 审批制入群：单事务直通 + 密文清空 + 拒绝/取消通知 ======================

    def test_approval_join_approve_reject_and_cancel(self) -> None:
        owner = self.new_member("owner")
        app_ok = self.new_member("appOk")
        app_rej = self.new_member("appRej")
        app_cancel = self.new_member("appCan")
        dorm_id, room_key, _ = self.create_sample_dorm(owner, max_members=6)

        status, inv_res, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/invites",
            member=owner,
            body={"ttlMinutes": 120, "maxUses": 5, "requiresApproval": True},
        )
        self.assertEqual(status, 200)
        assert inv_res is not None
        invite_code = inv_res["inviteCode"]

        # 三位申请人提交入群申请（均携带密文）
        req_ids: dict[str, str] = {}
        for key, member, phone, name in [
            ("ok", app_ok, "13900000001", "室友甲"),
            ("rej", app_rej, "13900000002", "陌生乙"),
            ("can", app_cancel, "13900000003", "手滑丙"),
        ]:
            status, res, _ = self.request(
                "POST",
                "/v2/dorms/invites/join",
                member=member,
                body={
                    "dormId": dorm_id,
                    "inviteCode": invite_code,
                    "displayName": name,
                    "maskedPhone": f"{phone[:3]}****{phone[-4:]}",
                    "account": make_encrypted_account(room_key, dorm_id, phone, name, tag_byte=20),
                },
            )
            self.assertEqual(status, 200, res)
            assert res is not None
            self.assertEqual(res["status"], "PENDING")
            req_ids[key] = res["pendingRequest"]["requestId"]

        # 丙主动取消申请
        status, res, _ = self.request("POST", f"/v2/dorms/requests/{req_ids['can']}/cancel", member=app_cancel)
        self.assertEqual(status, 200)
        assert res is not None
        self.assertEqual(res["status"], "NONE")

        # 群主拉取状态应看到甲与乙两条待审申请（不返回密文字段）
        status, owner_state, _ = self.request("GET", "/v2/me/state", member=owner)
        self.assertEqual(status, 200)
        assert owner_state is not None
        self.assertEqual(len(owner_state["pendingJoinRequests"]), 2)
        self.assertNotIn("ciphertextB64", owner_state["pendingJoinRequests"][0])

        # 群主同意甲 -> 无需甲二次上线，甲立刻成为 ACTIVE 成员且账号已入池
        status, after_approve, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/requests/{req_ids['ok']}/decide",
            member=owner,
            body={"decision": "APPROVE"},
        )
        self.assertEqual(status, 200, after_approve)
        assert after_approve is not None
        self.assertEqual(after_approve["dorm"]["memberCount"], 2)
        self.assertEqual(after_approve["dorm"]["activeAccountCount"], 2)

        # 甲拉取状态直接 ACTIVE
        status, ok_state, _ = self.request("GET", "/v2/me/state", member=app_ok)
        self.assertEqual(status, 200)
        assert ok_state is not None
        self.assertEqual(ok_state["status"], "ACTIVE")

        # 群主拒绝乙
        status, _, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/requests/{req_ids['rej']}/decide",
            member=owner,
            body={"decision": "REJECT"},
        )
        self.assertEqual(status, 200)

        # 乙首次拉取收到一次性 JOIN_REJECTED 通知，第二次拉取通知已消费
        status, rej_state_1, _ = self.request("GET", "/v2/me/state", member=app_rej)
        self.assertEqual(status, 200)
        assert rej_state_1 is not None
        self.assertEqual(rej_state_1["status"], "NONE")
        self.assertEqual(rej_state_1["recentNotice"]["type"], "JOIN_REJECTED")

        status, rej_state_2, _ = self.request("GET", "/v2/me/state", member=app_rej)
        self.assertEqual(status, 200)
        assert rej_state_2 is not None
        self.assertIsNone(rej_state_2["recentNotice"])

        # 校验数据库：所有已完结 join_requests 密文均已立即清空
        with self.store._tx() as conn:
            rows = conn.execute("SELECT status, iv_b64, ciphertext_b64 FROM join_requests").fetchall()
            self.assertEqual(len(rows), 3)
            for row in rows:
                self.assertIn(row["status"], {"APPROVED", "REJECTED", "CANCELLED"})
                self.assertEqual(row["iv_b64"], "")
                self.assertEqual(row["ciphertext_b64"], "")

    # ====================== 4. 成员推荐导入、群主预导入/删除、本人更新 ======================

    def test_preimport_nominations_self_update_and_delete_unclaimed(self) -> None:
        owner = self.new_member("owner")
        mate = self.new_member("mate")
        dorm_id, room_key, _ = self.create_sample_dorm(owner, max_members=6)

        status, inv, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={})
        self.assertEqual(status, 200)
        assert inv is not None
        invite_code = inv["inviteCode"]

        # 室友加入
        status, _, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=mate,
            body={
                "dormId": dorm_id,
                "inviteCode": invite_code,
                "account": make_encrypted_account(room_key, dorm_id, "13700000002", "室友B", tag_byte=2),
            },
        )
        self.assertEqual(status, 200)

        # 群主调用推荐接口被引导至预导入
        status, err, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/nominations",
            member=owner,
            body=make_encrypted_account(room_key, dorm_id, "13700000003", "室友C", tag_byte=3),
        )
        self.assertEqual(status, 400)
        assert err is not None
        self.assertEqual(err["error"], "OWNER_USE_PREIMPORT")

        # 室友推荐 C、D 两位本地室友
        status, nom_res, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/nominations",
            member=mate,
            body={
                "accounts": [
                    make_encrypted_account(room_key, dorm_id, "13700000003", "室友C", tag_byte=3),
                    make_encrypted_account(room_key, dorm_id, "13700000004", "室友D", tag_byte=4),
                ]
            },
        )
        self.assertEqual(status, 200, nom_res)
        assert nom_res is not None
        self.assertEqual(nom_res["submittedCount"], 2)
        # 室友可见自己提交的待审推荐
        self.assertEqual(len(nom_res["state"]["pendingNominations"]), 2)

        # 群主同意 C、拒绝 D
        status, owner_state, _ = self.request("GET", "/v2/me/state", member=owner)
        assert owner_state is not None
        noms = {n["displayName"]: n["accountId"] for n in owner_state["pendingNominations"]}
        status, approved_state, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/nominations/{noms['室友C']}/decide",
            member=owner,
            body={"decision": "APPROVE"},
        )
        self.assertEqual(status, 200, approved_state)
        status, rejected_state, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/nominations/{noms['室友D']}/decide",
            member=owner,
            body={"decision": "REJECT"},
        )
        self.assertEqual(status, 200, rejected_state)
        assert rejected_state is not None
        self.assertEqual(rejected_state["dorm"]["activeAccountCount"], 3)

        # 群主批量预导入：同时提交 B(已SELF应跳过)、C(已托管应刷新) 和 E(新增)
        status, pre_res, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/accounts/preimport",
            member=owner,
            body={
                "accounts": [
                    make_encrypted_account(room_key, dorm_id, "13700000002", "冒充B", tag_byte=30),
                    make_encrypted_account(room_key, dorm_id, "13700000003", "室友C新版", tag_byte=31),
                    make_encrypted_account(room_key, dorm_id, "13700000005", "室友E", tag_byte=32),
                ]
            },
        )
        self.assertEqual(status, 200, pre_res)
        assert pre_res is not None
        self.assertEqual(pre_res["importedCount"], 1)
        self.assertEqual(pre_res["updatedCount"], 1)
        self.assertEqual(pre_res["skippedCount"], 1)

        # 室友 B 静默更新本人账号密文（PUT /v2/dorms/{id}/accounts/self）
        status, self_up, _ = self.request(
            "PUT",
            f"/v2/dorms/{dorm_id}/accounts/self",
            member=mate,
            body=make_encrypted_account(room_key, dorm_id, "13700000002", "室友B改密", has_face_photos=True, tag_byte=40),
        )
        self.assertEqual(status, 200, self_up)
        assert self_up is not None
        b_acc = next(a for a in self_up["accounts"] if a["ownerMemberId"] == mate[0])
        self.assertEqual(b_acc["payloadVersion"], 2)
        self.assertTrue(b_acc["hasFacePhotos"])

        # 群主不能直接删除已认领的 SELF 账号，只能删除未认领托管账号
        status, err, _ = self.request("DELETE", f"/v2/dorms/{dorm_id}/accounts/{b_acc['accountId']}", member=owner)
        self.assertEqual(status, 400)
        assert err is not None
        self.assertEqual(err["error"], "CANNOT_DELETE_MEMBER_ACCOUNT")

        e_acc = next(a for a in self_up["accounts"] if a["displayName"] == "室友E")
        status, after_del, _ = self.request(
            "DELETE", f"/v2/dorms/{dorm_id}/accounts/{e_acc['accountId']}", member=owner
        )
        self.assertEqual(status, 200)
        assert after_del is not None
        self.assertFalse(any(a["accountId"] == e_acc["accountId"] for a in after_del["accounts"]))

    # ====================== 5. 越权矩阵、设置修改、转让、踢人、退群顺延与解散 ======================

    def test_owner_permissions_transfer_kick_leave_and_dissolve(self) -> None:
        owner = self.new_member("owner")
        mate1 = self.new_member("mate1")
        mate2 = self.new_member("mate2")
        outsider = self.new_member("out")
        dorm_id, room_key, _ = self.create_sample_dorm(owner, max_members=4)

        status, inv, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={"maxUses": 4})
        assert inv is not None
        code = inv["inviteCode"]

        for member, phone, name in [(mate1, "13600000001", "早进一号"), (mate2, "13600000002", "晚进二号")]:
            status, _, _ = self.request(
                "POST",
                "/v2/dorms/invites/join",
                member=member,
                body={
                    "dormId": dorm_id,
                    "inviteCode": code,
                    "account": make_encrypted_account(room_key, dorm_id, phone, name, tag_byte=5),
                },
            )
            self.assertEqual(status, 200)

        # 普通成员越权调用群主接口一律 403 OWNER_REQUIRED
        owner_only_calls = [
            ("PATCH", f"/v2/dorms/{dorm_id}/settings", {"dormName": "篡改名"}),
            ("POST", f"/v2/dorms/{dorm_id}/invites", {}),
            ("DELETE", f"/v2/dorms/{dorm_id}/invites/{inv['invite']['inviteId']}", None),
            ("POST", f"/v2/dorms/{dorm_id}/transfer-owner", {"targetMemberId": mate2[0]}),
            ("POST", f"/v2/dorms/{dorm_id}/members/{mate2[0]}/kick", {}),
            ("DELETE", f"/v2/dorms/{dorm_id}", None),
            (
                "POST",
                f"/v2/dorms/{dorm_id}/accounts/preimport",
                {"accounts": [make_encrypted_account(room_key, dorm_id, "13600000099", "越权导入", tag_byte=9)]},
            ),
        ]
        for method, path, payload in owner_only_calls:
            status, err, _ = self.request(method, path, member=mate1, body=payload)
            self.assertEqual(status, 403, (method, path, err))
            assert err is not None
            self.assertEqual(err["error"], "OWNER_REQUIRED")

        # 注册外部用户，跨寝访问一律 403 NOT_A_MEMBER
        status, _, _ = self.request(
            "POST",
            "/v2/identities/register",
            member=outsider,
            body={"displayName": "局外人", "maskedPhone": "135****0000"},
        )
        self.assertEqual(status, 200)
        status, err, _ = self.request("POST", f"/v2/dorms/{dorm_id}/leave", member=outsider)
        self.assertEqual(status, 403)
        assert err is not None
        self.assertEqual(err["error"], "NOT_A_MEMBER")

        # 群主锁定寝室自动作废邀请，解锁后可再生成
        status, locked, _ = self.request(
            "PATCH",
            f"/v2/dorms/{dorm_id}/settings",
            member=owner,
            body={"dormName": "302旗舰寝", "isLocked": True, "maxMembers": 5},
        )
        self.assertEqual(status, 200)
        assert locked is not None
        self.assertTrue(locked["dorm"]["isLocked"])
        self.assertIsNone(locked["activeInvite"])
        self.assertEqual(locked["dorm"]["dormName"], "302旗舰寝")

        # 群主移出晚进二号 -> 二号立刻失去访问权且账号被删
        status, after_kick, _ = self.request("POST", f"/v2/dorms/{dorm_id}/members/{mate2[0]}/kick", member=owner)
        self.assertEqual(status, 200)
        assert after_kick is not None
        self.assertEqual(after_kick["dorm"]["memberCount"], 2)
        status, mate2_state, _ = self.request("GET", "/v2/me/state", member=mate2)
        self.assertEqual(status, 200)
        assert mate2_state is not None
        self.assertEqual(mate2_state["status"], "NONE")

        # 原群主主动退寝 -> 自动顺延给最早入群成员 mate1
        status, left_state, _ = self.request("POST", f"/v2/dorms/{dorm_id}/leave", member=owner)
        self.assertEqual(status, 200)
        assert left_state is not None
        self.assertEqual(left_state["status"], "NONE")

        status, mate1_state, _ = self.request("GET", "/v2/me/state", member=mate1)
        self.assertEqual(status, 200)
        assert mate1_state is not None
        self.assertEqual(mate1_state["dorm"]["myRole"], "OWNER")
        self.assertEqual(mate1_state["dorm"]["ownerMemberId"], mate1[0])

        # 新群主直接解散寝室
        status, dissolved, _ = self.request("DELETE", f"/v2/dorms/{dorm_id}", member=mate1)
        self.assertEqual(status, 200)
        assert dissolved is not None
        self.assertEqual(dissolved["status"], "NONE")

    def test_transfer_owner_and_last_member_leave_auto_dissolves(self) -> None:
        owner = self.new_member("owner")
        mate = self.new_member("mate")
        dorm_id, room_key, _ = self.create_sample_dorm(owner)

        _, inv, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={})
        assert inv is not None
        self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=mate,
            body={
                "dormId": dorm_id,
                "inviteCode": inv["inviteCode"],
                "account": make_encrypted_account(room_key, dorm_id, "13400000001", "室友", tag_byte=1),
            },
        )

        # 群主转让给 mate
        status, res, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/transfer-owner",
            member=owner,
            body={"targetMemberId": mate[0]},
        )
        self.assertEqual(status, 200)
        assert res is not None
        self.assertEqual(res["dorm"]["myRole"], "MEMBER")
        self.assertEqual(res["dorm"]["ownerMemberId"], mate[0])

        # 二人依次退群，最后一人退出后寝室自动解散
        self.request("POST", f"/v2/dorms/{dorm_id}/leave", member=owner)
        self.request("POST", f"/v2/dorms/{dorm_id}/leave", member=mate)
        with self.store._tx() as conn:
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM dorms WHERE dorm_id = ?", (dorm_id,)).fetchone()[0], 0)

    # ====================== 6. ifEpoch 304 条件短路 ======================

    def test_if_epoch_304_shortcut_and_invalidation(self) -> None:
        owner = self.new_member("owner")
        dorm_id, room_key, state = self.create_sample_dorm(owner)
        epoch = state["dorm"]["membershipEpoch"]

        # epoch 一致 -> 304 Not Modified（无 body）
        status, data, headers = self.request(
            "GET",
            f"/v2/me/state?ifEpoch={epoch}&ifDormId={dorm_id}",
            member=owner,
        )
        self.assertEqual(status, 304)
        self.assertIsNone(data)
        self.assertEqual(headers.get("x-dorm-epoch"), str(epoch))

        # 任何变更（更新账号）后 epoch 递增 -> 原 epoch 返回 200 全量
        status, updated, _ = self.request(
            "PUT",
            f"/v2/dorms/{dorm_id}/accounts/self",
            member=owner,
            body=make_encrypted_account(room_key, dorm_id, "13800000001", "群主更新", tag_byte=77),
        )
        self.assertEqual(status, 200)
        assert updated is not None
        new_epoch = updated["dorm"]["membershipEpoch"]
        self.assertGreater(new_epoch, epoch)

        status, full, _ = self.request("GET", f"/v2/me/state?ifEpoch={epoch}", member=owner)
        self.assertEqual(status, 200)
        assert full is not None
        self.assertEqual(full["dorm"]["membershipEpoch"], new_epoch)

    # ====================== 7. 全局配额、畸形输入与限流 ======================

    def test_global_quota_malformed_inputs_and_code_fail_rate_limit(self) -> None:
        # 全局配额上限 1 个寝室
        self.store.max_total_dorms = 1
        owner1 = self.new_member("q1")
        owner2 = self.new_member("q2")
        self.create_sample_dorm(owner1)

        dorm2_id = f"dorm_{secrets.token_hex(10)}"
        rk = secrets.token_bytes(32)
        status, err, _ = self.request(
            "POST",
            "/v2/dorms",
            member=owner2,
            body={
                "dormId": dorm2_id,
                "dormName": "超额寝室",
                "selfAccount": make_encrypted_account(rk, dorm2_id, "13911112222", "超额人"),
            },
        )
        self.assertEqual(status, 503)
        assert err is not None
        self.assertEqual(err["error"], "DORM_QUOTA_EXCEEDED")

        # 畸形密文 / 非法 IV / 非法 phoneHash / 非法人数上限
        self.store.max_total_dorms = 10
        bad_acc = make_encrypted_account(rk, dorm2_id, "13911112222", "坏数据")
        bad_acc["ivB64"] = base64.b64encode(b"short").decode("ascii")
        status, err, _ = self.request(
            "POST",
            "/v2/dorms",
            member=owner2,
            body={"dormId": dorm2_id, "dormName": "测试", "selfAccount": bad_acc},
        )
        self.assertEqual(status, 400)

        bad_hash_acc = make_encrypted_account(rk, dorm2_id, "13911112222", "坏哈希")
        bad_hash_acc["phoneHash"] = "not-a-hex-hash"
        status, err, _ = self.request(
            "POST",
            "/v2/dorms",
            member=owner2,
            body={"dormId": dorm2_id, "dormName": "测试", "selfAccount": bad_hash_acc},
        )
        self.assertEqual(status, 400)

        # 邀请码错误暴破限流（通过 X-Forwarded-For 隔离测试 IP）
        fake_ip = {"X-Forwarded-For": "203.0.113.42"}
        for _ in range(6):
            status, _, _ = self.request(
                "POST",
                "/v2/dorms/invites/preview",
                body={"dormId": dorm2_id, "inviteCode": "not_valid_invite_code_123456"},
                extra_headers=fake_ip,
            )
            self.assertEqual(status, 404)
        status, err, _ = self.request(
            "POST",
            "/v2/dorms/invites/preview",
            body={"dormId": dorm2_id, "inviteCode": "not_valid_invite_code_123456"},
            extra_headers=fake_ip,
        )
        self.assertEqual(status, 429)
        assert err is not None
        self.assertEqual(err["error"], "CODE_RATE_LIMITED")

    def test_expired_join_request_wipes_ciphertext_and_notifies(self) -> None:
        owner = self.new_member("owner")
        applicant = self.new_member("expApp")
        dorm_id, room_key, _ = self.create_sample_dorm(owner)

        _, inv, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/invites",
            member=owner,
            body={"requiresApproval": True},
        )
        assert inv is not None
        status, res, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=applicant,
            body={
                "dormId": dorm_id,
                "inviteCode": inv["inviteCode"],
                "account": make_encrypted_account(room_key, dorm_id, "13300001111", "过期申请人"),
            },
        )
        self.assertEqual(status, 200)
        assert res is not None
        req_id = res["pendingRequest"]["requestId"]

        # 人工将申请时间置为已过期
        with self.store._tx() as conn:
            conn.execute(
                "UPDATE join_requests SET expires_at_ms = ? WHERE request_id = ?",
                (now_ms() - 1000, req_id),
            )

        status, state_after, _ = self.request("GET", "/v2/me/state", member=applicant)
        self.assertEqual(status, 200)
        assert state_after is not None
        self.assertEqual(state_after["status"], "NONE")
        self.assertEqual(state_after["recentNotice"]["type"], "JOIN_EXPIRED")

        with self.store._tx() as conn:
            row = conn.execute("SELECT status, iv_b64, ciphertext_b64 FROM join_requests WHERE request_id = ?", (req_id,)).fetchone()
            self.assertEqual(row["status"], "EXPIRED")
            self.assertEqual(row["iv_b64"], "")
            self.assertEqual(row["ciphertext_b64"], "")

    # ====================== 8. Review 回归：越权防护、自动撤码、审批边界、v1 库守卫与反代安全 ======================

    def test_member_cannot_hijack_unclaimed_account_via_self_update(self) -> None:
        owner = self.new_member("owner")
        mate = self.new_member("mate")
        dorm_id, room_key, _ = self.create_sample_dorm(
            owner,
            max_members=4,
            pre_imports=[("13700008888", "未认领室友")],
        )
        _, inv, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={"maxUses": 3})
        assert inv is not None
        status, joined, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=mate,
            body={
                "dormId": dorm_id,
                "inviteCode": inv["inviteCode"],
                "account": make_encrypted_account(room_key, dorm_id, "13700001111", "普通成员"),
            },
        )
        self.assertEqual(status, 200, joined)
        assert joined is not None
        unclaimed = next(a for a in joined["accounts"] if a["ownerMemberId"] is None)

        # 普通成员尝试用未认领账号的 phoneHash 覆盖/劫持托管槽位，必须被 409 CLAIM_NOT_ALLOWED 拦截
        hijack_payload = make_encrypted_account(room_key, dorm_id, "13700008888", "劫持尝试", tag_byte=99)
        hijack_payload["phoneHash"] = unclaimed["phoneHash"]
        status, err, _ = self.request(
            "PUT",
            f"/v2/dorms/{dorm_id}/accounts/self",
            member=mate,
            body=hijack_payload,
        )
        self.assertEqual(status, 409, err)
        assert err is not None
        self.assertEqual(err["error"], "CLAIM_NOT_ALLOWED")

        # 验证未认领托管账号与成员本人账号均完好无损
        status, state_after, _ = self.request("GET", "/v2/me/state", member=owner)
        self.assertEqual(status, 200)
        assert state_after is not None
        still_unclaimed = next(a for a in state_after["accounts"] if a["accountId"] == unclaimed["accountId"])
        self.assertIsNone(still_unclaimed["ownerMemberId"])
        self.assertEqual(still_unclaimed["displayName"], "未认领室友")
        self.assertTrue(any(a["ownerMemberId"] == mate[0] for a in state_after["accounts"]))

    def test_kick_transfer_and_owner_leave_revoke_active_invites(self) -> None:
        owner = self.new_member("owner")
        mate1 = self.new_member("mate1")
        mate2 = self.new_member("mate2")
        dorm_id, room_key, _ = self.create_sample_dorm(owner, max_members=5)

        _, inv1, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={"maxUses": 5})
        assert inv1 is not None
        code1 = inv1["inviteCode"]
        for m, phone, name in [(mate1, "13611110001", "室友1"), (mate2, "13611110002", "室友2")]:
            st, _, _ = self.request(
                "POST",
                "/v2/dorms/invites/join",
                member=m,
                body={
                    "dormId": dorm_id,
                    "inviteCode": code1,
                    "account": make_encrypted_account(room_key, dorm_id, phone, name),
                },
            )
            self.assertEqual(st, 200)

        # 踢出 mate2 后，旧邀请码必须自动作废，被踢者无法直接重进
        st, kicked_state, _ = self.request("POST", f"/v2/dorms/{dorm_id}/members/{mate2[0]}/kick", member=owner)
        self.assertEqual(st, 200, kicked_state)
        assert kicked_state is not None
        self.assertIsNone(kicked_state["activeInvite"])
        st, err, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=mate2,
            body={
                "dormId": dorm_id,
                "inviteCode": code1,
                "account": make_encrypted_account(room_key, dorm_id, "13611110002", "试图重进"),
            },
        )
        self.assertEqual(st, 404, err)
        assert err is not None
        self.assertEqual(err["error"], "INVITE_INVALID")

        # 转让群主后，原群主创建的邀请码必须自动作废
        _, inv2, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={"maxUses": 3})
        assert inv2 is not None
        st, _, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/transfer-owner",
            member=owner,
            body={"targetMemberId": mate1[0]},
        )
        self.assertEqual(st, 200)
        st, err, _ = self.request(
            "POST",
            "/v2/dorms/invites/preview",
            body={"dormId": dorm_id, "inviteCode": inv2["inviteCode"]},
        )
        self.assertEqual(st, 404)

        # 新群主 mate1 创建邀请码后主动退群（顺延回 owner），该邀请码也必须自动作废
        _, inv3, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=mate1, body={"maxUses": 3})
        assert inv3 is not None
        st, _, _ = self.request("POST", f"/v2/dorms/{dorm_id}/leave", member=mate1)
        self.assertEqual(st, 200)
        st, _, _ = self.request(
            "POST",
            "/v2/dorms/invites/preview",
            body={"dormId": dorm_id, "inviteCode": inv3["inviteCode"]},
        )
        self.assertEqual(st, 404)

    def test_approval_respects_max_uses_lock_and_retry_spam_limit(self) -> None:
        owner = self.new_member("owner")
        app1 = self.new_member("app1")
        app2 = self.new_member("app2")
        spammer = self.new_member("spam")
        dorm_id, room_key, _ = self.create_sample_dorm(owner, max_members=6)

        _, inv, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/invites",
            member=owner,
            body={"requiresApproval": True, "maxUses": 1},
        )
        assert inv is not None
        code = inv["inviteCode"]

        # app1 与 app2 均通过 maxUses=1 的审批链接提交申请
        st1, r1, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=app1,
            body={
                "dormId": dorm_id,
                "inviteCode": code,
                "account": make_encrypted_account(room_key, dorm_id, "13500001001", "申请人1"),
            },
        )
        st2, r2, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=app2,
            body={
                "dormId": dorm_id,
                "inviteCode": code,
                "account": make_encrypted_account(room_key, dorm_id, "13500001002", "申请人2"),
            },
        )
        self.assertEqual(st1, 200)
        self.assertEqual(st2, 200)
        assert r1 is not None and r2 is not None
        req1 = r1["pendingRequest"]["requestId"]
        req2 = r2["pendingRequest"]["requestId"]

        # 锁定寝室期间不能批准待审申请
        st, _, _ = self.request("PATCH", f"/v2/dorms/{dorm_id}/settings", member=owner, body={"isLocked": True})
        self.assertEqual(st, 200)
        st, err, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/requests/{req1}/decide",
            member=owner,
            body={"decision": "APPROVE"},
        )
        self.assertEqual(st, 409)
        assert err is not None
        self.assertEqual(err["error"], "DORM_LOCKED")

        # 解锁后批准 req1 成功（消耗唯一 1 次名额），批准 req2 必须因 INVITE_EXHAUSTED 失败
        st, _, _ = self.request("PATCH", f"/v2/dorms/{dorm_id}/settings", member=owner, body={"isLocked": False})
        self.assertEqual(st, 200)
        st, _, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/requests/{req1}/decide",
            member=owner,
            body={"decision": "APPROVE"},
        )
        self.assertEqual(st, 200)
        st, err, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/requests/{req2}/decide",
            member=owner,
            body={"decision": "APPROVE"},
        )
        self.assertEqual(st, 409)
        assert err is not None
        self.assertEqual(err["error"], "INVITE_EXHAUSTED")

        # 验证 join + cancel 高频刷屏在窗口内第 4 次被 429 REQUEST_RATE_LIMITED 拦截
        _, inv_spam, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/invites",
            member=owner,
            body={"requiresApproval": True, "maxUses": 3},
        )
        assert inv_spam is not None
        for idx in range(3):
            st, r_sp, _ = self.request(
                "POST",
                "/v2/dorms/invites/join",
                member=spammer,
                body={
                    "dormId": dorm_id,
                    "inviteCode": inv_spam["inviteCode"],
                    "account": make_encrypted_account(room_key, dorm_id, "13500009999", "刷屏者", tag_byte=idx + 1),
                },
            )
            self.assertEqual(st, 200)
            assert r_sp is not None
            st_c, _, _ = self.request(
                "POST",
                f"/v2/dorms/requests/{r_sp['pendingRequest']['requestId']}/cancel",
                member=spammer,
            )
            self.assertEqual(st_c, 200)
        st_4, err_4, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=spammer,
            body={
                "dormId": dorm_id,
                "inviteCode": inv_spam["inviteCode"],
                "account": make_encrypted_account(room_key, dorm_id, "13500009999", "刷屏者", tag_byte=4),
            },
        )
        self.assertEqual(st_4, 429, err_4)
        assert err_4 is not None
        self.assertEqual(err_4["error"], "REQUEST_RATE_LIMITED")

    def test_cross_dorm_expired_pending_does_not_block_join_and_legacy_db_fails_closed(self) -> None:
        owner_a = self.new_member("ownA")
        owner_b = self.new_member("ownB")
        applicant = self.new_member("appX")
        dorm_a, rk_a, _ = self.create_sample_dorm(owner_a)
        dorm_b, rk_b, _ = self.create_sample_dorm(owner_b)

        _, inv_a, _ = self.request(
            "POST", f"/v2/dorms/{dorm_a}/invites", member=owner_a, body={"requiresApproval": True}
        )
        _, inv_b, _ = self.request(
            "POST", f"/v2/dorms/{dorm_b}/invites", member=owner_b, body={"requiresApproval": False}
        )
        assert inv_a is not None and inv_b is not None

        st, req_res, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=applicant,
            body={
                "dormId": dorm_a,
                "inviteCode": inv_a["inviteCode"],
                "account": make_encrypted_account(rk_a, dorm_a, "13400001234", "跨寝申请人"),
            },
        )
        self.assertEqual(st, 200)
        assert req_res is not None
        req_id = req_res["pendingRequest"]["requestId"]

        # 将寝室 A 的申请置为已过期，且跳过全局清理节流窗口，验证仍可直接加入寝室 B
        with self.store._tx() as conn:
            conn.execute("UPDATE join_requests SET expires_at_ms = ? WHERE request_id = ?", (now_ms() - 1000, req_id))
        self.store._last_cleanup_ms = now_ms()

        st_cancel, _, _ = self.request("POST", f"/v2/dorms/requests/{req_id}/cancel", member=applicant)
        self.assertEqual(st_cancel, 404)

        st_join_b, join_b, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=applicant,
            body={
                "dormId": dorm_b,
                "inviteCode": inv_b["inviteCode"],
                "account": make_encrypted_account(rk_b, dorm_b, "13400001234", "跨寝申请人"),
            },
        )
        self.assertEqual(st_join_b, 200, join_b)
        assert join_b is not None
        self.assertEqual(join_b["status"], "ACTIVE")
        self.assertEqual(join_b["dorm"]["dormId"], dorm_b)

        # 验证 /health 强制关闭连接，避免无鉴权 keep-alive 占满连接池
        st_h, _, headers_h = self.request("GET", "/health", app_token=None)
        self.assertEqual(st_h, 200)
        self.assertEqual(headers_h.get("connection", "").lower(), "close")

        # 验证旧版 v1 SQLite（有表但 user_version=0）初始化时 fail-closed 拒绝启动
        legacy_db = self.store.db_path.parent / "legacy_v1.sqlite3"
        import sqlite3
        raw_conn = sqlite3.connect(str(legacy_db))
        raw_conn.execute("CREATE TABLE dorms (dorm_id TEXT PRIMARY KEY)")
        raw_conn.commit()
        raw_conn.close()
        with self.assertRaises(RuntimeError):
            DormStore(legacy_db)

    def test_trusted_proxy_ipv4_mapped_and_xff_fail_closed(self) -> None:
        from dorm_security import canonicalize_ip, parse_trusted_proxies

        nets = parse_trusted_proxies("::ffff:127.0.0.1/128")
        self.assertEqual(len(nets), 1)
        parsed = canonicalize_ip("127.0.0.1")
        assert parsed is not None
        self.assertTrue(any(parsed[0] in n for n in nets))

        # 伪造不可解析 hop 不得穿透到左侧伪造 IP，须回退为直连 peer_ip（127.0.0.1）
        # 发 7 次带非法 XFF hop 的错误预览，第 7 次应限流且不会把伪造的 198.51.100.77 拉黑
        for _ in range(6):
            st, _, _ = self.request(
                "POST",
                "/v2/dorms/invites/preview",
                body={"dormId": "dorm_missing_123456", "inviteCode": "not_valid_invite_code_123456"},
                extra_headers={"X-Forwarded-For": "198.51.100.77, garbage-hop"},
            )
            self.assertEqual(st, 404)
        st_peer, _, _ = self.request(
            "POST",
            "/v2/dorms/invites/preview",
            body={"dormId": "dorm_missing_123456", "inviteCode": "not_valid_invite_code_123456"},
        )
        self.assertEqual(st_peer, 429)

    # ====================== 9. P3 补齐：并发竞态、HTTP Framing、IDOR 负向矩阵与事件裁剪 ======================

    def test_concurrent_joins_respect_max_members_and_max_uses(self) -> None:
        from concurrent.futures import ThreadPoolExecutor

        owner = self.new_member("cOwn")
        dorm_id, room_key, _ = self.create_sample_dorm(owner, max_members=4)
        _, inv, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={"maxUses": 3})
        assert inv is not None
        code = inv["inviteCode"]

        applicants = [(self.new_member(f"cm{i}"), f"1392222000{i}", f"并发室友{i}") for i in range(6)]

        def attempt(item: tuple[tuple[str, str], str, str]) -> int:
            member, phone, name = item
            st, _, _ = self.request(
                "POST",
                "/v2/dorms/invites/join",
                member=member,
                body={
                    "dormId": dorm_id,
                    "inviteCode": code,
                    "account": make_encrypted_account(room_key, dorm_id, phone, name),
                },
            )
            return st

        with ThreadPoolExecutor(max_workers=6) as pool:
            statuses = list(pool.map(attempt, applicants))

        self.assertEqual(statuses.count(200), 3, statuses)
        self.assertEqual(statuses.count(409), 3, statuses)
        st, state, _ = self.request("GET", "/v2/me/state", member=owner)
        self.assertEqual(st, 200)
        assert state is not None
        self.assertEqual(state["dorm"]["memberCount"], 4)
        self.assertEqual(state["dorm"]["activeAccountCount"], 4)

    def test_http_framing_idor_revoke_and_event_cap(self) -> None:
        owner = self.new_member("fOwn")
        mate = self.new_member("fMate")
        outsider = self.new_member("fOut")
        dorm_id, room_key, _ = self.create_sample_dorm(
            owner,
            max_members=6,
            pre_imports=[("13899990001", "托管室友")],
        )
        _, inv, _ = self.request("POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={"maxUses": 4})
        assert inv is not None
        invite_id = inv["invite"]["inviteId"]
        code = inv["inviteCode"]

        # mate 加入，提交 1 条待审推荐
        st, joined, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=mate,
            body={
                "dormId": dorm_id,
                "inviteCode": code,
                "account": make_encrypted_account(room_key, dorm_id, "13899990002", "普通室友"),
            },
        )
        self.assertEqual(st, 200, joined)
        assert joined is not None
        unclaimed_id = next(a["accountId"] for a in joined["accounts"] if a["ownerMemberId"] is None)

        st, nom_res, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/nominations",
            member=mate,
            body={"accounts": [make_encrypted_account(room_key, dorm_id, "13899990003", "待审推荐")]},
        )
        self.assertEqual(st, 200, nom_res)
        assert nom_res is not None
        nom_id = nom_res["state"]["pendingNominations"][0]["accountId"]

        # 群主不能通过 DELETE /accounts/{id} 删除待审推荐，应走推荐审批接口
        st, _, _ = self.request("DELETE", f"/v2/dorms/{dorm_id}/accounts/{nom_id}", member=owner)
        self.assertEqual(st, 400)

        # 非群主 IDOR 负向矩阵
        st, _, _ = self.request("DELETE", f"/v2/dorms/{dorm_id}/accounts/{unclaimed_id}", member=mate)
        self.assertEqual(st, 403)
        st, _, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/nominations/{nom_id}/decide",
            member=mate,
            body={"decision": "APPROVE"},
        )
        self.assertEqual(st, 403)

        # 生成审批邀请让 outsider 申请，验证非群主审批 403、他人跨用户取消 404，以及主动 revoke_invite 生效
        _, app_inv, _ = self.request(
            "POST", f"/v2/dorms/{dorm_id}/invites", member=owner, body={"requiresApproval": True}
        )
        assert app_inv is not None
        st, req_state, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=outsider,
            body={
                "dormId": dorm_id,
                "inviteCode": app_inv["inviteCode"],
                "account": make_encrypted_account(room_key, dorm_id, "13899990004", "外部申请人"),
            },
        )
        self.assertEqual(st, 200)
        assert req_state is not None
        req_id = req_state["pendingRequest"]["requestId"]

        st, _, _ = self.request(
            "POST", f"/v2/dorms/{dorm_id}/requests/{req_id}/decide", member=mate, body={"decision": "APPROVE"}
        )
        self.assertEqual(st, 403)
        st, _, _ = self.request("POST", f"/v2/dorms/requests/{req_id}/cancel", member=mate)
        self.assertEqual(st, 404)

        # 手动作废邀请码成功路径
        st, after_revoke, _ = self.request(
            "DELETE", f"/v2/dorms/{dorm_id}/invites/{app_inv['invite']['inviteId']}", member=owner
        )
        self.assertEqual(st, 200)
        assert after_revoke is not None
        self.assertIsNone(after_revoke["activeInvite"])
        st, _, _ = self.request(
            "POST", "/v2/dorms/invites/preview", body={"dormId": dorm_id, "inviteCode": app_inv["inviteCode"]}
        )
        self.assertEqual(st, 404)

        # 错误 X-Member-Secret 必须返回 401 AUTH_FAILED
        st, err, _ = self.request("GET", "/v2/me/state", member=(owner[0], "wrong_secret_value_1234567890"))
        self.assertEqual(st, 401)
        assert err is not None
        self.assertEqual(err["error"], "AUTH_FAILED")

        # HTTP Framing 校验：GET 携带 body、非法 JSON、非对象 JSON、超长 body（413）与 Transfer-Encoding
        def raw_http(method: str, path: str, raw_body: bytes, extra: dict[str, str] | None = None) -> int:
            conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
            try:
                hdrs = {"X-App-Token": self.app_token, "X-Member-Id": owner[0], "X-Member-Secret": owner[1]}
                if extra:
                    hdrs.update(extra)
                conn.request(method, path, body=raw_body, headers=hdrs)
                resp = conn.getresponse()
                resp.read()
                return resp.status
            finally:
                conn.close()

        self.assertEqual(raw_http("GET", "/v2/me/state", b"{}"), 400)
        self.assertEqual(raw_http("POST", f"/v2/dorms/{dorm_id}/invites", b"not-json"), 400)
        self.assertEqual(raw_http("POST", f"/v2/dorms/{dorm_id}/invites", b"[1,2,3]"), 400)
        self.assertEqual(
            raw_http("POST", f"/v2/dorms/{dorm_id}/invites", b"x", {"Content-Length": str(600 * 1024)}),
            413,
        )
        self.assertIn(
            raw_http("POST", f"/v2/dorms/{dorm_id}/invites", b"{}", {"Transfer-Encoding": "chunked"}),
            (400, 501),
        )

        # 验证事件日志上限裁剪（每寝室最多 50 条）
        with self.store._tx() as conn:
            base_ts = now_ms()
            for idx in range(60):
                self.store._add_event_locked(conn, dorm_id, "TEST_EVT", "测试", f"事件 {idx}", base_ts + idx)
        st, state_ev, _ = self.request("GET", "/v2/me/state", member=owner)
        self.assertEqual(st, 200)
        assert state_ev is not None
        self.assertEqual(len(state_ev["events"]), 50)
        self.assertEqual(invite_id, inv["invite"]["inviteId"])

    def test_member_sign_stats_sync_cleanup_and_v2_migration(self) -> None:
        import sqlite3

        owner = self.new_member("owner")
        mate = self.new_member("mate")
        outsider = self.new_member("outsider")
        room_key = secrets.token_bytes(32)
        dorm_id = f"dorm_{secrets.token_hex(12)}"

        # 建寝并邀请室友直进
        st, created, _ = self.request(
            "POST",
            "/v2/dorms",
            member=owner,
            body={
                "dormId": dorm_id,
                "dormName": "排行榜测试寝室",
                "maxMembers": 4,
                "displayName": "群主甲",
                "maskedPhone": "138****0001",
                "selfAccount": make_encrypted_account(room_key, dorm_id, "13800000001", "群主甲"),
            },
        )
        self.assertEqual(st, 200)
        assert created is not None
        self.assertIsNone(created["members"][0]["signStats"])

        st, inv, _ = self.request(
            "POST",
            f"/v2/dorms/{dorm_id}/invites",
            member=owner,
            body={"ttlMinutes": 30, "maxUses": 3, "requiresApproval": False},
        )
        self.assertEqual(st, 200)
        assert inv is not None

        st, joined, _ = self.request(
            "POST",
            "/v2/dorms/invites/join",
            member=mate,
            body={
                "dormId": dorm_id,
                "inviteCode": inv["inviteCode"],
                "displayName": "室友乙",
                "maskedPhone": "138****0002",
                "account": make_encrypted_account(room_key, dorm_id, "13800000002", "室友乙"),
            },
        )
        self.assertEqual(st, 200)
        assert joined is not None
        epoch_before = joined["dorm"]["membershipEpoch"]

        # 群主上报统计 -> 写入成功且递增 epoch
        owner_stats = {
            "otherUserSign": 12,
            "photoSign": 3,
            "locationSign": 10,
            "qrcodeSign": 5,
            "clickSign": 4,
            "gestureSign": 2,
            "passwordSign": 1,
        }
        st, after_owner_stats, _ = self.request(
            "PUT", f"/v2/dorms/{dorm_id}/stats/self", member=owner, body=owner_stats
        )
        self.assertEqual(st, 200)
        assert after_owner_stats is not None
        epoch_after_first = after_owner_stats["dorm"]["membershipEpoch"]
        self.assertEqual(epoch_after_first, epoch_before + 1)
        by_id = {m["memberId"]: m for m in after_owner_stats["members"]}
        self.assertEqual(by_id[owner[0]]["signStats"]["otherUserSign"], 12)
        self.assertEqual(by_id[owner[0]]["signStats"]["locationSign"], 10)
        self.assertIsNone(by_id[mate[0]]["signStats"])

        # 相同统计重复上报必须幂等且不递增 epoch
        st, after_dup, _ = self.request(
            "PUT", f"/v2/dorms/{dorm_id}/stats/self", member=owner, body=owner_stats
        )
        self.assertEqual(st, 200)
        assert after_dup is not None
        self.assertEqual(after_dup["dorm"]["membershipEpoch"], epoch_after_first)

        # 室友上报更高代签数
        mate_stats = {
            "otherUserSign": 25,
            "photoSign": 1,
            "locationSign": 20,
            "qrcodeSign": 8,
            "clickSign": 2,
            "gestureSign": 0,
            "passwordSign": 3,
        }
        st, after_mate_stats, _ = self.request(
            "PUT", f"/v2/dorms/{dorm_id}/stats/self", member=mate, body=mate_stats
        )
        self.assertEqual(st, 200)
        assert after_mate_stats is not None
        self.assertEqual(after_mate_stats["dorm"]["membershipEpoch"], epoch_after_first + 1)
        by_id = {m["memberId"]: m for m in after_mate_stats["members"]}
        self.assertEqual(by_id[mate[0]]["signStats"]["otherUserSign"], 25)
        self.assertEqual(by_id[owner[0]]["signStats"]["otherUserSign"], 12)

        # 参数校验与越权拦截
        st, _, _ = self.request(
            "PUT",
            f"/v2/dorms/{dorm_id}/stats/self",
            member=owner,
            body={**owner_stats, "otherUserSign": -1},
        )
        self.assertEqual(st, 400)
        st, _, _ = self.request(
            "PUT",
            f"/v2/dorms/{dorm_id}/stats/self",
            member=owner,
            body={**owner_stats, "photoSign": True},
        )
        self.assertEqual(st, 400)
        st, _, _ = self.request(
            "PUT",
            f"/v2/dorms/{dorm_id}/stats/self",
            member=owner,
            body={**owner_stats, "locationSign": 2_000_000},
        )
        self.assertEqual(st, 400)
        st, _, _ = self.request(
            "POST",
            "/v2/identities/register",
            member=outsider,
            body={"displayName": "外部成员", "maskedPhone": "138****0099"},
        )
        self.assertEqual(st, 200)
        st, _, _ = self.request(
            "PUT", f"/v2/dorms/{dorm_id}/stats/self", member=outsider, body=owner_stats
        )
        self.assertEqual(st, 403)

        # 移出成员后应同步清理该成员的统计记录
        st, _, _ = self.request("POST", f"/v2/dorms/{dorm_id}/members/{mate[0]}/kick", member=owner)
        self.assertEqual(st, 200)
        with self.store._lock:
            mate_stat_row = self.store._conn.execute(
                "SELECT 1 FROM dorm_member_stats WHERE dorm_id = ? AND member_id = ?",
                (dorm_id, mate[0]),
            ).fetchone()
            self.assertIsNone(mate_stat_row)

        # 解散寝室后应清理全寝统计记录
        st, _, _ = self.request("DELETE", f"/v2/dorms/{dorm_id}", member=owner)
        self.assertEqual(st, 200)
        with self.store._lock:
            remaining = self.store._conn.execute(
                "SELECT COUNT(*) FROM dorm_member_stats WHERE dorm_id = ?",
                (dorm_id,),
            ).fetchone()[0]
            self.assertEqual(remaining, 0)

        # 模拟旧版 v2 数据库（user_version=2 且无 dorm_member_stats 表）应无损自动迁移至 Schema 3
        v2_db = self.store.db_path.parent / "upgrade_from_v2.sqlite3"
        raw_conn = sqlite3.connect(str(v2_db))
        raw_conn.execute("CREATE TABLE dorms (dorm_id TEXT PRIMARY KEY)")
        raw_conn.execute("PRAGMA user_version = 2")
        raw_conn.commit()
        raw_conn.close()

        migrated_store = DormStore(v2_db)
        try:
            ver = int(migrated_store._conn.execute("PRAGMA user_version").fetchone()[0])
            self.assertEqual(ver, 3)
            has_table = migrated_store._conn.execute(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'dorm_member_stats'"
            ).fetchone()
            self.assertIsNotNone(has_table)
        finally:
            migrated_store.close()

    def test_keepalive_headers_and_silent_idle_timeout(self) -> None:
        import contextlib
        import io
        import time

        ka_server = DormHttpServer(
            ("127.0.0.1", 0),
            self.store,
            self.app_token,
            request_timeout=1.0,
            keepalive_timeout=0.15,
            trusted_proxies="127.0.0.1",
        )
        ka_thread = threading.Thread(target=ka_server.serve_forever, daemon=True)
        ka_thread.start()
        stderr_buf = io.StringIO()
        member_id = f"mem_{secrets.token_hex(12)}"
        member_secret = secrets.token_urlsafe(24)
        base_headers = {
            "X-App-Token": self.app_token,
            "X-Member-Id": member_id,
            "X-Member-Secret": member_secret,
            "Content-Type": "application/json",
        }
        reg_payload = json.dumps({"displayName": "保活测试", "maskedPhone": "138****0001"}).encode("utf-8")
        try:
            with contextlib.redirect_stderr(stderr_buf):
                conn = http.client.HTTPConnection("127.0.0.1", ka_server.server_port, timeout=3)
                try:
                    # 连续两次真实 /v2/* 请求复用 Keep-Alive 连接，应携带 Keep-Alive 头且递减 max
                    conn.request("POST", "/v2/identities/register", body=reg_payload, headers=base_headers)
                    resp1 = conn.getresponse()
                    resp1.read()
                    self.assertEqual(resp1.status, 200)
                    self.assertEqual((resp1.getheader("Connection") or "").lower(), "keep-alive")
                    self.assertIn("max=29", resp1.getheader("Keep-Alive") or "")

                    conn.request("GET", "/v2/me/state", headers=base_headers)
                    resp2 = conn.getresponse()
                    resp2.read()
                    self.assertEqual(resp2.status, 200)
                    self.assertEqual((resp2.getheader("Connection") or "").lower(), "keep-alive")
                    self.assertIn("max=28", resp2.getheader("Keep-Alive") or "")

                    # 保持空闲超过 keepalive_timeout，服务端应静默关闭而非刷屏 Request timed out
                    time.sleep(0.35)
                finally:
                    conn.close()
        finally:
            ka_server.shutdown()
            ka_server.server_close()
            ka_thread.join(timeout=3)

        self.assertNotIn("Request timed out", stderr_buf.getvalue())


if __name__ == "__main__":
    unittest.main()
