package io.starsign.app.data.dorm

import android.content.Context
import androidx.datastore.core.DataStore
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.api.ChaoxingHttpRequesterPool
import io.starsign.app.api.ChaoxingOtherUserHelper
import io.starsign.app.datastore.ChaoxingFaceRecognitionConfigure
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.OtherUserTagType
import io.starsign.app.entity.ChaoxingOtherUserSharedEntity
import io.starsign.app.logging.DiagnosticLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.random.Random

internal data class DormDecryptedAccount(
    val accountId: String,
    val ownerMemberId: String?,
    val sourceType: String,
    val displayName: String,
    val expectedMaskedPhone: String,
    val expectedPhoneHash: String,
    val payloadVersion: Long,
    val payload: DormAccountPayload
)

internal data class DormAccountSyncFailure(
    val accountId: String,
    val displayName: String,
    val message: String
)

internal data class DormSyncReport(
    val syncedCount: Int = 0,
    val newlyImportedCount: Int = 0,
    val removedCount: Int = 0,
    val failedAccounts: List<DormAccountSyncFailure> = emptyList()
)

/**
 * 寝室共享账号池本地同步与来源区分清理引擎（v2）：
 * - 遍历统一 `accounts` 池完成验密导入/原地刷新并维护寝室专属标签；
 * - 强制校验解密手机号与服务端 `maskedPhone` 及 `phoneHash` 双重一致，防止跨槽位或恶意手机号替换；
 * - 严格维护 `isFromDorm` 来源不变量：
 *   - `isFromDorm == true`：仅由寝室首次导入的新账号，离群或退寝时自动删除账号及人脸缓存；
 *   - `isFromDorm == false`：入寝前已手动扫码加过的本地账号，永不覆写为 `true`，离群或退寝时仅摘除寝室标签，完整保留原账号。
 */
internal class DormAccountSyncEngine(
    private val context: Context,
    private val dataStore: DataStore<ChaoxingSignFakerDataStore>
) {
    suspend fun syncAccounts(
        dormId: String,
        dormName: String,
        roomKey: ByteArray,
        myPhoneNumber: String,
        activeAccountIds: Set<String>,
        decryptedAccounts: List<DormDecryptedAccount>,
        hasUnresolvedActiveAccounts: Boolean = false
    ): DormSyncReport {
        val tagId = ensureManagedDormTag(dormName)
        val (verifiedAccounts, preCheckFailures) = partitionVerifiedAccounts(
            accounts = decryptedAccounts,
            roomKey = roomKey,
            dormId = dormId,
            myPhoneNumber = myPhoneNumber
        )
        preCheckFailures.forEach { failure ->
            DormDiagnosticLog.logSync(
                message = "寝室账号前置校验被拦截: ${failure.message}",
                level = DiagnosticLevel.WARN,
                dormId = dormId,
                fields = mapOf(
                    "accountId" to failure.accountId,
                    "maskedName" to DormDiagnosticLog.maskName(failure.displayName)
                )
            )
        }
        val currentDecryptedPhones = verifiedAccounts.mapTo(HashSet()) { it.payload.phoneNumber.trim() }
        val effectiveHasUnresolved = hasUnresolvedActiveAccounts || preCheckFailures.isNotEmpty()

        // 1) 按 accountId -> phone 映射精准清理已从账号池移除的槽位（来源区分：仅删 isFromDorm == true）
        var removedPhones = emptySet<String>()
        dataStore.updateData { current ->
            val (updated, removed) = removeDepartedDormAccounts(
                data = current,
                dormId = dormId,
                activeAccountIds = activeAccountIds,
                currentDecryptedPhones = currentDecryptedPhones,
                hasUnresolvedActiveAccounts = effectiveHasUnresolved
            )
            removedPhones = removed
            updated
        }
        removedPhones.forEach { ChaoxingHttpRequesterPool.invalidate(it) }
        if (removedPhones.isNotEmpty()) {
            ChaoxingFaceHelper.storedFaceRecognitionImages.invalidate()
        }

        // 2) 顺序同步每个活跃账号（跳过已最新条目，避免高频重登触发超星风控）
        var syncedCount = 0
        var newlyImportedCount = 0
        val failures = preCheckFailures.toMutableList()
        val updatedVersions = LinkedHashMap<String, Long>()
        val syncedAccountPhones = LinkedHashMap<String, String>()
        var hasPerformedNetworkLogin = false
        var hasModifiedFaceConfig = false

        for (account in verifiedAccounts) {
            val payload = account.payload
            val phone = payload.phoneNumber.trim()
            val sanitizedFaceIds = ChaoxingFaceHelper.sanitizeFaceObjectIds(payload.faceObjectIds)

            val outcome = runCatching {
                val snapshot = dataStore.data.first()
                val existing = snapshot.otherUsersList.firstOrNull { it.phoneNumber.trim() == phone }
                val isNewlyImported = existing == null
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
                            phoneNumber = phone,
                            dormId = dormId,
                            managedTagId = tagId,
                            displayName = payload.userName.ifBlank { account.displayName },
                            allowedFaceObjectIds = sanitizedFaceIds,
                            isNewlyImported = false,
                            isClearObsoleteSession = true
                        )
                    }
                    hasModifiedFaceConfig = true
                    syncedCount++
                    updatedVersions[account.accountId] = account.payloadVersion
                    syncedAccountPhones[account.accountId] = phone
                    return@runCatching
                }

                if (hasPerformedNetworkLogin) {
                    delay(250L)
                }
                val sharedEntity = ChaoxingOtherUserSharedEntity(
                    phoneNumber = phone,
                    encryptedPassword = payload.encryptedPassword,
                    userName = payload.userName.ifBlank { account.displayName },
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

                val isAlreadyExisted =
                    importResult.exceptionOrNull() is ChaoxingOtherUserHelper.AlreadyExistedOtherUserException
                val isOk = importResult.isSuccess || isAlreadyExisted

                if (isOk) {
                    hasPerformedNetworkLogin = true
                    // 若并发期间该账号已由本地手动扫码写入（AlreadyExisted），绝不将其覆写为 isFromDorm = true
                    val isEffectiveNewlyImported = isNewlyImported && !isAlreadyExisted
                    if (isEffectiveNewlyImported) newlyImportedCount++
                    dataStore.updateData { current ->
                        markUserAsDormSynced(
                            data = current,
                            phoneNumber = phone,
                            dormId = dormId,
                            managedTagId = tagId,
                            displayName = payload.userName.ifBlank { account.displayName },
                            allowedFaceObjectIds = sanitizedFaceIds,
                            isNewlyImported = isEffectiveNewlyImported,
                            isClearObsoleteSession = true
                        )
                    }
                    hasModifiedFaceConfig = true
                    syncedCount++
                    updatedVersions[account.accountId] = account.payloadVersion
                    syncedAccountPhones[account.accountId] = phone
                } else {
                    val failureErr = importResult.exceptionOrNull()
                    val reason = failureErr?.message?.takeIf { it.isNotBlank() } ?: "账号登录验证失败"
                    DormDiagnosticLog.logSync(
                        message = "同步室友超星账号登录失败",
                        level = DiagnosticLevel.WARN,
                        dormId = dormId,
                        fields = mapOf(
                            "accountId" to account.accountId,
                            "maskedName" to DormDiagnosticLog.maskName(account.displayName),
                            "exceptionType" to (failureErr?.javaClass?.simpleName ?: ""),
                            "reason" to DormDiagnosticLog.sanitizeDormErrorReason(reason)
                        )
                    )
                    failures.add(DormAccountSyncFailure(account.accountId, account.displayName, reason))
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }

            outcome.exceptionOrNull()?.let { unexpected ->
                DormDiagnosticLog.logSync(
                    message = "寝室账号同步过程发生异常",
                    level = DiagnosticLevel.WARN,
                    dormId = dormId,
                    fields = mapOf(
                        "accountId" to account.accountId,
                        "maskedName" to DormDiagnosticLog.maskName(account.displayName),
                        "exceptionType" to unexpected.javaClass.simpleName,
                        "reason" to DormDiagnosticLog.sanitizeDormErrorReason(unexpected)
                    )
                )
                failures.add(
                    DormAccountSyncFailure(
                        accountId = account.accountId,
                        displayName = account.displayName,
                        message = unexpected.message?.takeIf { it.isNotBlank() } ?: "寝室账号同步异常"
                    )
                )
            }
        }

        if (hasModifiedFaceConfig) {
            ChaoxingFaceHelper.storedFaceRecognitionImages.invalidate()
        }

        // 3) 持久化 accountId -> phone / payloadVersion 增量状态
        dataStore.updateData { current ->
            val mergedPhones = LinkedHashMap<String, String>()
            current.dormState.syncedAccountPhonesMap.forEach { (aid, phone) ->
                if (aid in activeAccountIds && phone.isNotBlank()) {
                    mergedPhones[aid] = phone
                }
            }
            mergedPhones.putAll(syncedAccountPhones)

            val mergedVersions = LinkedHashMap<String, Long>()
            current.dormState.syncedAccountVersionsMap.forEach { (aid, ver) ->
                if (aid in activeAccountIds) {
                    mergedVersions[aid] = ver
                }
            }
            mergedVersions.putAll(updatedVersions)

            val nextDormState = current.dormState.toBuilder()
                .clearSyncedAccountPhones()
                .putAllSyncedAccountPhones(mergedPhones)
                .clearSyncedAccountVersions()
                .putAllSyncedAccountVersions(mergedVersions)
                .setLastSyncTimestamp(System.currentTimeMillis())
                .build()
            current.toBuilder().setDormState(nextDormState).build()
        }

        return DormSyncReport(
            syncedCount = syncedCount,
            newlyImportedCount = newlyImportedCount,
            removedCount = removedPhones.size,
            failedAccounts = failures
        )
    }

    /** 退出、被移出或解散寝室后按来源区分清理：删除 `isFromDorm == true`，保留原手动账号并仅摘除寝室标签。 */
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

        val localFaces = snapshot.faceRecognitionConfiguresMap[payload.phoneNumber.trim()]?.imagesList.orEmpty()
        return sanitizedFaceIds.all { objectId ->
            val hasRecord = localFaces.any { it.objectId == objectId }
            val file = ChaoxingFaceHelper.getFaceImageFile(context, objectId)
            hasRecord && file.isFile && file.length() > 0L
        }
    }
}

/** 同步前双重校验：手机号必填、不与本机主账号冲突、脱敏形态与盲哈希 phoneHash 均匹配服务端记录。 */
internal fun partitionVerifiedAccounts(
    accounts: List<DormDecryptedAccount>,
    roomKey: ByteArray,
    dormId: String,
    myPhoneNumber: String
): Pair<List<DormDecryptedAccount>, List<DormAccountSyncFailure>> {
    val verified = ArrayList<DormDecryptedAccount>(accounts.size)
    val failures = ArrayList<DormAccountSyncFailure>()
    val myTrimmed = myPhoneNumber.trim()
    for (account in accounts) {
        val phone = account.payload.phoneNumber.trim()
        when {
            phone.isEmpty() -> failures.add(
                DormAccountSyncFailure(account.accountId, account.displayName, "密文缺少手机号，已拦截同步")
            )

            myTrimmed.isNotEmpty() && phone == myTrimmed -> failures.add(
                DormAccountSyncFailure(account.accountId, account.displayName, "账号手机号与本机主账号冲突，已拦截同步")
            )

            account.expectedMaskedPhone.isBlank() ||
                DormCrypto.maskPhoneNumber(phone) != account.expectedMaskedPhone.trim() -> failures.add(
                DormAccountSyncFailure(account.accountId, account.displayName, "明文手机号与脱敏尾号不一致或缺失，已拦截同步")
            )

            account.expectedPhoneHash.isBlank() ||
                DormCrypto.computePhoneHash(roomKey, dormId, phone) != account.expectedPhoneHash.trim().lowercase() -> failures.add(
                DormAccountSyncFailure(account.accountId, account.displayName, "明文手机号与盲哈希不一致或缺失，已拦截同步")
            )

            else -> verified.add(account)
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
        val updated = data.toBuilder().setTagsLibrary(existingIndex, updatedTag).build()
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

/** 按最新允许共享的人脸清单裁剪本地寝室导入账号的失效旧人脸配置（不触碰主账号配置）。 */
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

/**
 * 原地为已导入或去重合并后的室友关联寝室归属与标签：
 * - 若为寝室首次新导入（[isNewlyImported] == true），标记 `isFromDorm = true` 并裁剪失效人脸；
 * - 若为入寝前本地已存在的手动账号（`isFromDorm == false`），永不覆写 `isFromDorm`，仅关联 `dormId` 与寝室标签。
 */
internal fun markUserAsDormSynced(
    data: ChaoxingSignFakerDataStore,
    phoneNumber: String,
    dormId: String,
    managedTagId: Int,
    displayName: String,
    allowedFaceObjectIds: List<String>,
    isNewlyImported: Boolean,
    isClearObsoleteSession: Boolean = false
): ChaoxingSignFakerDataStore {
    val normalizedPhone = phoneNumber.trim()
    val index = data.otherUsersList.indexOfFirst { it.phoneNumber.trim() == normalizedPhone }
    if (index < 0) return data
    val currentUser = data.otherUsersList[index]
    val nextIsFromDorm = if (isNewlyImported) true else currentUser.isFromDorm
    val nextTags = LinkedHashSet(currentUser.tagsList)
    if (managedTagId > 0) {
        nextTags.add(managedTagId)
    }
    val updatedUser = currentUser.toBuilder()
        .setIsFromDorm(nextIsFromDorm)
        .setDormId(dormId)
        .apply {
            // 原手动添加室友保留用户自定义备注名，仅对寝室导入或空名称条目刷新展示名
            if (displayName.isNotBlank() && (nextIsFromDorm || currentUser.name.isBlank())) {
                setName(displayName)
            }
            if (isClearObsoleteSession) setIsObsoleteSession(false)
        }
        .clearTags()
        .addAllTags(nextTags)
        .build()

    val withUpdatedUser = data.toBuilder().setOtherUsers(index, updatedUser).build()
    return if (nextIsFromDorm) {
        trimUnsharedFaceImagesInStore(withUpdatedUser, currentUser.phoneNumber, allowedFaceObjectIds)
    } else {
        withUpdatedUser
    }
}

/**
 * 精准清理已从寝室账号池移除的成员/托管账号（按来源区分）：
 * - `isFromDorm == true`：删除账号及人脸配置；
 * - `isFromDorm == false`：完整保留原手动账号，仅摘除 `dormId` 与寝室托管标签。
 */
internal fun removeDepartedDormAccounts(
    data: ChaoxingSignFakerDataStore,
    dormId: String,
    activeAccountIds: Set<String>,
    currentDecryptedPhones: Set<String> = emptySet(),
    hasUnresolvedActiveAccounts: Boolean = false
): Pair<ChaoxingSignFakerDataStore, Set<String>> {
    if (dormId.isBlank()) return data to emptySet()
    val trackedMap = data.dormState.syncedAccountPhonesMap
    val stillActiveTrackedPhones = trackedMap.entries
        .filter { (aid, _) -> aid in activeAccountIds }
        .mapTo(HashSet()) { it.value }

    val departedPhones = LinkedHashSet<String>()
    trackedMap.forEach { (aid, phone) ->
        if (aid !in activeAccountIds && phone.isNotBlank() && phone !in stillActiveTrackedPhones && phone !in currentDecryptedPhones) {
            departedPhones.add(phone)
        }
    }
    if (!hasUnresolvedActiveAccounts) {
        data.otherUsersList.forEach { user ->
            if (user.dormId == dormId && user.phoneNumber !in currentDecryptedPhones && user.phoneNumber !in stillActiveTrackedPhones) {
                departedPhones.add(user.phoneNumber)
            }
        }
    }
    if (departedPhones.isEmpty()) return data to emptySet()

    val managedTagId = data.dormState.managedTagId
    val removedPhones = LinkedHashSet<String>()
    val retainedUsers = ArrayList<ChaoxingOtherUserSession>(data.otherUsersCount)
    var hasAnyUserChange = false

    for (user in data.otherUsersList) {
        if (user.phoneNumber !in departedPhones) {
            retainedUsers.add(user)
            continue
        }
        hasAnyUserChange = true
        if (user.isFromDorm) {
            removedPhones.add(user.phoneNumber)
        } else {
            val cleanedTags = if (managedTagId > 0) user.tagsList.filterNot { it == managedTagId } else user.tagsList
            retainedUsers.add(
                user.toBuilder()
                    .setDormId("")
                    .clearTags()
                    .addAllTags(cleanedTags)
                    .build()
            )
        }
    }

    val builder = data.toBuilder()
    if (hasAnyUserChange) {
        builder.clearOtherUsers().addAllOtherUsers(retainedUsers)
    }
    removedPhones.forEach { phone ->
        if (phone != data.loginSession.phoneNumber) {
            builder.removeFaceRecognitionConfigures(phone)
        }
    }

    val nextPhonesMap = LinkedHashMap<String, String>()
    trackedMap.forEach { (aid, phone) ->
        if (aid in activeAccountIds && phone.isNotBlank()) {
            nextPhonesMap[aid] = phone
        }
    }
    val nextVersionsMap = LinkedHashMap<String, Long>()
    data.dormState.syncedAccountVersionsMap.forEach { (aid, ver) ->
        if (aid in activeAccountIds) {
            nextVersionsMap[aid] = ver
        }
    }
    builder.setDormState(
        data.dormState.toBuilder()
            .clearSyncedAccountPhones()
            .putAllSyncedAccountPhones(nextPhonesMap)
            .clearSyncedAccountVersions()
            .putAllSyncedAccountVersions(nextVersionsMap)
            .build()
    )
    return builder.build() to removedPhones
}

/**
 * 退出、被移出或解散寝室后的来源区分清理：
 * - 删除所有 `isFromDorm == true` 且归属本寝室的账号及其人脸缓存；
 * - 完整保留所有 `isFromDorm == false` 的原手动账号，仅摘除寝室标签并清空 `dormId`；
 * - 删除寝室专属托管标签并复位本地 `dormState` 成员状态。
 */
internal fun applyDormExitCleanup(
    data: ChaoxingSignFakerDataStore,
    dormId: String
): Pair<ChaoxingSignFakerDataStore, Set<String>> {
    val managedTagId = data.dormState.managedTagId
    val trackedPhones = data.dormState.syncedAccountPhonesMap.values.filter { it.isNotBlank() }.toSet()
    val removedPhones = LinkedHashSet<String>()
    val retainedUsers = ArrayList<ChaoxingOtherUserSession>(data.otherUsersCount)

    for (user in data.otherUsersList) {
        val belongsToDorm = (dormId.isNotBlank() && user.dormId == dormId) ||
            user.phoneNumber in trackedPhones ||
            (managedTagId > 0 && managedTagId in user.tagsList)

        if (!belongsToDorm) {
            retainedUsers.add(user)
            continue
        }

        if (user.isFromDorm) {
            removedPhones.add(user.phoneNumber)
        } else {
            val cleanedTags = if (managedTagId > 0) user.tagsList.filterNot { it == managedTagId } else user.tagsList
            retainedUsers.add(
                user.toBuilder()
                    .setDormId("")
                    .clearTags()
                    .addAllTags(cleanedTags)
                    .build()
            )
        }
    }

    val retainedTags = if (managedTagId > 0) {
        data.tagsLibraryList.filterNot { it.id == managedTagId }
    } else {
        data.tagsLibraryList
    }

    val builder = data.toBuilder()
        .clearOtherUsers()
        .addAllOtherUsers(retainedUsers)
        .clearTagsLibrary()
        .addAllTagsLibrary(retainedTags)

    removedPhones.forEach { phone ->
        if (phone != data.loginSession.phoneNumber) {
            builder.removeFaceRecognitionConfigures(phone)
        }
    }

    val nextDormState = data.dormState.toBuilder()
        .setDormId("")
        .setDormName("")
        .setMembershipStatus(DormRules.STATUS_NONE)
        .setRoomKeyB64("")
        .setManagedTagId(0)
        .setMembershipEpoch(0L)
        .setPendingRequestId("")
        .setMaxMembers(DormRules.DEFAULT_MAX_MEMBERS)
        .setIsLocked(false)
        .setRole("")
        .setOwnerPhoneNumber("")
        .setLastSyncedPayloadHash("")
        .clearSyncedAccountPhones()
        .clearSyncedAccountVersions()
        .build()

    return builder.setDormState(nextDormState).build() to removedPhones
}
