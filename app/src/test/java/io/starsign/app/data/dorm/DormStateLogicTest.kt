package io.starsign.app.data.dorm

import io.starsign.app.datastore.ChaoxingAnalysis
import io.starsign.app.datastore.ChaoxingFaceRecognitionConfigure
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.datastore.ChaoxingLoginSession
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.DormLocalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DormStateLogicTest {

    @Test
    fun `applyIdentityInitializationToStore initializes credentials and face defaults once`() {
        val initial = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000001").build())
            .putFaceRecognitionConfigures(
                "13800000001",
                ChaoxingFaceRecognitionConfigure.newBuilder()
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("obj_1").build())
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("obj_2").build())
                    .build()
            )
            .build()

        val initialized = applyIdentityInitializationToStore(
            current = initial,
            newMemberId = "mem_1234567890abcdef",
            newSecret = "secret_value_at_least_16_chars"
        )
        assertEquals("mem_1234567890abcdef", initialized.dormState.memberId)
        assertEquals("secret_value_at_least_16_chars", initialized.dormState.authSecret)
        assertTrue(initialized.dormState.isFacePreferenceInitialized)
        assertTrue(initialized.dormState.isAttachFacePhotos)
        assertEquals(listOf("obj_1", "obj_2"), initialized.dormState.selectedFaceObjectIdsList)

        // 再次调用不覆写已有凭据
        val second = applyIdentityInitializationToStore(initialized, "mem_other", "other_secret_123456")
        assertEquals("mem_1234567890abcdef", second.dormState.memberId)
    }

    @Test
    fun `computePayloadHash ignores updatedAtMs and reacts to credentials or faces`() {
        val base = DormAccountPayload(
            phoneNumber = "13800000001",
            encryptedPassword = "pwd1",
            userName = "张三",
            faceObjectIds = listOf("f1"),
            deviceCode = "dev1",
            updatedAtMs = 100L
        )
        assertEquals(computePayloadHash(base), computePayloadHash(base.copy(updatedAtMs = 999L)))
        assertNotEquals(computePayloadHash(base), computePayloadHash(base.copy(encryptedPassword = "pwd2")))
        assertNotEquals(computePayloadHash(base), computePayloadHash(base.copy(faceObjectIds = listOf("f1", "f2"))))
    }

    @Test
    fun `filterCandidateLocalOtherUsers excludes self, dorm-imported, empty password, and already-in-dorm`() {
        val dormId = "dorm_0123456789abcdef01234567"
        val roomKey = DormCrypto.generateRoomKey()
        val alreadyHash = DormCrypto.computePhoneHash(roomKey, dormId, "13800000005")

        val snapshot = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000001").build())
            .addOtherUsers(
                ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13800000001").setPassword("p").setName("自己").build()
            )
            .addOtherUsers(
                ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13800000002").setPassword("p").setName("可导入").setIsFromDorm(false).build()
            )
            .addOtherUsers(
                ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13800000003").setPassword("p").setName("寝室同步不可转存").setIsFromDorm(true).build()
            )
            .addOtherUsers(
                ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13800000004").setPassword("").setName("无密码").setIsFromDorm(false).build()
            )
            .addOtherUsers(
                ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13800000005").setPassword("p").setName("已在池中").setIsFromDorm(false).build()
            )
            .build()

        val candidates = filterCandidateLocalOtherUsers(
            snapshot = snapshot,
            dormId = dormId,
            roomKey = roomKey,
            existingPhoneHashes = setOf(alreadyHash)
        )
        assertEquals(listOf("13800000002"), candidates.map { it.phoneNumber })
    }

    @Test
    fun `extractSelfAutoUploadWatchKey guards active status and account mismatch`() {
        val roomKeyB64 = DormCrypto.encodeRoomKey(DormCrypto.generateRoomKey())
        val base = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(
                ChaoxingLoginSession.newBuilder()
                    .setPhoneNumber("13800000001")
                    .setPassword("pwd1")
                    .setName("张三")
                    .build()
            )
            .setDormState(
                DormLocalState.newBuilder()
                    .setDormId("dorm_0123456789abcdef01234567")
                    .setMembershipStatus(DormRules.STATUS_ACTIVE)
                    .setRoomKeyB64(roomKeyB64)
                    .setOwnerPhoneNumber("13800000001")
                    .build()
            )
            .build()

        val key1 = extractSelfAutoUploadWatchKey(base)
        assertNotNull(key1)

        // 密码变动时 WatchKey 立即变化
        val pwdChanged = base.toBuilder()
            .setLoginSession(base.loginSession.toBuilder().setPassword("pwd2").build())
            .build()
        assertNotEquals(key1, extractSelfAutoUploadWatchKey(pwdChanged))

        // 账号错配时禁用自动上报
        val mismatched = base.toBuilder()
            .setLoginSession(base.loginSession.toBuilder().setPhoneNumber("13900009999").build())
            .build()
        assertTrue(isMainAccountMismatched("13800000001", "13900009999"))
        assertFalse(isMainAccountMismatched("13800000001", "13800000001"))
        assertNull(extractSelfAutoUploadWatchKey(mismatched))

        // 非 ACTIVE 状态不触发上报
        val pending = base.toBuilder()
            .setDormState(base.dormState.toBuilder().setMembershipStatus(DormRules.STATUS_PENDING).build())
            .build()
        assertNull(extractSelfAutoUploadWatchKey(pending))
    }

    @Test
    fun `computeSignStatsHash and extractSelfStatsAutoUploadWatchKey react to stats and guard state`() {
        val dormId = "dorm_0123456789abcdef01234567"
        val analysis1 = ChaoxingAnalysis.newBuilder()
            .setOtherUserSign(3)
            .setLocationSign(5)
            .build()
        val analysis2 = analysis1.toBuilder().setOtherUserSign(4).build()
        assertNotEquals(computeSignStatsHash(dormId, analysis1), computeSignStatsHash(dormId, analysis2))
        assertNotEquals(computeSignStatsHash(dormId, analysis1), computeSignStatsHash("dorm_other", analysis1))

        val base = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000001").build())
            .setDormState(
                DormLocalState.newBuilder()
                    .setDormId(dormId)
                    .setMemberId("mem_1234567890abcdef")
                    .setAuthSecret("secret_value_at_least_16_chars")
                    .setMembershipStatus(DormRules.STATUS_ACTIVE)
                    .setOwnerPhoneNumber("13800000001")
                    .build()
            )
            .setAnalysis(analysis1)
            .build()

        val key1 = extractSelfStatsAutoUploadWatchKey(base)
        assertNotNull(key1)
        val key2 = extractSelfStatsAutoUploadWatchKey(base.toBuilder().setAnalysis(analysis2).build())
        assertNotEquals(key1, key2)

        val mismatched = base.toBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13900009999").build())
            .build()
        assertNull(extractSelfStatsAutoUploadWatchKey(mismatched))

        val inactive = base.toBuilder()
            .setDormState(base.dormState.toBuilder().setMembershipStatus(DormRules.STATUS_NONE).build())
            .build()
        assertNull(extractSelfStatsAutoUploadWatchKey(inactive))
    }
}
