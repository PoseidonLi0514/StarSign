package io.starsign.app.data.dorm

import io.starsign.app.datastore.ChaoxingFaceRecognitionConfigure
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.datastore.ChaoxingLoginSession
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.DormLocalState
import io.starsign.app.datastore.OtherUserTagType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DormAccountSyncEngineTest {

    private val dormId = "dorm_0123456789abcdef01234567"
    private val roomKey = DormCrypto.generateRoomKey()

    private fun buildAccount(
        accountId: String,
        phone: String,
        name: String = "室友",
        overrideMasked: String? = null,
        overridePhoneHash: String? = null
    ): DormDecryptedAccount {
        val masked = overrideMasked ?: DormCrypto.maskPhoneNumber(phone)
        val hash = overridePhoneHash ?: DormCrypto.computePhoneHash(roomKey, dormId, phone)
        return DormDecryptedAccount(
            accountId = accountId,
            ownerMemberId = null,
            sourceType = DormRules.SOURCE_PREIMPORTED,
            displayName = name,
            expectedMaskedPhone = masked,
            expectedPhoneHash = hash,
            payloadVersion = 1L,
            payload = DormAccountPayload(
                phoneNumber = phone,
                encryptedPassword = "enc",
                userName = name
            )
        )
    }

    @Test
    fun `partitionVerifiedAccounts enforces maskedPhone and phoneHash integrity`() {
        val valid = buildAccount("acc_1", "13800000002", "正常室友")
        val selfConflict = buildAccount("acc_2", "13800000001", "冒充本人")
        val badMask = buildAccount("acc_3", "13800000003", "伪造尾号", overrideMasked = "139****9999")
        val badHash = buildAccount(
            "acc_4",
            "13800000004",
            "伪造盲哈希",
            overridePhoneHash = DormCrypto.computePhoneHash(roomKey, dormId, "13900009999")
        )

        val (verified, failures) = partitionVerifiedAccounts(
            accounts = listOf(valid, selfConflict, badMask, badHash),
            roomKey = roomKey,
            dormId = dormId,
            myPhoneNumber = "13800000001"
        )
        assertEquals(listOf("acc_1"), verified.map { it.accountId })
        assertEquals(setOf("acc_2", "acc_3", "acc_4"), failures.map { it.accountId }.toSet())
    }

    @Test
    fun `markUserAsDormSynced preserves isFromDorm=false for pre-existing manual users`() {
        val manualUser = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800000002")
            .setName("老室友")
            .setIsFromDorm(false)
            .addTags(10)
            .build()
        val importedUser = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800000003")
            .setName("新室友")
            .setIsFromDorm(false)
            .build()
        val faceCfgManual = ChaoxingFaceRecognitionConfigure.newBuilder()
            .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("local_manual_face").build())
            .build()
        val faceCfgImported = ChaoxingFaceRecognitionConfigure.newBuilder()
            .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("stale_dorm_face").build())
            .build()

        val initial = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000001").build())
            .addOtherUsers(manualUser)
            .addOtherUsers(importedUser)
            .putFaceRecognitionConfigures("13800000002", faceCfgManual)
            .putFaceRecognitionConfigures("13800000003", faceCfgImported)
            .build()

        // 1) 已有手动账号：isNewlyImported=false -> 绝不覆写 isFromDorm=true，且保留手动人脸
        val afterManual = markUserAsDormSynced(
            data = initial,
            phoneNumber = "13800000002",
            dormId = dormId,
            managedTagId = 999,
            displayName = "老室友新版",
            allowedFaceObjectIds = emptyList(),
            isNewlyImported = false
        )
        val updatedManual = afterManual.otherUsersList.first { it.phoneNumber == "13800000002" }
        assertFalse(updatedManual.isFromDorm)
        assertEquals(dormId, updatedManual.dormId)
        assertTrue(999 in updatedManual.tagsList)
        assertTrue(10 in updatedManual.tagsList)
        assertEquals(1, afterManual.faceRecognitionConfiguresMap["13800000002"]?.imagesCount)

        // 2) 寝室首次导入账号：isNewlyImported=true -> 标记 isFromDorm=true 并裁剪未共享人脸
        val afterImported = markUserAsDormSynced(
            data = afterManual,
            phoneNumber = "13800000003",
            dormId = dormId,
            managedTagId = 999,
            displayName = "新室友",
            allowedFaceObjectIds = emptyList(),
            isNewlyImported = true
        )
        val updatedImported = afterImported.otherUsersList.first { it.phoneNumber == "13800000003" }
        assertTrue(updatedImported.isFromDorm)
        assertEquals(dormId, updatedImported.dormId)
        assertFalse(afterImported.faceRecognitionConfiguresMap.containsKey("13800000003"))
    }

    @Test
    fun `removeDepartedDormAccounts deletes isFromDorm=true and keeps isFromDorm=false`() {
        val manualMate = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800000002")
            .setName("原手动室友")
            .setIsFromDorm(false)
            .setDormId(dormId)
            .addTags(10)
            .addTags(999)
            .build()
        val dormMate = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800000003")
            .setName("寝室新导入室友")
            .setIsFromDorm(true)
            .setDormId(dormId)
            .addTags(999)
            .build()
        val stayingMate = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800000004")
            .setName("在寝室友")
            .setIsFromDorm(true)
            .setDormId(dormId)
            .addTags(999)
            .build()

        val initial = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000001").build())
            .addOtherUsers(manualMate)
            .addOtherUsers(dormMate)
            .addOtherUsers(stayingMate)
            .putFaceRecognitionConfigures(
                "13800000002",
                ChaoxingFaceRecognitionConfigure.newBuilder()
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("f_manual").build())
                    .build()
            )
            .putFaceRecognitionConfigures(
                "13800000003",
                ChaoxingFaceRecognitionConfigure.newBuilder()
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("f_dorm").build())
                    .build()
            )
            .setDormState(
                DormLocalState.newBuilder()
                    .setDormId(dormId)
                    .setManagedTagId(999)
                    .putSyncedAccountPhones("acc_manual", "13800000002")
                    .putSyncedAccountPhones("acc_dorm", "13800000003")
                    .putSyncedAccountPhones("acc_stay", "13800000004")
                    .build()
            )
            .build()

        val (updated, removedPhones) = removeDepartedDormAccounts(
            data = initial,
            dormId = dormId,
            activeAccountIds = setOf("acc_stay"),
            currentDecryptedPhones = setOf("13800000004"),
            hasUnresolvedActiveAccounts = false
        )

        // 仅寝室新导入的 13800000003 被彻底删除
        assertEquals(setOf("13800000003"), removedPhones)
        assertEquals(listOf("13800000002", "13800000004"), updated.otherUsersList.map { it.phoneNumber })
        assertFalse(updated.faceRecognitionConfiguresMap.containsKey("13800000003"))

        // 原手动室友 13800000002 保留账号与人脸，仅摘除寝室标签和 dormId
        val keptManual = updated.otherUsersList.first { it.phoneNumber == "13800000002" }
        assertEquals("", keptManual.dormId)
        assertEquals(listOf(10), keptManual.tagsList)
        assertTrue(updated.faceRecognitionConfiguresMap.containsKey("13800000002"))
    }

    @Test
    fun `applyDormExitCleanup keeps manual roommates and removes dorm-imported accounts and tag`() {
        val manualMate = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800000002")
            .setName("原手动室友")
            .setIsFromDorm(false)
            .setDormId(dormId)
            .addTags(10)
            .addTags(999)
            .build()
        val dormMate = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800000003")
            .setName("寝室新导入室友")
            .setIsFromDorm(true)
            .setDormId(dormId)
            .addTags(999)
            .build()
        val outsider = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800000009")
            .setName("班长")
            .setIsFromDorm(false)
            .addTags(10)
            .build()

        val initial = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000001").build())
            .addOtherUsers(manualMate)
            .addOtherUsers(dormMate)
            .addOtherUsers(outsider)
            .addTagsLibrary(OtherUserTagType.newBuilder().setId(10).setName("同学").build())
            .addTagsLibrary(OtherUserTagType.newBuilder().setId(999).setName("寝室·302").build())
            .putFaceRecognitionConfigures(
                "13800000002",
                ChaoxingFaceRecognitionConfigure.newBuilder()
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("f_manual").build())
                    .build()
            )
            .putFaceRecognitionConfigures(
                "13800000003",
                ChaoxingFaceRecognitionConfigure.newBuilder()
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("f_dorm").build())
                    .build()
            )
            .setDormState(
                DormLocalState.newBuilder()
                    .setDormId(dormId)
                    .setDormName("302")
                    .setMembershipStatus(DormRules.STATUS_ACTIVE)
                    .setRoomKeyB64(DormCrypto.encodeRoomKey(roomKey))
                    .setManagedTagId(999)
                    .setMembershipEpoch(8L)
                    .putSyncedAccountPhones("acc_manual", "13800000002")
                    .putSyncedAccountPhones("acc_dorm", "13800000003")
                    .build()
            )
            .build()

        val (cleaned, removedPhones) = applyDormExitCleanup(initial, dormId)

        assertEquals(setOf("13800000003"), removedPhones)
        assertEquals(listOf("13800000002", "13800000009"), cleaned.otherUsersList.map { it.phoneNumber })
        assertEquals(listOf(10), cleaned.tagsLibraryList.map { it.id })
        assertFalse(cleaned.faceRecognitionConfiguresMap.containsKey("13800000003"))
        assertTrue(cleaned.faceRecognitionConfiguresMap.containsKey("13800000002"))

        val keptManual = cleaned.otherUsersList.first { it.phoneNumber == "13800000002" }
        assertEquals("", keptManual.dormId)
        assertEquals(listOf(10), keptManual.tagsList)

        assertEquals(DormRules.STATUS_NONE, cleaned.dormState.membershipStatus)
        assertEquals("", cleaned.dormState.dormId)
        assertEquals("", cleaned.dormState.roomKeyB64)
        assertEquals(0, cleaned.dormState.managedTagId)
        assertEquals(0L, cleaned.dormState.membershipEpoch)
        assertTrue(cleaned.dormState.syncedAccountPhonesMap.isEmpty())
    }

    @Test
    fun `ensureDormTagInStore creates and updates managed dorm tag`() {
        val base = ChaoxingSignFakerDataStore.getDefaultInstance()
        val (created, tagId) = ensureDormTagInStore(base, "302") { 500_001 }
        assertEquals(500_001, tagId)
        assertEquals("寝室·302", created.tagsLibraryList.first().name)

        val (renamed, sameId) = ensureDormTagInStore(created, "302旗舰")
        assertEquals(500_001, sameId)
        assertEquals("寝室·302旗舰", renamed.tagsLibraryList.first().name)
    }

    @Test
    fun `partitionVerifiedAccounts fails closed when maskedPhone or phoneHash is blank`() {
        val roomKey = DormCrypto.generateRoomKey()
        val dormId = "dorm_0123456789abcdef01234567"
        val phone = "13800001111"
        val phoneHash = DormCrypto.computePhoneHash(roomKey, dormId, phone)
        val payload = DormAccountPayload(
            phoneNumber = phone,
            encryptedPassword = "enc",
            userName = "张三"
        )

        val blankMask = DormDecryptedAccount(
            accountId = "acc_blank_mask",
            ownerMemberId = null,
            sourceType = DormRules.SOURCE_PREIMPORTED,
            displayName = "张三",
            expectedMaskedPhone = "",
            expectedPhoneHash = phoneHash,
            payloadVersion = 1L,
            payload = payload
        )
        val blankHash = DormDecryptedAccount(
            accountId = "acc_blank_hash",
            ownerMemberId = null,
            sourceType = DormRules.SOURCE_PREIMPORTED,
            displayName = "张三",
            expectedMaskedPhone = DormCrypto.maskPhoneNumber(phone),
            expectedPhoneHash = "   ",
            payloadVersion = 1L,
            payload = payload
        )

        val (verified, failures) = partitionVerifiedAccounts(
            roomKey = roomKey,
            dormId = dormId,
            myPhoneNumber = "13800009999",
            accounts = listOf(blankMask, blankHash)
        )
        assertTrue(verified.isEmpty())
        assertEquals(setOf("acc_blank_mask", "acc_blank_hash"), failures.map { it.accountId }.toSet())
    }

    @Test
    fun `markUserAsDormSynced preserves custom nickname of pre-existing manual roommate`() {
        val manualUser = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800002222")
            .setName("我的自定义备注")
            .setIsFromDorm(false)
            .build()
        val base = ChaoxingSignFakerDataStore.newBuilder()
            .addOtherUsers(manualUser)
            .build()

        val updated = markUserAsDormSynced(
            data = base,
            phoneNumber = "13800002222",
            dormId = "dorm_0123456789abcdef01234567",
            managedTagId = 777,
            displayName = "远端覆盖名",
            allowedFaceObjectIds = emptyList(),
            isNewlyImported = false
        )
        val resultUser = updated.otherUsersList.single()
        assertFalse(resultUser.isFromDorm)
        assertEquals("我的自定义备注", resultUser.name)
        assertEquals(listOf(777), resultUser.tagsList)
    }

    @Test
    fun `removing isFromDorm user resets membershipEpoch for auto recovery`() {
        val dormMate = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800003333")
            .setName("寝室室友")
            .setIsFromDorm(true)
            .setDormId("dorm_0123456789abcdef01234567")
            .build()
        val manualMate = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800004444")
            .setName("手动室友")
            .setIsFromDorm(false)
            .build()
        val base = ChaoxingSignFakerDataStore.newBuilder()
            .addOtherUsers(dormMate)
            .addOtherUsers(manualMate)
            .setDormState(DormLocalState.newBuilder().setMembershipEpoch(12L).build())
            .build()

        val afterRemoveManual = io.starsign.app.data.otheruser.removeUser(base, "13800004444")
        assertEquals(12L, afterRemoveManual.dormState.membershipEpoch)

        val afterRemoveDorm = io.starsign.app.data.otheruser.removeUser(base, "13800003333")
        assertEquals(0L, afterRemoveDorm.dormState.membershipEpoch)
    }
}
