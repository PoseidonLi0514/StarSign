package io.starsign.app.data.dorm

import io.starsign.app.api.ChaoxingFaceHelper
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

    @Test
    fun `ensureDormTagInStore creates and renames managed dorm tag`() {
        val base = ChaoxingSignFakerDataStore.getDefaultInstance()
        val (withTag, tagId) = ensureDormTagInStore(base, "5栋302") { 777 }
        assertEquals(777, tagId)
        assertEquals(777, withTag.dormState.managedTagId)
        assertEquals("寝室·5栋302", withTag.tagsLibraryList.single().name)

        val (renamed, sameId) = ensureDormTagInStore(withTag, "6栋101") { 888 }
        assertEquals(777, sameId)
        assertEquals("寝室·6栋101", renamed.tagsLibraryList.single().name)
    }

    @Test
    fun `markUserAsDormSynced preserves manual tags trims faces and clears obsolete flag`() {
        val existingUser = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800001111")
            .setName("旧名")
            .setIsObsoleteSession(true)
            .addTags(10)
            .build()
        val faces = ChaoxingFaceRecognitionConfigure.newBuilder()
            .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("face_1"))
            .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("face_2"))
            .build()
        val store = ChaoxingSignFakerDataStore.newBuilder()
            .addOtherUsers(existingUser)
            .putFaceRecognitionConfigures("13800001111", faces)
            .build()

        val updated = markUserAsDormSynced(
            data = store,
            phoneNumber = "13800001111",
            dormId = "dorm_1",
            managedTagId = 99,
            displayName = "小明",
            allowedFaceObjectIds = listOf("face_1"),
            isClearObsoleteSession = true
        )
        val user = updated.otherUsersList.single()
        assertTrue(user.isFromDorm)
        assertFalse(user.isObsoleteSession)
        assertEquals("dorm_1", user.dormId)
        assertEquals("小明", user.name)
        assertEquals(listOf(10, 99), user.tagsList)
        assertEquals(
            listOf("face_1"),
            updated.faceRecognitionConfiguresMap["13800001111"]?.imagesList?.map { it.objectId }
        )
    }

    @Test
    fun `trimUnsharedFaceImagesInStore frees quota before replacement download and protects login user`() {
        val oldFaces = ChaoxingFaceRecognitionConfigure.newBuilder()
            .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("old_1"))
            .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("old_2"))
            .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("old_3"))
            .build()
        val store = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13700000000"))
            .putFaceRecognitionConfigures("13800001111", oldFaces)
            .putFaceRecognitionConfigures("13700000000", oldFaces)
            .build()

        // 室友将 3 张旧人脸全部替换为 3 张新人脸：先裁剪后旧配额归零，saveOtherUser 才能正常下载新图
        val trimmed = trimUnsharedFaceImagesInStore(store, "13800001111", listOf("new_1", "new_2", "new_3"))
        assertFalse(trimmed.faceRecognitionConfiguresMap.containsKey("13800001111"))

        // 绝不误删当前主账号自身的人脸配置
        val untouchedMain = trimUnsharedFaceImagesInStore(store, "13700000000", emptyList())
        assertEquals(3, untouchedMain.faceRecognitionConfiguresMap["13700000000"]?.imagesCount)
    }

    @Test
    fun `applyDormExitCleanup removes all dorm members including previously manual ones and keeps outsiders`() {
        val customTag = OtherUserTagType.newBuilder().setId(10).setName("班委").build()
        val dormTag = OtherUserTagType.newBuilder().setId(99).setName("寝室·5栋302").build()
        val xiaoming = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800001111")
            .setName("小明")
            .addTags(10)
            .addTags(99)
            .setIsFromDorm(true)
            .setDormId("dorm_1")
            .build()
        val outsider = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13900002222")
            .setName("外班同学")
            .addTags(10)
            .setIsFromDorm(false)
            .build()
        val store = ChaoxingSignFakerDataStore.newBuilder()
            .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13700000000"))
            .addTagsLibrary(customTag)
            .addTagsLibrary(dormTag)
            .addOtherUsers(xiaoming)
            .addOtherUsers(outsider)
            .putFaceRecognitionConfigures(
                "13800001111",
                ChaoxingFaceRecognitionConfigure.newBuilder()
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("f1"))
                    .build()
            )
            .putFaceRecognitionConfigures(
                "13900002222",
                ChaoxingFaceRecognitionConfigure.newBuilder()
                    .addImages(ChaoxingFaceRecognitionImage.newBuilder().setObjectId("f2"))
                    .build()
            )
            .setDormState(
                DormLocalState.newBuilder()
                    .setMemberId("mem_self")
                    .setAuthSecret("sec_self")
                    .setEcPublicKeyB64("pub_self")
                    .setEcPrivateKeyB64("priv_self")
                    .setDormId("dorm_1")
                    .setDormName("5栋302")
                    .setMembershipStatus("ACTIVE")
                    .setManagedTagId(99)
                    .addSyncedPhoneNumbers("13800001111")
                    .putSyncedMemberPhones("mem_1", "13800001111")
                    .setRoomKeyB64("secret_room_key")
            )
            .build()

        val (cleaned, removedPhones) = applyDormExitCleanup(store, "dorm_1")
        assertEquals(setOf("13800001111"), removedPhones)
        assertEquals(listOf("13900002222"), cleaned.otherUsersList.map { it.phoneNumber })
        assertEquals(listOf(10), cleaned.tagsLibraryList.map { it.id })
        assertFalse(cleaned.faceRecognitionConfiguresMap.containsKey("13800001111"))
        assertTrue(cleaned.faceRecognitionConfiguresMap.containsKey("13900002222"))
        assertEquals("NONE", cleaned.dormState.membershipStatus)
        assertEquals("", cleaned.dormState.roomKeyB64)
        assertTrue(cleaned.dormState.syncedMemberPhonesMap.isEmpty())
        assertEquals("mem_self", cleaned.dormState.memberId)
        assertEquals("priv_self", cleaned.dormState.ecPrivateKeyB64)
    }

    @Test
    fun `removeDepartedDormMembers deletes departed member only and keeps undecrypted active roommate`() {
        val m1 = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800001111")
            .setIsFromDorm(true)
            .setDormId("dorm_1")
            .build()
        val m2Undecrypted = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800002222")
            .setIsFromDorm(true)
            .setDormId("dorm_1")
            .build()
        val m3Departed = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800003333")
            .setIsFromDorm(true)
            .setDormId("dorm_1")
            .build()
        val outsider = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13900009999")
            .setIsFromDorm(false)
            .build()
        val store = ChaoxingSignFakerDataStore.newBuilder()
            .addOtherUsers(m1)
            .addOtherUsers(m2Undecrypted)
            .addOtherUsers(m3Departed)
            .addOtherUsers(outsider)
            .setDormState(
                DormLocalState.newBuilder()
                    .setDormId("dorm_1")
                    .addSyncedPhoneNumbers("13800001111")
                    .addSyncedPhoneNumbers("13800002222")
                    .addSyncedPhoneNumbers("13800003333")
                    .putSyncedMemberPhones("mem_1", "13800001111")
                    .putSyncedMemberPhones("mem_2", "13800002222")
                    .putSyncedMemberPhones("mem_3", "13800003333")
            )
            .build()

        // 模拟密钥轮换后 mem_2 暂未重传（不在 currentDecryptedPhones 中但仍在 activeMemberIds 中），仅 mem_3 真离寝
        val (updated, removed) = removeDepartedDormMembers(
            data = store,
            dormId = "dorm_1",
            activeMemberIds = setOf("mem_1", "mem_2"),
            currentDecryptedPhones = setOf("13800001111"),
            hasUnresolvedActiveMembers = true
        )
        assertEquals(setOf("13800003333"), removed)
        assertEquals(
            listOf("13800001111", "13800002222", "13900009999"),
            updated.otherUsersList.map { it.phoneNumber }
        )
        assertEquals(
            mapOf("mem_1" to "13800001111", "mem_2" to "13800002222"),
            updated.dormState.syncedMemberPhonesMap
        )
    }

    @Test
    fun `removeDepartedDormMembers legacy fallback skips deletion when active members are unresolved`() {
        val m1 = ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber("13800001111")
            .setIsFromDorm(true)
            .setDormId("dorm_1")
            .build()
        val store = ChaoxingSignFakerDataStore.newBuilder()
            .addOtherUsers(m1)
            .setDormState(
                DormLocalState.newBuilder()
                    .setDormId("dorm_1")
                    .addSyncedPhoneNumbers("13800001111")
            )
            .build()

        val (updated, removed) = removeDepartedDormMembers(
            data = store,
            dormId = "dorm_1",
            activeMemberIds = setOf("mem_1"),
            currentDecryptedPhones = emptySet(),
            hasUnresolvedActiveMembers = true
        )
        assertTrue(removed.isEmpty())
        assertEquals(listOf("13800001111"), updated.otherUsersList.map { it.phoneNumber })
    }

    @Test
    fun `partitionVerifiedRoommates blocks spoofed phone before departure cleanup and sanitizes face ids`() {
        val validRoommate = DormDecryptedRoommate(
            memberId = "mem_1",
            displayName = "正常室友",
            expectedMaskedPhone = "138****1111",
            payloadVersion = 1L,
            payload = DormAccountPayload("13800001111", "pwd1", "正常室友")
        )
        val spoofedDeparted = DormDecryptedRoommate(
            memberId = "mem_2",
            displayName = "恶意室友",
            expectedMaskedPhone = "138****2222",
            payloadVersion = 1L,
            // 恶意室友试图填报已离寝 mem_3 的手机号以阻断其清理
            payload = DormAccountPayload("13800003333", "pwd2", "冒充")
        )
        val conflictSelf = DormDecryptedRoommate(
            memberId = "mem_4",
            displayName = "同号冲突",
            expectedMaskedPhone = "137****0000",
            payloadVersion = 1L,
            payload = DormAccountPayload("13700000000", "pwd4", "冲突")
        )

        val (verified, failures) = partitionVerifiedRoommates(
            roommates = listOf(validRoommate, spoofedDeparted, conflictSelf),
            myPhoneNumber = "13700000000"
        )
        assertEquals(listOf("mem_1"), verified.map { it.memberId })
        assertEquals(setOf("mem_2", "mem_4"), failures.map { it.memberId }.toSet())

        // 验证离寝 mem_3 不会被恶意室友 mem_2 填报的 13800003333 阻断清理
        val store = ChaoxingSignFakerDataStore.newBuilder()
            .addOtherUsers(
                ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13800001111").setIsFromDorm(true).setDormId("dorm_1")
            )
            .addOtherUsers(
                ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13800003333").setIsFromDorm(true).setDormId("dorm_1")
            )
            .setDormState(
                DormLocalState.newBuilder()
                    .setDormId("dorm_1")
                    .putSyncedMemberPhones("mem_1", "13800001111")
                    .putSyncedMemberPhones("mem_3", "13800003333")
            )
            .build()
        val verifiedPhones = verified.mapTo(HashSet()) { it.payload.phoneNumber }
        val (cleaned, removed) = removeDepartedDormMembers(
            data = store,
            dormId = "dorm_1",
            activeMemberIds = setOf("mem_1", "mem_2"),
            currentDecryptedPhones = verifiedPhones,
            hasUnresolvedActiveMembers = true
        )
        assertEquals(setOf("13800003333"), removed)
        assertEquals(listOf("13800001111"), cleaned.otherUsersList.map { it.phoneNumber })

        // 人脸照片 ID 清洗：拦截空串、路径穿越、URL 注入并按 MAX_FACE_IMAGES 去重截断
        val sanitized = ChaoxingFaceHelper.sanitizeFaceObjectIds(
            listOf("", "  ", "../evil", "a/b", "id?x=1", "f1", "f2", "f1", "f3", "f4", "f5", "f6")
        )
        assertEquals(listOf("f1", "f2", "f3", "f4", "f5"), sanitized)
    }
}
