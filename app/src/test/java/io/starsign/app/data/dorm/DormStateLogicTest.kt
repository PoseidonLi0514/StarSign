package io.starsign.app.data.dorm

import io.starsign.app.datastore.ChaoxingFaceRecognitionConfigure
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.datastore.ChaoxingLoginSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.DormLocalState
import io.starsign.app.feature.dorm.DormDialogState
import io.starsign.app.feature.dorm.DormServerTimeAnchor
import io.starsign.app.feature.dorm.computeCalibratedServerTimeMs
import io.starsign.app.feature.dorm.formatRemainingCountdown
import io.starsign.app.feature.dorm.isValidFor
import io.starsign.app.feature.dorm.resolveDormNoticeBanner
import io.starsign.app.feature.dorm.resolveNextFaceSelection
import io.starsign.app.feature.dorm.toDormDisplayMessage
import io.starsign.app.utilities.ChaoxingPredictableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException

class DormStateLogicTest {

    @Test
    fun `applyActiveDormMetadataToLocalState clears cached room key instead of poisoning keyVersion when finalKey is null`() {
        val oldKey = DormCrypto.generateRoomKey()
        val oldKeyB64 = DormCrypto.encodeRoomKey(oldKey)
        val localBefore = DormLocalState.newBuilder()
            .setDormId("dorm_1")
            .setKeyVersion(1)
            .setRoomKeyB64(oldKeyB64)
            .build()
        val remoteV2 = DormSnapshotDto(
            dormId = "dorm_1",
            dormName = "5栋302",
            ownerMemberId = "mem_1",
            myRole = DormRules.ROLE_MEMBER,
            maxMembers = 6,
            keyVersion = 2
        )

        // 关键 P0 回归：finalKey == null 时绝不能把旧密钥 K1 绑定到新版本号 2
        val afterMissingKey = applyActiveDormMetadataToLocalState(
            current = localBefore,
            dorm = remoteV2,
            resolvedRoomKey = null,
            currentLoginPhone = "13800001111"
        )
        assertEquals(0, afterMissingKey.keyVersion)
        assertEquals("", afterMissingKey.roomKeyB64)
        assertEquals("13800001111", afterMissingKey.ownerPhoneNumber)

        // 成功解出新密钥 K2 后正确写入 keyVersion=2 与 K2
        val newKey = DormCrypto.generateRoomKey()
        val afterResolved = applyActiveDormMetadataToLocalState(
            current = afterMissingKey,
            dorm = remoteV2,
            resolvedRoomKey = newKey,
            currentLoginPhone = "13800001111"
        )
        assertEquals(2, afterResolved.keyVersion)
        assertEquals(DormCrypto.encodeRoomKey(newKey), afterResolved.roomKeyB64)

        // 若本地 ownerPhoneNumber 尚未绑定且当前登录账号脱敏尾号与服务端档案不一致，绝不错误绑定
        val blankOwnerState = DormLocalState.newBuilder().setDormId("dorm_1").build()
        val mismatchedBind = applyActiveDormMetadataToLocalState(
            current = blankOwnerState,
            dorm = remoteV2,
            resolvedRoomKey = newKey,
            currentLoginPhone = "13900009999",
            myRemoteMaskedPhone = "138****1111"
        )
        assertEquals("", mismatchedBind.ownerPhoneNumber)
    }

    @Test
    fun `applyIdentityInitializationToStore defers face preference initialization until main account is logged in`() {
        val keyPair = DormCrypto.generateEcKeyPair()
        val loggedOutStore = ChaoxingSignFakerDataStore.getDefaultInstance()

        // 未登录时生成设备密钥，但不提前固化空人脸偏好
        val afterLoggedOutInit = applyIdentityInitializationToStore(
            current = loggedOutStore,
            newMemberId = "mem_1",
            newSecret = "sec_1234567890123456",
            keyPair = keyPair
        )
        assertEquals("mem_1", afterLoggedOutInit.dormState.memberId)
        assertFalse(afterLoggedOutInit.dormState.isFacePreferenceInitialized)
        assertTrue(afterLoggedOutInit.dormState.selectedFaceObjectIdsList.isEmpty())

        // 登录后再次初始化，自动选中主账号真实人脸照片并保持原有设备密钥不变
        val loggedInStore = afterLoggedOutInit.toBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800001111"))
            .putFaceRecognitionConfigures(
                "13800001111",
                ChaoxingFaceRecognitionConfigure.newBuilder()
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("face_a"))
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("face_b"))
                    .build()
            )
            .build()
        val afterLoginInit = applyIdentityInitializationToStore(
            current = loggedInStore,
            newMemberId = "mem_should_not_override",
            newSecret = "sec_should_not_override",
            keyPair = null
        )
        assertEquals("mem_1", afterLoginInit.dormState.memberId)
        assertTrue(afterLoginInit.dormState.isFacePreferenceInitialized)
        assertTrue(afterLoginInit.dormState.isAttachFacePhotos)
        assertEquals(listOf("face_a", "face_b"), afterLoginInit.dormState.selectedFaceObjectIdsList)
    }

    @Test
    fun `computeCalibratedServerTimeMs compensates device clock skew monotonically`() {
        // 即使设备墙上时钟快了 10 分钟，单调时钟校准仍准确跟踪服务端时间
        val anchor = DormServerTimeAnchor(serverTimeMs = 1_700_000_000_000L, elapsedRealtimeMs = 50_000L)
        assertEquals(
            1_700_000_005_000L,
            computeCalibratedServerTimeMs(
                anchor = anchor,
                elapsedRealtimeNowMs = 55_000L,
                fallbackWallClockMs = 1_700_000_600_000L
            )
        )
        // 无锚点时回退墙上时钟
        assertEquals(
            1_700_000_123_000L,
            computeCalibratedServerTimeMs(
                anchor = null,
                elapsedRealtimeNowMs = 55_000L,
                fallbackWallClockMs = 1_700_000_123_000L
            )
        )
    }

    @Test
    fun `resolveDormNoticeBanner prioritizes system notice over manual refresh toast`() {
        val outcome = DormRefreshOutcome(
            remoteState = DormMeStateResponse(status = DormRules.STATUS_NONE),
            noticeMessage = "你已不在原寝室中，已自动清理本地 3 个寝室同步账号。"
        )
        assertEquals(
            "你已不在原寝室中，已自动清理本地 3 个寝室同步账号。",
            resolveDormNoticeBanner(outcome, fallbackToast = "已完成寝室状态与账号池同步")
        )

        val syncOutcome = DormRefreshOutcome(
            remoteState = DormMeStateResponse(status = DormRules.STATUS_ACTIVE),
            syncReport = DormSyncReport(newlyImportedCount = 2, removedCount = 1)
        )
        assertEquals(
            "新增同步 2 位室友，清理 1 位已离寝室友",
            resolveDormNoticeBanner(syncOutcome, fallbackToast = "已完成寝室状态与账号池同步")
        )
    }

    @Test
    fun `resolveNextFaceSelection prevents contradiction between master toggle and per-photo selection`() {
        val all = listOf("f1", "f2", "f3")
        // 关闭总开关 -> 清空选中列表
        val (attachOff, selectedOff) = resolveNextFaceSelection(
            isCurrentAttach = true,
            currentSelectedIds = setOf("f1", "f2"),
            allFaceIds = all,
            isMasterAttachTarget = false
        )
        assertFalse(attachOff)
        assertTrue(selectedOff.isEmpty())

        // 在总开关关闭状态下勾选单张照片 -> 自动打开总开关
        val (attachReenabled, selectedSingle) = resolveNextFaceSelection(
            isCurrentAttach = false,
            currentSelectedIds = emptySet(),
            allFaceIds = all,
            toggledFaceId = "f2"
        )
        assertTrue(attachReenabled)
        assertEquals(listOf("f2"), selectedSingle)

        // 取消最后一张照片 -> 自动关闭总开关
        val (attachEmpty, selectedEmpty) = resolveNextFaceSelection(
            isCurrentAttach = true,
            currentSelectedIds = setOf("f2"),
            allFaceIds = all,
            toggledFaceId = "f2"
        )
        assertFalse(attachEmpty)
        assertTrue(selectedEmpty.isEmpty())
    }

    @Test
    fun `toDormDisplayMessage strips raw server ip and port from network errors`() {
        val rawNetErr = ConnectException("Failed to connect to /10.20.30.40:52236")
        val display = rawNetErr.toDormDisplayMessage("连接寝室同步服务失败")
        assertFalse(display.contains("10.20.30.40"))
        assertFalse(display.contains("52236"))
        assertTrue(display.contains("无法连接到服务器"))

        val apiErr = DormApiException(409, DormRules.ERROR_TWO_MEMBER_DORM_USE_LEAVE, "当前寝室仅剩 2 人，无法发起移出投票")
        assertEquals("当前寝室仅剩 2 人，无法发起移出投票", apiErr.toDormDisplayMessage("操作失败"))

        val predictable = ChaoxingPredictableException("请先登录学习通主账号")
        assertEquals("请先登录学习通主账号", predictable.toDormDisplayMessage("操作失败"))

        val unexpected = IllegalStateException("internal stack detail 192.168.1.9")
        assertEquals("操作失败", unexpected.toDormDisplayMessage("操作失败"))
    }

    @Test
    fun `dialog reconciliation drops stale dialogs and countdown rounds up sub-second remainder`() {
        val m1 = DormMemberDto("mem_1", DormRules.ROLE_OWNER, "张三", "138****1111", "pk1", 1L)
        val m2 = DormMemberDto("mem_2", DormRules.ROLE_MEMBER, "李四", "138****2222", "pk2", 2L)
        val m3 = DormMemberDto("mem_3", DormRules.ROLE_MEMBER, "王五", "138****3333", "pk3", 3L)
        val req = DormPendingJoinRequestDto(
            requestId = "req_1",
            applicantMemberId = "mem_4",
            displayName = "赵六",
            maskedPhone = "138****4444",
            publicKeyB64 = "pk4",
            createdAtMs = 1L,
            expiresAtMs = 2L,
            approveCount = 0,
            requiredApprovals = 2
        )

        val activeWith3 = DormMeStateResponse(
            status = DormRules.STATUS_ACTIVE,
            dorm = DormSnapshotDto(
                dormId = "dorm_1",
                dormName = "5栋302",
                ownerMemberId = "mem_1",
                myRole = DormRules.ROLE_OWNER,
                maxMembers = 6,
                members = listOf(m1, m2, m3),
                pendingJoinRequests = listOf(req)
            )
        )
        val activeWith2NoReq = activeWith3.copy(
            dorm = activeWith3.dorm!!.copy(members = listOf(m1, m2), pendingJoinRequests = emptyList())
        )
        val noneState = DormMeStateResponse(status = DormRules.STATUS_NONE)

        val rejectDialog = DormDialogState.ConfirmRejectJoinRequest("dorm_1", req)
        assertTrue(rejectDialog.isValidFor(activeWith3))
        assertFalse(rejectDialog.isValidFor(activeWith2NoReq))

        val kickDialog = DormDialogState.ConfirmKickProposal("dorm_1", m2)
        assertTrue(kickDialog.isValidFor(activeWith3))
        assertFalse(kickDialog.isValidFor(activeWith2NoReq)) // 仅剩 2 人后自动失效

        assertFalse(DormDialogState.ConfirmLeaveDorm("dorm_1", "5栋302").isValidFor(noneState))
        assertTrue(DormDialogState.PostLeaveSecurityTip(2).isValidFor(noneState))

        // 最后 1..999ms 向上取整为 00:01，避免尚未过期却显示 00:00
        assertEquals("00:01", formatRemainingCountdown(expiresAtMs = 10_500L, nowMs = 10_001L))
        assertEquals("00:00", formatRemainingCountdown(expiresAtMs = 10_000L, nowMs = 10_000L))
    }

    @Test
    fun `diagnostic log normalizes dynamic paths and scrubs server endpoints and phones`() {
        assertEquals("/v1/me/state", DormDiagnosticLog.normalizeApiPath(listOf("v1", "me", "state")))
        assertEquals("/v1/dorms/lobbies/join", DormDiagnosticLog.normalizeApiPath(listOf("v1", "dorms", "lobbies", "join")))
        assertEquals("/v1/dorms/invites/apply", DormDiagnosticLog.normalizeApiPath(listOf("v1", "dorms", "invites", "apply")))
        assertEquals(
            "/v1/dorms/{dormId}/keys/rotate",
            DormDiagnosticLog.normalizeApiPath(listOf("v1", "dorms", "dorm_abc123", "keys", "rotate"))
        )
        assertEquals(
            "/v1/dorms/{dormId}/requests/{id}/vote",
            DormDiagnosticLog.normalizeApiPath(listOf("v1", "dorms", "dorm_abc123", "requests", "req_999", "vote"))
        )
        assertEquals(
            "/v1/requests/{requestId}/cancel",
            DormDiagnosticLog.normalizeApiPath(listOf("v1", "requests", "req_999", "cancel"))
        )

        val scrubbed = DormDiagnosticLog.sanitizeDormErrorReason(
            "Failed to connect to https://10.20.30.40:52236/v1/me/state (/10.20.30.40:52236) for 13812345678"
        )
        assertFalse(scrubbed.contains("10.20.30.40"))
        assertFalse(scrubbed.contains("52236"))
        assertFalse(scrubbed.contains("13812345678"))
        assertTrue(scrubbed.contains("<redacted-endpoint>"))
        assertTrue(scrubbed.contains("138****5678"))
    }
}
