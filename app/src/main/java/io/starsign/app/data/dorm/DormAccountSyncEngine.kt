package io.starsign.app.data.dorm

import android.content.Context
import androidx.datastore.core.DataStore
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.api.ChaoxingHttpRequesterPool
import io.starsign.app.api.ChaoxingOtherUserHelper
import io.starsign.app.datastore.ChaoxingFaceRecognitionConfigure
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.DormLocalState
import io.starsign.app.datastore.OtherUserTagType
import io.starsign.app.entity.ChaoxingOtherUserSharedEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.random.Random

internal data class DormDecryptedRoommate(
    val memberId: String,
    val displayName: String,
    val payloadVersion: Long,
    val payload: DormAccountPayload
)

internal data class DormMemberSyncFailure(
    val memberId: String,
    val displayName: String,
    val message: String
)

internal data class DormSyncReport(
    val syncedCount: Int = 0,
    val newlyImportedCount: Int = 0,
    val removedCount: Int = 0,
    val failedMembers: List<DormMemberSyncFailure> = emptyList()
)

/**
 * 寝室账号池本地同步、按手机号去重与退出全清引擎：
 * - 自动维护寝室专属标签（便于签到页一键筛选整间寝室）
 * - 已存在且凭据/设备/人脸均一致的室友零网络请求原地合并去重
 * - 室友离寝或本人退寝/被移出时按选项 A 彻底清理寝室成员账号与对应缓存
 */
internal class DormAccountSyncEngine(
    private val context: Context,
    private val dataStore: DataStore<ChaoxingSignFakerDataStore>
) {
    suspend fun syncRoommates(
        dormId: String,
        dormName: String,
        myPhoneNumber: String,
        roommates: List<DormDecryptedRoommate>
    ): DormSyncReport {
        val tagId = ensureManagedDormTag(dormName)
        val filteredRoommates = roommates.filter {
            it.payload.phoneNumber.isNotBlank() && it.payload.phoneNumber != myPhoneNumber
        }
        val activePhones = filteredRoommates.map { it.payload.phoneNumber }.toSet()

        // 1) 清理已离开/被移出寝室的成员账号（选法 A）
        var removedPhones = emptySet<String>()
        dataStore.updateData { current ->
            val (updated, removed) = removeDepartedDormMembers(current, dormId, activePhones)
            removedPhones = removed
            updated
        }
        removedPhones.forEach { ChaoxingHttpRequesterPool.invalidate(it) }

        // 2) 顺序同步每个活跃室友账号并做原地去重，避免瞬间并发登录触发超星风控
        var syncedCount = 0
        var newlyImportedCount = 0
        val failures = mutableListOf<DormMemberSyncFailure>()
        val updatedPayloadVersions = LinkedHashMap<String, Long>()
        var hasPerformedNetworkLogin = false

        for (roommate in filteredRoommates) {
            val payload = roommate.payload
            val snapshot = dataStore.data.first()
            val existing = snapshot.otherUsersList.firstOrNull { it.phoneNumber == payload.phoneNumber }
            val isLocalSessionFresh = isExistingSessionUpToDate(context, snapshot, existing, payload)

            if (isLocalSessionFresh) {
                dataStore.updateData { current ->
                    markUserAsDormSynced(
                        data = current,
                        phoneNumber = payload.phoneNumber,
                        dormId = dormId,
                        managedTagId = tagId,
                        displayName = payload.userName,
                        allowedFaceObjectIds = payload.faceObjectIds
                    )
                }
                syncedCount++
                updatedPayloadVersions[roommate.memberId] = roommate.payloadVersion
                continue
            }

            if (hasPerformedNetworkLogin) {
                delay(250L)
            }
            val sharedEntity = ChaoxingOtherUserSharedEntity(
                phoneNumber = payload.phoneNumber,
                encryptedPassword = payload.encryptedPassword,
                userName = payload.userName.ifBlank { roommate.displayName },
                faceObjectIds = payload.faceObjectIds,
                deviceCode = payload.deviceCode,
                uniqueId = payload.uniqueId,
                deviceModel = payload.deviceModel
            )
            val importResult = runCatching {
                ChaoxingOtherUserHelper.saveOtherUser(context, sharedEntity)
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }

            val isOk = importResult.isSuccess ||
                importResult.exceptionOrNull() is ChaoxingOtherUserHelper.AlreadyExistedOtherUserException

            if (isOk) {
                hasPerformedNetworkLogin = true
                if (existing == null) newlyImportedCount++
                dataStore.updateData { current ->
                    markUserAsDormSynced(
                        data = current,
                        phoneNumber = payload.phoneNumber,
                        dormId = dormId,
                        managedTagId = tagId,
                        displayName = payload.userName.ifBlank { roommate.displayName },
                        allowedFaceObjectIds = payload.faceObjectIds
                    )
                }
                syncedCount++
                updatedPayloadVersions[roommate.memberId] = roommate.payloadVersion
            } else {
                val reason = importResult.exceptionOrNull()?.message
                    ?.takeIf { it.isNotBlank() }
                    ?: "账号登录验证失败"
                failures.add(
                    DormMemberSyncFailure(
                        memberId = roommate.memberId,
                        displayName = roommate.displayName,
                        message = reason
                    )
                )
            }
        }

        // 3) 持久化已同步手机号集合与版本号映射
        dataStore.updateData { current ->
            val nextDormState = current.dormState.toBuilder()
                .clearSyncedPhoneNumbers()
                .addAllSyncedPhoneNumbers(activePhones.sorted())
                .clearSyncedMemberPayloadVersions()
                .putAllSyncedMemberPayloadVersions(updatedPayloadVersions)
                .setLastSyncTimestamp(System.currentTimeMillis())
                .build()
            current.toBuilder().setDormState(nextDormState).build()
        }

        return DormSyncReport(
            syncedCount = syncedCount,
            newlyImportedCount = newlyImportedCount,
            removedCount = removedPhones.size,
            failedMembers = failures
        )
    }

    /** 退出寝室或被移出寝室后按选法 A 一刀切清理全部寝室成员账号与寝室标签。 */
    suspend fun cleanupAfterDormExit(dormId: String): Int {
        var removedPhones = emptySet<String>()
        dataStore.updateData { current ->
            val (updated, removed) = applyDormExitCleanup(current, dormId)
            removedPhones = removed
            updated
        }
        removedPhones.forEach { ChaoxingHttpRequesterPool.invalidate(it) }
        return removedPhones.size
    }

    private suspend fun ensureManagedDormTag(dormName: String): Int {
        var resolvedTagId = 0
        dataStore.updateData { current ->
            val (updated, tagId) = ensureDormTagInStore(current, dormName)
            resolvedTagId = tagId
            updated
        }
        return resolvedTagId
    }

    private fun isExistingSessionUpToDate(
        context: Context,
        snapshot: ChaoxingSignFakerDataStore,
        existing: ChaoxingOtherUserSession?,
        payload: DormAccountPayload
    ): Boolean {
        if (existing == null) return false
        if (existing.isObsoleteSession || existing.cookiesCount == 0) return false
        val normalizedPwd = payload.encryptedPassword.replace(" ", "+")
        if (existing.password != normalizedPwd) return false
        if (!payload.deviceCode.isNullOrBlank() && existing.deviceCode != payload.deviceCode) return false
        if (!payload.uniqueId.isNullOrBlank() && existing.uniqueId != payload.uniqueId) return false
        if (!payload.deviceModel.isNullOrBlank() && existing.deviceModel != payload.deviceModel) return false

        val localFaces = snapshot.faceRecognitionConfiguresMap[payload.phoneNumber]?.imagesList.orEmpty()
        return payload.faceObjectIds.all { objectId ->
            val hasRecord = localFaces.any { it.objectId == objectId }
            val file = ChaoxingFaceHelper.getFaceImageFile(context, objectId)
            hasRecord && file.isFile && file.length() > 0L
        }
    }
}

private const val DORM_TAG_COLOR_ARGB = 0xFF3F51B5L

internal fun formatDormTagName(dormName: String): String {
    val clean = dormName.trim()
    if (clean.isEmpty()) return "寝室"
    val full = "寝室·$clean"
    return if (full.length <= 14) full else full.take(14)
}

/** 确保 DataStore 中存在并更新当前寝室专属标签，返回更新后快照与标签 ID。 */
internal fun ensureDormTagInStore(
    data: ChaoxingSignFakerDataStore,
    dormName: String,
    tagIdGenerator: () -> Int = { Random.nextInt(100_000, 21_20061215) }
): Pair<ChaoxingSignFakerDataStore, Int> {
    val expectedName = formatDormTagName(dormName)
    val existingId = data.dormState.managedTagId
    val existingIndex = if (existingId > 0) {
        data.tagsLibraryList.indexOfFirst { it.id == existingId }
    } else {
        -1
    }
    if (existingIndex >= 0) {
        val currentTag = data.tagsLibraryList[existingIndex]
        if (currentTag.name == expectedName) return data to existingId
        val updatedTag = currentTag.toBuilder().setName(expectedName).build()
        val updated = data.toBuilder()
            .setTagsLibrary(existingIndex, updatedTag)
            .build()
        return updated to existingId
    }

    val usedIds = data.tagsLibraryList.mapTo(HashSet()) { it.id }
    var newId = tagIdGenerator()
    while (newId <= 0 || newId in usedIds) {
        newId = tagIdGenerator()
    }
    val newTag = OtherUserTagType.newBuilder()
        .setId(newId)
        .setName(expectedName)
        .setColor(DORM_TAG_COLOR_ARGB)
        .build()
    val updated = data.toBuilder()
        .addTagsLibrary(newTag)
        .setDormState(data.dormState.toBuilder().setManagedTagId(newId).build())
        .build()
    return updated to newId
}

/** 原地为已导入或去重合并后的室友打上寝室归属、防二次转发标记及寝室标签，并按最新共享清单裁剪人脸照片索引。 */
internal fun markUserAsDormSynced(
    data: ChaoxingSignFakerDataStore,
    phoneNumber: String,
    dormId: String,
    managedTagId: Int,
    displayName: String,
    allowedFaceObjectIds: List<String>
): ChaoxingSignFakerDataStore {
    val index = data.otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
    if (index < 0) return data
    val currentUser = data.otherUsersList[index]
    val nextTags = LinkedHashSet(currentUser.tagsList)
    if (managedTagId > 0) {
        nextTags.add(managedTagId)
    }
    val updatedUser = currentUser.toBuilder()
        .setIsFromDorm(true)
        .setDormId(dormId)
        .apply {
            if (displayName.isNotBlank()) {
                setName(displayName)
            }
        }
        .clearTags()
        .addAllTags(nextTags)
        .build()

    val builder = data.toBuilder().setOtherUsers(index, updatedUser)
    // 若室友主动取消共享部分/全部人脸照片，同步裁剪本地对应该室友的人脸配置
    val existingFaceConfig = data.faceRecognitionConfiguresMap[phoneNumber]
    if (existingFaceConfig != null) {
        val allowedSet = allowedFaceObjectIds.toSet()
        val retained = existingFaceConfig.imagesList.filter { it.objectId in allowedSet }
        if (retained.size != existingFaceConfig.imagesCount) {
            if (retained.isEmpty()) {
                builder.removeFaceRecognitionConfigures(phoneNumber)
            } else {
                builder.putFaceRecognitionConfigures(
                    phoneNumber,
                    ChaoxingFaceRecognitionConfigure.newBuilder().addAllImages(retained).build()
                )
            }
        }
    }
    return builder.build()
}

/** 清理已退出或被移出寝室的成员账号（从 otherUsers 与人脸配置中移除）。 */
internal fun removeDepartedDormMembers(
    data: ChaoxingSignFakerDataStore,
    dormId: String,
    activeRoommatePhones: Set<String>
): Pair<ChaoxingSignFakerDataStore, Set<String>> {
    val trackedPhones = data.dormState.syncedPhoneNumbersList.toSet()
    val phonesToRemove = LinkedHashSet<String>()
    data.otherUsersList.forEach { user ->
        val belongsToDorm = user.phoneNumber in trackedPhones ||
            (dormId.isNotEmpty() && user.dormId == dormId)
        if (belongsToDorm && user.phoneNumber !in activeRoommatePhones) {
            phonesToRemove.add(user.phoneNumber)
        }
    }
    if (phonesToRemove.isEmpty()) return data to emptySet()

    val retainedUsers = data.otherUsersList.filterNot { it.phoneNumber in phonesToRemove }
    val builder = data.toBuilder()
        .clearOtherUsers()
        .addAllOtherUsers(retainedUsers)
    phonesToRemove.forEach { phone ->
        if (phone != data.loginSession.phoneNumber) {
            builder.removeFaceRecognitionConfigures(phone)
        }
    }
    return builder.build() to phonesToRemove
}

/**
 * 选法 A 退出全清：
 * 本人退出寝室或被移出寝室时，清除全部归属该寝室的代签成员（含入寝前曾手动添加过的同寝室友），
 * 移除寝室自动标签，并重置本地寝室状态（保留设备 E2EE 密钥身份以便日后重新加入）。
 */
internal fun applyDormExitCleanup(
    data: ChaoxingSignFakerDataStore,
    dormId: String
): Pair<ChaoxingSignFakerDataStore, Set<String>> {
    val targetDormId = dormId.ifBlank { data.dormState.dormId }
    val trackedPhones = data.dormState.syncedPhoneNumbersList.toSet()
    val managedTagId = data.dormState.managedTagId
    val phonesToRemove = LinkedHashSet<String>()

    data.otherUsersList.forEach { user ->
        val isDormUser = user.phoneNumber in trackedPhones ||
            user.isFromDorm ||
            (targetDormId.isNotEmpty() && user.dormId == targetDormId)
        if (isDormUser) {
            phonesToRemove.add(user.phoneNumber)
        }
    }

    val retainedUsers = data.otherUsersList
        .filterNot { it.phoneNumber in phonesToRemove }
        .map { user ->
            if (managedTagId > 0 && managedTagId in user.tagsList) {
                user.toBuilder()
                    .clearTags()
                    .addAllTags(user.tagsList.filterNot { it == managedTagId })
                    .build()
            } else {
                user
            }
        }

    val retainedTags = if (managedTagId > 0) {
        data.tagsLibraryList.filterNot { it.id == managedTagId }
    } else {
        data.tagsLibraryList
    }

    val preservedIdentity = DormLocalState.newBuilder()
        .setMemberId(data.dormState.memberId)
        .setAuthSecret(data.dormState.authSecret)
        .setEcPublicKeyB64(data.dormState.ecPublicKeyB64)
        .setEcPrivateKeyB64(data.dormState.ecPrivateKeyB64)
        .setIsAttachFacePhotos(data.dormState.isAttachFacePhotos)
        .setIsFacePreferenceInitialized(data.dormState.isFacePreferenceInitialized)
        .addAllSelectedFaceObjectIds(data.dormState.selectedFaceObjectIdsList)
        .setMembershipStatus("NONE")
        .build()

    val builder = data.toBuilder()
        .clearOtherUsers()
        .addAllOtherUsers(retainedUsers)
        .clearTagsLibrary()
        .addAllTagsLibrary(retainedTags)
        .setDormState(preservedIdentity)

    phonesToRemove.forEach { phone ->
        if (phone != data.loginSession.phoneNumber) {
            builder.removeFaceRecognitionConfigures(phone)
        }
    }
    return builder.build() to phonesToRemove
}
