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
import io.starsign.app.logging.DiagnosticLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.random.Random

internal data class DormDecryptedRoommate(
    val memberId: String,
    val displayName: String,
    val expectedMaskedPhone: String,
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
 * - 通过 memberId -> phoneNumber 精准映射清理离群室友，绝不误删暂时未解密或旧密钥版本的在群室友
 * - 同步前强制校验明文手机号脱敏值与服务端 maskedPhone 一致，防恶意室友劫持本地其他账号
 * - 先裁剪室友已撤销的旧人脸再下载新人脸，确保更换人脸时不被 MAX_FACE_IMAGES 配额阻塞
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
        activeMemberIds: Set<String>,
        roommates: List<DormDecryptedRoommate>,
        hasUnresolvedActiveMembers: Boolean = false
    ): DormSyncReport {
        val tagId = ensureManagedDormTag(dormName)
        // 先完成手机号必填与脱敏尾号一致性校验，再将通过校验的手机号纳入在群集合，防止恶意室友阻断离群清理
        val (verifiedRoommates, preCheckFailures) = partitionVerifiedRoommates(roommates, myPhoneNumber)
        preCheckFailures.forEach { failure ->
            DormDiagnosticLog.logSync(
                message = "室友账号前置校验被拦截: ${failure.message}",
                level = DiagnosticLevel.WARN,
                dormId = dormId,
                fields = mapOf(
                    "targetMemberId" to failure.memberId,
                    "maskedName" to DormDiagnosticLog.maskName(failure.displayName)
                )
            )
        }
        val currentDecryptedPhones = verifiedRoommates.mapTo(HashSet()) { it.payload.phoneNumber }
        val effectiveHasUnresolved = hasUnresolvedActiveMembers || preCheckFailures.isNotEmpty()

        // 1) 精准清理已不在服务端成员列表中的离群成员账号（绝不误删在群但暂未解密的室友）
        var removedPhones = emptySet<String>()
        dataStore.updateData { current ->
            val (updated, removed) = removeDepartedDormMembers(
                data = current,
                dormId = dormId,
                activeMemberIds = activeMemberIds,
                currentDecryptedPhones = currentDecryptedPhones,
                hasUnresolvedActiveMembers = effectiveHasUnresolved
            )
            removedPhones = removed
            updated
        }
        removedPhones.forEach { ChaoxingHttpRequesterPool.invalidate(it) }
        if (removedPhones.isNotEmpty()) {
            ChaoxingFaceHelper.storedFaceRecognitionImages.invalidate()
        }

        // 2) 顺序同步每个活跃室友账号并做原地去重，避免瞬间并发登录触发超星风控
        var syncedCount = 0
        var newlyImportedCount = 0
        val failures = preCheckFailures.toMutableList()
        val updatedPayloadVersions = LinkedHashMap<String, Long>()
        val syncedMemberPhones = LinkedHashMap<String, String>()
        var hasPerformedNetworkLogin = false
        var hasModifiedFaceConfig = false

        for (roommate in verifiedRoommates) {
            val payload = roommate.payload
            val sanitizedFaceIds = ChaoxingFaceHelper.sanitizeFaceObjectIds(payload.faceObjectIds)

            val memberOutcome = runCatching {
                val snapshot = dataStore.data.first()
                val existing = snapshot.otherUsersList.firstOrNull { it.phoneNumber == payload.phoneNumber }
                val isLocalSessionFresh = isExistingSessionUpToDate(
                    context = context,
                    snapshot = snapshot,
                    existing = existing,
                    payload = payload,
                    sanitizedFaceIds = sanitizedFaceIds
                )

                if (isLocalSessionFresh) {
                    dataStore.updateData { current ->
                        markUserAsDormSynced(
                            data = current,
                            phoneNumber = payload.phoneNumber,
                            dormId = dormId,
                            managedTagId = tagId,
                            displayName = payload.userName.ifBlank { roommate.displayName },
                            allowedFaceObjectIds = sanitizedFaceIds,
                            isClearObsoleteSession = true
                        )
                    }
                    hasModifiedFaceConfig = true
                    syncedCount++
                    updatedPayloadVersions[roommate.memberId] = roommate.payloadVersion
                    syncedMemberPhones[roommate.memberId] = payload.phoneNumber
                    return@runCatching
                }

                // 关键：仅对已归属当前寝室的本地记录在重登前裁剪旧人脸（腾出 MAX_FACE_IMAGES 配额），
                // 绝不在验密前修改非寝室手动账号的人脸配置
                if (existing != null && existing.isFromDorm && existing.dormId == dormId) {
                    dataStore.updateData { current ->
                        trimUnsharedFaceImagesInStore(current, payload.phoneNumber, sanitizedFaceIds)
                    }
                    hasModifiedFaceConfig = true
                }

                if (hasPerformedNetworkLogin) {
                    delay(250L)
                }
                val sharedEntity = ChaoxingOtherUserSharedEntity(
                    phoneNumber = payload.phoneNumber,
                    encryptedPassword = payload.encryptedPassword,
                    userName = payload.userName.ifBlank { roommate.displayName },
                    faceObjectIds = sanitizedFaceIds,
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
                            allowedFaceObjectIds = sanitizedFaceIds,
                            isClearObsoleteSession = true
                        )
                    }
                    hasModifiedFaceConfig = true
                    syncedCount++
                    updatedPayloadVersions[roommate.memberId] = roommate.payloadVersion
                    syncedMemberPhones[roommate.memberId] = payload.phoneNumber
                } else {
                    val failureErr = importResult.exceptionOrNull()
                    val reason = failureErr?.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "账号登录验证失败"
                    DormDiagnosticLog.logSync(
                        message = "同步室友超星账号登录失败",
                        level = DiagnosticLevel.WARN,
                        dormId = dormId,
                        fields = mapOf(
                            "targetMemberId" to roommate.memberId,
                            "maskedName" to DormDiagnosticLog.maskName(roommate.displayName),
                            "exceptionType" to (failureErr?.javaClass?.simpleName ?: ""),
                            "reason" to DormDiagnosticLog.sanitizeDormErrorReason(reason)
                        )
                    )
                    failures.add(
                        DormMemberSyncFailure(
                            memberId = roommate.memberId,
                            displayName = roommate.displayName,
                            message = reason
                        )
                    )
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }

            memberOutcome.exceptionOrNull()?.let { unexpected ->
                DormDiagnosticLog.logSync(
                    message = "室友账号同步过程发生异常",
                    level = DiagnosticLevel.WARN,
                    dormId = dormId,
                    fields = mapOf(
                        "targetMemberId" to roommate.memberId,
                        "maskedName" to DormDiagnosticLog.maskName(roommate.displayName),
                        "exceptionType" to unexpected.javaClass.simpleName,
                        "reason" to DormDiagnosticLog.sanitizeDormErrorReason(unexpected)
                    )
                )
                failures.add(
                    DormMemberSyncFailure(
                        memberId = roommate.memberId,
                        displayName = roommate.displayName,
                        message = unexpected.message?.takeIf { it.isNotBlank() } ?: "室友账号同步异常"
                    )
                )
            }
        }

        if (hasModifiedFaceConfig) {
            ChaoxingFaceHelper.storedFaceRecognitionImages.invalidate()
        }

        // 3) 持久化活跃成员映射与已同步版本号（保留暂未解密的在群成员映射，避免下次被误判）
        dataStore.updateData { current ->
            val mergedMemberPhones = LinkedHashMap<String, String>()
            current.dormState.syncedMemberPhonesMap.forEach { (mid, phone) ->
                if (mid in activeMemberIds && phone.isNotBlank()) {
                    mergedMemberPhones[mid] = phone
                }
            }
            mergedMemberPhones.putAll(syncedMemberPhones)

            val mergedVersions = LinkedHashMap<String, Long>()
            current.dormState.syncedMemberPayloadVersionsMap.forEach { (mid, ver) ->
                if (mid in activeMemberIds) {
                    mergedVersions[mid] = ver
                }
            }
            mergedVersions.putAll(updatedPayloadVersions)

            val nextDormState = current.dormState.toBuilder()
                .clearSyncedMemberPhones()
                .putAllSyncedMemberPhones(mergedMemberPhones)
                .clearSyncedPhoneNumbers()
                .addAllSyncedPhoneNumbers(mergedMemberPhones.values.toSet().sorted())
                .clearSyncedMemberPayloadVersions()
                .putAllSyncedMemberPayloadVersions(mergedVersions)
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

    /** 即使本机暂未解出当前版本寝室密钥，也按服务端成员名单精准清理已离群室友账号。 */
    suspend fun removeDepartedMembersOnly(
        dormId: String,
        activeMemberIds: Set<String>
    ): Int {
        var removedPhones = emptySet<String>()
        dataStore.updateData { current ->
            val (updated, removed) = removeDepartedDormMembers(
                data = current,
                dormId = dormId,
                activeMemberIds = activeMemberIds,
                currentDecryptedPhones = emptySet(),
                hasUnresolvedActiveMembers = true
            )
            removedPhones = removed
            updated
        }
        removedPhones.forEach { ChaoxingHttpRequesterPool.invalidate(it) }
        if (removedPhones.isNotEmpty()) {
            ChaoxingFaceHelper.storedFaceRecognitionImages.invalidate()
        }
        return removedPhones.size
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
        if (removedPhones.isNotEmpty()) {
            ChaoxingFaceHelper.storedFaceRecognitionImages.invalidate()
        }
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
        payload: DormAccountPayload,
        sanitizedFaceIds: List<String>
    ): Boolean {
        if (existing == null) return false
        if (existing.isObsoleteSession || existing.cookiesCount == 0) return false
        val normalizedPwd = payload.encryptedPassword.replace(" ", "+")
        if (existing.password != normalizedPwd) return false
        if (!payload.deviceCode.isNullOrBlank() && existing.deviceCode != payload.deviceCode.trim()) return false
        if (!payload.uniqueId.isNullOrBlank() && existing.uniqueId != payload.uniqueId.trim()) return false
        if (!payload.deviceModel.isNullOrBlank() && existing.deviceModel != payload.deviceModel.trim()) return false

        val localFaces = snapshot.faceRecognitionConfiguresMap[payload.phoneNumber]?.imagesList.orEmpty()
        return sanitizedFaceIds.all { objectId ->
            val hasRecord = localFaces.any { it.objectId == objectId }
            val file = ChaoxingFaceHelper.getFaceImageFile(context, objectId)
            hasRecord && file.isFile && file.length() > 0L
        }
    }
}

/** 同步前前置校验室友手机号必填、不与本机主账号冲突且脱敏形态匹配服务端档案，拦截恶意替换与清理阻断。 */
internal fun partitionVerifiedRoommates(
    roommates: List<DormDecryptedRoommate>,
    myPhoneNumber: String
): Pair<List<DormDecryptedRoommate>, List<DormMemberSyncFailure>> {
    val verified = ArrayList<DormDecryptedRoommate>(roommates.size)
    val failures = ArrayList<DormMemberSyncFailure>()
    for (roommate in roommates) {
        val phone = roommate.payload.phoneNumber.trim()
        when {
            phone.isEmpty() -> {
                failures.add(
                    DormMemberSyncFailure(
                        memberId = roommate.memberId,
                        displayName = roommate.displayName,
                        message = "室友账号密文缺少手机号，已拦截同步"
                    )
                )
            }

            myPhoneNumber.isNotBlank() && phone == myPhoneNumber -> {
                failures.add(
                    DormMemberSyncFailure(
                        memberId = roommate.memberId,
                        displayName = roommate.displayName,
                        message = "室友账号手机号与本机主账号冲突，已拦截同步"
                    )
                )
            }

            roommate.expectedMaskedPhone.isNotBlank() &&
                DormCrypto.maskPhoneNumber(phone) != roommate.expectedMaskedPhone -> {
                failures.add(
                    DormMemberSyncFailure(
                        memberId = roommate.memberId,
                        displayName = roommate.displayName,
                        message = "账号手机号与室友身份脱敏尾号不一致，已拦截同步"
                    )
                )
            }

            else -> verified.add(roommate)
        }
    }
    return verified to failures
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

/** 按最新允许共享的人脸清单裁剪本地指定室友的失效旧人脸配置（不触碰主账号配置）。 */
internal fun trimUnsharedFaceImagesInStore(
    data: ChaoxingSignFakerDataStore,
    phoneNumber: String,
    allowedFaceObjectIds: List<String>
): ChaoxingSignFakerDataStore {
    if (phoneNumber.isBlank() || phoneNumber == data.loginSession.phoneNumber) return data
    val existingFaceConfig = data.faceRecognitionConfiguresMap[phoneNumber] ?: return data
    val allowedSet = allowedFaceObjectIds.toSet()
    val retained = existingFaceConfig.imagesList.filter { it.objectId in allowedSet }
    if (retained.size == existingFaceConfig.imagesCount) return data

    val builder = data.toBuilder()
    if (retained.isEmpty()) {
        builder.removeFaceRecognitionConfigures(phoneNumber)
    } else {
        builder.putFaceRecognitionConfigures(
            phoneNumber,
            ChaoxingFaceRecognitionConfigure.newBuilder().addAllImages(retained).build()
        )
    }
    return builder.build()
}

/** 原地为已导入或去重合并后的室友打上寝室归属、防二次转发标记及寝室标签，并按最新共享清单裁剪人脸照片索引。 */
internal fun markUserAsDormSynced(
    data: ChaoxingSignFakerDataStore,
    phoneNumber: String,
    dormId: String,
    managedTagId: Int,
    displayName: String,
    allowedFaceObjectIds: List<String>,
    isClearObsoleteSession: Boolean = false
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
            if (isClearObsoleteSession) {
                setIsObsoleteSession(false)
            }
        }
        .clearTags()
        .addAllTags(nextTags)
        .build()

    val withUpdatedUser = data.toBuilder().setOtherUsers(index, updatedUser).build()
    return trimUnsharedFaceImagesInStore(withUpdatedUser, phoneNumber, allowedFaceObjectIds)
}

/**
 * 精准清理已离开或被移出寝室的成员账号：
 * - 优先使用 dormState.syncedMemberPhones（memberId -> phoneNumber）仅删除已不在 activeMemberIds 中的离群成员，
 *   彻底避免因单次解密失败或旧 keyVersion 暂未重传而误删仍在寝室中的室友。
 * - 若为旧版升级（syncedMemberPhones 为空），仅在所有在群成员均成功解密时按手机号兜底清理。
 */
internal fun removeDepartedDormMembers(
    data: ChaoxingSignFakerDataStore,
    dormId: String,
    activeMemberIds: Set<String>,
    currentDecryptedPhones: Set<String> = emptySet(),
    hasUnresolvedActiveMembers: Boolean = false
): Pair<ChaoxingSignFakerDataStore, Set<String>> {
    val memberPhonesMap = data.dormState.syncedMemberPhonesMap
    val phonesToRemove = LinkedHashSet<String>()
    val loginPhone = data.loginSession.phoneNumber

    if (memberPhonesMap.isNotEmpty()) {
        val stillActivePhones = LinkedHashSet<String>(currentDecryptedPhones)
        memberPhonesMap.forEach { (mid, phone) ->
            if (mid in activeMemberIds && phone.isNotBlank()) {
                stillActivePhones.add(phone)
            }
        }
        memberPhonesMap.forEach { (mid, phone) ->
            if (mid !in activeMemberIds && phone.isNotBlank() && phone !in stillActivePhones && phone != loginPhone) {
                phonesToRemove.add(phone)
            }
        }
        // 当全部在群成员都已解析完成时，顺带回收历史上未记录 memberId 的孤儿寝室账号
        if (!hasUnresolvedActiveMembers && dormId.isNotEmpty()) {
            data.otherUsersList.forEach { user ->
                if (user.dormId == dormId && user.phoneNumber !in stillActivePhones && user.phoneNumber != loginPhone) {
                    phonesToRemove.add(user.phoneNumber)
                }
            }
        }
    } else if (!hasUnresolvedActiveMembers) {
        val trackedPhones = data.dormState.syncedPhoneNumbersList.toSet()
        data.otherUsersList.forEach { user ->
            val isBelongingToDorm = user.phoneNumber in trackedPhones ||
                (dormId.isNotEmpty() && user.dormId == dormId)
            if (isBelongingToDorm && user.phoneNumber !in currentDecryptedPhones && user.phoneNumber != loginPhone) {
                phonesToRemove.add(user.phoneNumber)
            }
        }
    }

    val departedMemberIds = memberPhonesMap.keys.filter { it !in activeMemberIds }
    if (phonesToRemove.isEmpty() && departedMemberIds.isEmpty()) {
        return data to emptySet()
    }

    val retainedUsers = data.otherUsersList.filterNot { it.phoneNumber in phonesToRemove }
    val dormBuilder = data.dormState.toBuilder()
    departedMemberIds.forEach { mid ->
        dormBuilder.removeSyncedMemberPhones(mid)
        dormBuilder.removeSyncedMemberPayloadVersions(mid)
    }
    if (phonesToRemove.isNotEmpty()) {
        val retainedPhones = data.dormState.syncedPhoneNumbersList.filterNot { it in phonesToRemove }
        dormBuilder.clearSyncedPhoneNumbers().addAllSyncedPhoneNumbers(retainedPhones)
    }

    val builder = data.toBuilder()
        .clearOtherUsers()
        .addAllOtherUsers(retainedUsers)
        .setDormState(dormBuilder.build())
    phonesToRemove.forEach { phone ->
        if (phone != loginPhone) {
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
    val trackedPhones = LinkedHashSet<String>(data.dormState.syncedPhoneNumbersList).apply {
        addAll(data.dormState.syncedMemberPhonesMap.values)
    }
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
        .setMembershipStatus(DormRules.STATUS_NONE)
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
