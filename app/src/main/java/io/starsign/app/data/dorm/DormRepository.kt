package io.starsign.app.data.dorm

import android.content.Context
import androidx.datastore.core.DataStore
import io.starsign.app.api.ChaoxingDeviceInfoHelper
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.datastore.ChaoxingAnalysis
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.DormLocalState
import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.checkPredictable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal enum class DormAccountLocalSyncStatus {
    SELF,
    SYNCED,
    KEY_UNAVAILABLE,
    DECRYPT_FAILED,
    LOGIN_FAILED
}

internal data class DormRefreshOutcome(
    val remoteState: DormMeStateResponse? = null,
    val isNotModified: Boolean = false,
    val myMemberId: String = "",
    val hasRoomKey: Boolean = false,
    val syncReport: DormSyncReport? = null,
    val noticeMessage: String? = null,
    val isAccountMismatch: Boolean = false,
    val accountSyncStatuses: Map<String, DormAccountLocalSyncStatus> = emptyMap(),
    val isPreserveAccountSyncStatuses: Boolean = false
)

internal data class CreatedDormInvite(
    val inviteUrl: String,
    val shareMessage: String,
    val invite: DormActiveInviteDto,
    val outcome: DormRefreshOutcome
)

internal data class DormBatchSubmitOutcome(
    val primaryCount: Int,
    val updatedCount: Int = 0,
    val skippedCount: Int = 0,
    val outcome: DormRefreshOutcome
)

internal data class DormLeaveOutcome(
    val removedDormAccountsCount: Int,
    val outcome: DormRefreshOutcome
)

internal data class DormCandidateOtherUser(
    val phoneNumber: String,
    val maskedPhone: String,
    val displayName: String,
    val faceCount: Int,
    val isObsoleteSession: Boolean
)

/**
 * 寝室同步 v2 核心仓库：
 * - 单群对称加密（AES-256-GCM + SuperLink `#k=`）+ 盲哈希 `phoneHash` 去重与自动认领；
 * - 单群主制治理（建寝即 ACTIVE、批量预导入、成员推荐导入审批、一步直进/审批直通、踢人/转让/解散）；
 * - 配合 `DormAutoSyncCoordinator` 支持 `?ifEpoch=` 304 轻量条件同步与本人凭据变更自动静默上报。
 */
internal class DormRepository(
    private val context: Context,
    private val dataStore: DataStore<ChaoxingSignFakerDataStore>,
    private val apiClient: DormApiClient = DormApiClient(),
    private val syncEngine: DormAccountSyncEngine = DormAccountSyncEngine(context, dataStore)
) : DormSyncGateway {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    // 仓库级互斥锁：串行化所有状态拉取、账号池同步、静默上报与退群清理，避免前后台并发导致重复入库或状态复活
    private val stateMutex = Mutex()

    val serverConfigStatus: DormServerConfigStatus
        get() = apiClient.configStatus

    override val isServerConfigured: Boolean
        get() = apiClient.isConfigured

    val superlinkBaseUrl: String
        get() = apiClient.superlinkBaseUrl

    suspend fun ensureLocalIdentity(): DormLocalState {
        val snapshot = dataStore.data.first()
        val existing = snapshot.dormState
        val isIdentityComplete = existing.memberId.isNotBlank() && existing.authSecret.isNotBlank()
        val shouldInitFacePrefNow = !existing.isFacePreferenceInitialized &&
            snapshot.loginSession.phoneNumber.isNotBlank()

        if (isIdentityComplete && !shouldInitFacePrefNow) {
            return existing
        }

        val generatedMemberId = if (isIdentityComplete) "" else DormCrypto.generateMemberId()
        val generatedSecret = if (isIdentityComplete) "" else DormCrypto.generateMemberIdentitySecret()
        var resolved = existing
        dataStore.updateData { current ->
            val updated = applyIdentityInitializationToStore(
                current = current,
                newMemberId = generatedMemberId,
                newSecret = generatedSecret
            )
            resolved = updated.dormState
            updated
        }
        return resolved
    }

    suspend fun updateFacePreference(
        isAttachFacePhotos: Boolean,
        selectedFaceObjectIds: List<String>
    ) = stateMutex.withLock {
        dataStore.updateData { current ->
            val updated = current.dormState.toBuilder()
                .setIsAttachFacePhotos(isAttachFacePhotos)
                .setIsFacePreferenceInitialized(true)
                .clearSelectedFaceObjectIds()
                .addAllSelectedFaceObjectIds(selectedFaceObjectIds.distinct().take(ChaoxingFaceHelper.MAX_FACE_IMAGES))
                .build()
            current.toBuilder().setDormState(updated).build()
        }
    }

    /** 列出当前可用于“预导入”或“推荐导入”的本地手动室友（排除自己、已有寝室导入账号与已在池中的账号）。 */
    suspend fun listCandidateOtherUsersForDorm(
        existingAccounts: List<DormAccountDto> = emptyList(),
        dormIdOverride: String? = null
    ): List<DormCandidateOtherUser> {
        val snapshot = dataStore.data.first()
        val dormState = snapshot.dormState
        val effectiveDormId = dormIdOverride ?: dormState.dormId
        val roomKey = if (dormState.roomKeyB64.isNotBlank() && effectiveDormId.isNotBlank()) {
            runCatching { DormCrypto.decodeRoomKey(dormState.roomKeyB64) }.getOrNull()
        } else {
            null
        }
        val existingHashes = existingAccounts.mapTo(HashSet()) { it.phoneHash.lowercase() }
        return filterCandidateLocalOtherUsers(
            snapshot = snapshot,
            dormId = effectiveDormId,
            roomKey = roomKey,
            existingPhoneHashes = existingHashes
        )
    }

    /** 轻量条件拉取入口（优先携带 ifEpoch 触发 304 短路），供 DormAutoSyncCoordinator 后台静默调用。 */
    override suspend fun syncIfChanged(): DormRefreshOutcome = refreshAndSync(forceFull = false)

    /** 刷新寝室状态并执行本地账号池解密、去重同步或退寝清理。 */
    suspend fun refreshAndSync(forceFull: Boolean = true): DormRefreshOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val auth = identity.toAuth()
        val isKeyDecodable = DormCrypto.canDecodeRoomKey(identity.roomKeyB64)
        val shouldUseConditionalEpoch = !forceFull &&
            identity.membershipStatus == DormRules.STATUS_ACTIVE &&
            identity.membershipEpoch > 0L &&
            identity.dormId.isNotBlank() &&
            isKeyDecodable

        val fetchResult = runCatching {
            apiClient.getMyState(
                auth = auth,
                ifEpoch = if (shouldUseConditionalEpoch) identity.membershipEpoch else null,
                ifDormId = if (shouldUseConditionalEpoch) identity.dormId else null
            )
        }.recoverCatching { err ->
            if (err is CancellationException) throw err
            if (err is DormApiException && err.httpCode == 401 && err.errorCode == DormRules.ERROR_AUTH_FAILED) {
                val profile = buildIdentityProfile()
                DormStateFetchResult.Full(apiClient.registerIdentity(auth, profile))
            } else {
                throw err
            }
        }.getOrThrow()

        when (fetchResult) {
            is DormStateFetchResult.NotModified -> {
                val snapshot = dataStore.data.first()
                val isMismatch = isMainAccountMismatched(
                    dormOwnerPhone = snapshot.dormState.ownerPhoneNumber,
                    currentPhone = snapshot.loginSession.phoneNumber
                )
                // 即使远端无变更，也检查本机凭据或签到统计是否已变动并静默补传；补传异常不拖垮本次 304 刷新
                val uploadedState = if (!isMismatch) {
                    val accountUploaded = runCatching { uploadSelfAccountIfDirtyInternal(shouldCommitEpoch = true) }
                        .onFailure { err ->
                            if (err is CancellationException) throw err
                            DormDiagnosticLog.logActionFailure("304 短路后静默补传本人凭据失败", err)
                        }
                        .getOrNull()
                    val statsUploaded = runCatching { uploadSelfStatsIfDirtyInternal(shouldCommitEpoch = true) }
                        .onFailure { err ->
                            if (err is CancellationException) throw err
                            DormDiagnosticLog.logActionFailure("304 短路后静默补传本人签到统计失败", err)
                        }
                        .getOrNull()
                    statsUploaded ?: accountUploaded
                } else {
                    null
                }
                if (uploadedState != null) {
                    processRemoteState(identity, uploadedState)
                } else {
                    DormRefreshOutcome(
                        remoteState = null,
                        isNotModified = true,
                        myMemberId = identity.memberId,
                        hasRoomKey = isKeyDecodable,
                        isAccountMismatch = isMismatch
                    )
                }
            }

            is DormStateFetchResult.Full -> processRemoteState(identity, fetchResult.state)
        }
    }

    /** 当本机主账号密码、人脸选择或设备信息发生变化且处于 ACTIVE 无账号错配状态时，静默加密上传。 */
    override suspend fun uploadSelfAccountIfDirty(): Boolean = stateMutex.withLock {
        uploadSelfAccountIfDirtyInternal(shouldCommitEpoch = true) != null
    }

    /** 当本机签到统计发生变化且处于 ACTIVE 无账号错配状态时，静默上报至寝室排行榜并返回最新快照。 */
    override suspend fun uploadSelfStatsIfDirty(): DormRefreshOutcome? = stateMutex.withLock {
        val state = uploadSelfStatsIfDirtyInternal(shouldCommitEpoch = true) ?: return@withLock null
        val snapshot = dataStore.data.first()
        val dormState = snapshot.dormState
        DormRefreshOutcome(
            remoteState = state,
            myMemberId = dormState.memberId,
            hasRoomKey = DormCrypto.canDecodeRoomKey(dormState.roomKeyB64),
            isAccountMismatch = isMainAccountMismatched(dormState.ownerPhoneNumber, snapshot.loginSession.phoneNumber),
            isPreserveAccountSyncStatuses = true
        )
    }

    /** 创建寝室（立即 ACTIVE），一次提交群主本人加密账号及可选首批预导入本地室友。 */
    suspend fun createDormWithPreImports(
        dormName: String,
        maxMembers: Int = DormRules.DEFAULT_MAX_MEMBERS,
        preImportPhones: List<String> = emptyList()
    ): DormRefreshOutcome = stateMutex.withLock {
        val cleanName = dormName.trim()
        checkPredictable(cleanName.isNotEmpty() && cleanName.length <= 32) { "寝室名称长度须在 1~32 字之间" }
        checkPredictable(maxMembers in DormRules.MIN_MAX_MEMBERS..DormRules.MAX_MAX_MEMBERS) {
            "寝室人数上限须在 ${DormRules.MIN_MAX_MEMBERS}~${DormRules.MAX_MAX_MEMBERS} 人之间"
        }

        val myPhone = requireLoggedInMainAccount()
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()

        val dormId = DormCrypto.generateDormId()
        val roomKey = DormCrypto.generateRoomKey()
        val roomKeyB64Url = DormCrypto.encodeRoomKey(roomKey)

        val ownPayload = buildOwnAccountPayload(snapshot)
        val ownUpload = encryptAccountUpload(roomKey, dormId, ownPayload)
        val ownHash = computePayloadHash(ownPayload)

        val preImports = buildPreImportUploads(
            snapshot = snapshot,
            phones = preImportPhones,
            roomKey = roomKey,
            dormId = dormId,
            myPhone = myPhone
        )
        checkPredictable(1 + preImports.size <= maxMembers) {
            "群主与预导入室友总数（${1 + preImports.size}）不能超过人数上限（$maxMembers）"
        }

        val state = apiClient.createDorm(
            auth = identity.toAuth(),
            body = CreateDormRequest(
                dormId = dormId,
                dormName = cleanName,
                maxMembers = maxMembers,
                displayName = ownUpload.displayName,
                maskedPhone = ownUpload.maskedPhone,
                selfAccount = ownUpload,
                preImportAccounts = preImports
            )
        )

        // 服务端建寝成功后必须不可中断地落库 roomKey，避免取消协程导致唯一对称密钥永久丢失
        withContext(NonCancellable) {
            persistDormJoinSecrets(
                dormId = dormId,
                dormName = cleanName,
                roomKeyB64Url = roomKeyB64Url,
                ownerPhoneNumber = myPhone,
                lastSyncedPayloadHash = ownHash,
                membershipStatus = DormRules.STATUS_ACTIVE,
                role = DormRules.ROLE_OWNER,
                maxMembers = maxMembers,
                membershipEpoch = 0L
            )
        }
        DormDiagnosticLog.logAction(
            message = "创建寝室成功（含 ${preImports.size} 位预导入室友）",
            dormId = dormId,
            fields = mapOf("maxMembers" to maxMembers, "preImportCount" to preImports.size)
        )
        processRemoteState(ensureLocalIdentity(), state)
    }

    /** 群主批量预导入本地已有室友（立即生效）。 */
    suspend fun preImportOtherUsers(
        dormId: String,
        phones: List<String>
    ): DormBatchSubmitOutcome = stateMutex.withLock {
        checkPredictable(phones.isNotEmpty()) { "请至少选择一位本地室友" }
        val myPhone = requireLoggedInMainAccount()
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()
        val roomKey = requireLocalRoomKey(snapshot.dormState)
        val uploads = buildPreImportUploads(snapshot, phones, roomKey, dormId, myPhone)
        checkPredictable(uploads.isNotEmpty()) { "所选本地室友均缺少有效密码或不可导入" }

        val response = apiClient.preImportAccounts(identity.toAuth(), dormId, uploads)
        DormDiagnosticLog.logAction(
            message = "群主批量预导入室友完成",
            dormId = dormId,
            fields = mapOf(
                "imported" to response.importedCount,
                "updated" to response.updatedCount,
                "skipped" to response.skippedCount
            )
        )
        val outcome = processRemoteState(identity, response.state)
        DormBatchSubmitOutcome(
            primaryCount = response.importedCount,
            updatedCount = response.updatedCount,
            skippedCount = response.skippedCount,
            outcome = outcome
        )
    }

    /** 普通成员从本地手动室友列表推荐导入账号（需群主审批）。 */
    suspend fun nominateOtherUsers(
        dormId: String,
        phones: List<String>
    ): DormBatchSubmitOutcome = stateMutex.withLock {
        checkPredictable(phones.isNotEmpty()) { "请至少选择一位本地室友" }
        val myPhone = requireLoggedInMainAccount()
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()
        val roomKey = requireLocalRoomKey(snapshot.dormState)
        val uploads = buildPreImportUploads(snapshot, phones, roomKey, dormId, myPhone)
        checkPredictable(uploads.isNotEmpty()) { "所选本地室友均缺少有效密码或不可推荐" }

        val response = apiClient.submitNominations(identity.toAuth(), dormId, uploads)
        DormDiagnosticLog.logAction(
            message = "成员提交推荐导入室友申请",
            dormId = dormId,
            fields = mapOf("submitted" to response.submittedCount, "skipped" to response.skippedCount)
        )
        val outcome = processRemoteState(identity, response.state)
        DormBatchSubmitOutcome(
            primaryCount = response.submittedCount,
            skippedCount = response.skippedCount,
            outcome = outcome
        )
    }

    suspend fun decideNomination(
        dormId: String,
        accountId: String,
        isApprove: Boolean
    ): DormRefreshOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val decision = if (isApprove) DormRules.DECISION_APPROVE else DormRules.DECISION_REJECT
        val state = apiClient.decideNomination(identity.toAuth(), dormId, accountId, decision)
        DormDiagnosticLog.logAction(
            message = if (isApprove) "群主同意推荐导入" else "群主拒绝推荐导入",
            dormId = dormId
        )
        processRemoteState(identity, state)
    }

    suspend fun deleteUnclaimedAccount(dormId: String, accountId: String): DormRefreshOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val state = apiClient.deleteUnclaimedAccount(identity.toAuth(), dormId, accountId)
        DormDiagnosticLog.logAction(message = "群主移除未认领托管账号", dormId = dormId)
        processRemoteState(identity, state)
    }

    /** 群主生成邀请码并在本地拼装含 `#k=` 的 SuperLink 与分享文案（roomKey 不上传服务器）。 */
    suspend fun createInvite(
        dormId: String,
        ttlMinutes: Int = DormRules.DEFAULT_INVITE_TTL_MINUTES,
        maxUses: Int? = null,
        requiresApproval: Boolean = false
    ): CreatedDormInvite = stateMutex.withLock {
        checkPredictable(ttlMinutes in DormRules.MIN_INVITE_TTL_MINUTES..DormRules.MAX_INVITE_TTL_MINUTES) {
            "邀请链接有效期须在 ${DormRules.MIN_INVITE_TTL_MINUTES}~${DormRules.MAX_INVITE_TTL_MINUTES} 分钟之间"
        }
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()
        val roomKeyB64Url = DormCrypto.encodeRoomKey(requireLocalRoomKey(snapshot.dormState))

        val res = apiClient.createInvite(
            auth = identity.toAuth(),
            dormId = dormId,
            body = CreateInviteRequest(
                ttlMinutes = ttlMinutes,
                maxUses = maxUses,
                requiresApproval = requiresApproval
            )
        )
        val dormName = res.state.dorm?.dormName ?: snapshot.dormState.dormName
        val inviteUrl = DormSuperLink.buildInviteUrl(
            dormId = dormId,
            inviteCode = res.inviteCode,
            roomKeyB64Url = roomKeyB64Url,
            superlinkBaseUrl = apiClient.superlinkBaseUrl
        )
        val shareMessage = DormSuperLink.buildShareMessage(
            dormName = dormName,
            inviteUrl = inviteUrl,
            requiresApproval = res.invite.requiresApproval
        )
        DormDiagnosticLog.logAction(
            message = "群主生成 SuperLink 邀请码",
            dormId = dormId,
            fields = mapOf("ttlMinutes" to ttlMinutes, "requiresApproval" to requiresApproval)
        )
        CreatedDormInvite(
            inviteUrl = inviteUrl,
            shareMessage = shareMessage,
            invite = res.invite,
            outcome = processRemoteState(identity, res.state)
        )
    }

    suspend fun revokeInvite(dormId: String, inviteId: String): DormRefreshOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val state = apiClient.revokeInvite(identity.toAuth(), dormId, inviteId)
        DormDiagnosticLog.logAction(message = "群主作废邀请链接", dormId = dormId)
        processRemoteState(identity, state)
    }

    suspend fun previewInvite(parsed: DormSuperLink.ParsedDormInvite): DormInvitePreviewResponse =
        apiClient.previewInvite(dormId = parsed.dormId, inviteCode = parsed.inviteCode)

    /** 统一入群入口：利用链接中的 `#k=` 加密本人账号一步提交（免审批直进 ACTIVE，需审批落入 PENDING）。 */
    suspend fun joinByInvite(parsed: DormSuperLink.ParsedDormInvite): DormRefreshOutcome = stateMutex.withLock {
        val myPhone = requireLoggedInMainAccount()
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()
        val roomKey = DormCrypto.decodeRoomKey(parsed.roomKeyB64Url)
        val canonicalKey = DormCrypto.encodeRoomKey(roomKey)

        val ownPayload = buildOwnAccountPayload(snapshot)
        val ownUpload = encryptAccountUpload(roomKey, parsed.dormId, ownPayload)
        val ownHash = computePayloadHash(ownPayload)

        val state = apiClient.joinByInvite(
            auth = identity.toAuth(),
            body = JoinByInviteRequest(
                dormId = parsed.dormId,
                inviteCode = parsed.inviteCode,
                displayName = ownUpload.displayName,
                maskedPhone = ownUpload.maskedPhone,
                account = ownUpload
            )
        )

        // 服务端受理入寝/申请后必须不可中断地落库 roomKey，避免取消协程导致丢失群密钥
        withContext(NonCancellable) {
            persistDormJoinSecrets(
                dormId = parsed.dormId,
                dormName = state.dorm?.dormName ?: state.pendingRequest?.dormName.orEmpty(),
                roomKeyB64Url = canonicalKey,
                ownerPhoneNumber = myPhone,
                lastSyncedPayloadHash = ownHash,
                membershipStatus = state.status,
                role = state.dorm?.myRole ?: DormRules.ROLE_MEMBER,
                maxMembers = state.dorm?.maxMembers ?: DormRules.DEFAULT_MAX_MEMBERS,
                membershipEpoch = 0L,
                pendingRequestId = state.pendingRequest?.requestId.orEmpty()
            )
        }
        DormDiagnosticLog.logAction(
            message = "通过 SuperLink 提交入寝完成",
            dormId = parsed.dormId,
            fields = mapOf("resultStatus" to state.status)
        )
        processRemoteState(ensureLocalIdentity(), state)
    }

    suspend fun decideJoinRequest(
        dormId: String,
        requestId: String,
        isApprove: Boolean
    ): DormRefreshOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val decision = if (isApprove) DormRules.DECISION_APPROVE else DormRules.DECISION_REJECT
        val state = apiClient.decideJoinRequest(identity.toAuth(), dormId, requestId, decision)
        DormDiagnosticLog.logAction(
            message = if (isApprove) "群主同意入群申请" else "群主拒绝入群申请",
            dormId = dormId
        )
        processRemoteState(identity, state)
    }

    suspend fun cancelJoinRequest(requestId: String): DormRefreshOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val state = apiClient.cancelJoinRequest(identity.toAuth(), requestId)
        DormDiagnosticLog.logAction(message = "申请人取消入群申请")
        processRemoteState(identity, state)
    }

    suspend fun updateSettings(
        dormId: String,
        dormName: String? = null,
        maxMembers: Int? = null,
        isLocked: Boolean? = null
    ): DormRefreshOutcome = stateMutex.withLock {
        val cleanName = dormName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanName != null) {
            checkPredictable(cleanName.length <= 32) { "寝室名称长度不能超过 32 字" }
        }
        if (maxMembers != null) {
            checkPredictable(maxMembers in DormRules.MIN_MAX_MEMBERS..DormRules.MAX_MAX_MEMBERS) {
                "寝室人数上限须在 ${DormRules.MIN_MAX_MEMBERS}~${DormRules.MAX_MAX_MEMBERS} 人之间"
            }
        }
        val identity = ensureLocalIdentity()
        val state = apiClient.updateSettings(
            auth = identity.toAuth(),
            dormId = dormId,
            body = UpdateDormSettingsRequest(
                dormName = cleanName,
                maxMembers = maxMembers,
                isLocked = isLocked
            )
        )
        DormDiagnosticLog.logAction(message = "群主更新寝室设置", dormId = dormId)
        processRemoteState(identity, state)
    }

    suspend fun transferOwner(dormId: String, targetMemberId: String): DormRefreshOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val state = apiClient.transferOwner(identity.toAuth(), dormId, targetMemberId)
        DormDiagnosticLog.logAction(message = "群主转让寝室管理权", dormId = dormId)
        processRemoteState(identity, state)
    }

    suspend fun kickMember(dormId: String, targetMemberId: String): DormRefreshOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val state = apiClient.kickMember(identity.toAuth(), dormId, targetMemberId)
        DormDiagnosticLog.logAction(message = "群主移出寝室成员", dormId = dormId)
        processRemoteState(identity, state)
    }

    suspend fun leaveDorm(dormId: String): DormLeaveOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val state = apiClient.leaveDorm(identity.toAuth(), dormId)
        // 服务端已退寝后本地清理不可被页面销毁打断，按来源区分仅清理 isFromDorm == true
        val removed = withContext(NonCancellable) {
            syncEngine.cleanupAfterDormExit(dormId)
        }
        DormDiagnosticLog.logAction(
            message = "主动退出寝室并完成来源区分清理",
            dormId = dormId,
            fields = mapOf("removedDormAccounts" to removed)
        )
        DormLeaveOutcome(
            removedDormAccountsCount = removed,
            outcome = DormRefreshOutcome(
                remoteState = state,
                myMemberId = identity.memberId,
                hasRoomKey = false
            )
        )
    }

    suspend fun dissolveDorm(dormId: String): DormLeaveOutcome = stateMutex.withLock {
        val identity = ensureLocalIdentity()
        val state = apiClient.dissolveDorm(identity.toAuth(), dormId)
        val removed = withContext(NonCancellable) {
            syncEngine.cleanupAfterDormExit(dormId)
        }
        DormDiagnosticLog.logAction(
            message = "群主解散寝室并完成本地清理",
            dormId = dormId,
            fields = mapOf("removedDormAccounts" to removed)
        )
        DormLeaveOutcome(
            removedDormAccountsCount = removed,
            outcome = DormRefreshOutcome(
                remoteState = state,
                myMemberId = identity.memberId,
                hasRoomKey = false
            )
        )
    }

    // ====================== 内部状态收敛与加解密 ======================

    private suspend fun processRemoteState(
        identity: DormLocalState,
        remoteState: DormMeStateResponse
    ): DormRefreshOutcome {
        val snapshot = dataStore.data.first()
        val localDorm = snapshot.dormState
        val loginPhone = snapshot.loginSession.phoneNumber

        return when (remoteState.status) {
            DormRules.STATUS_ACTIVE -> processActiveState(identity, localDorm, loginPhone, remoteState)

            DormRules.STATUS_PENDING -> {
                val pending = remoteState.pendingRequest
                dataStore.updateData { current ->
                    val nextDorm = current.dormState.toBuilder()
                        .setMembershipStatus(DormRules.STATUS_PENDING)
                        .setDormId(pending?.dormId.orEmpty())
                        .setDormName(pending?.dormName.orEmpty())
                        .setPendingRequestId(pending?.requestId.orEmpty())
                        .build()
                    current.toBuilder().setDormState(nextDorm).build()
                }
                DormRefreshOutcome(
                    remoteState = remoteState,
                    myMemberId = identity.memberId,
                    hasRoomKey = DormCrypto.canDecodeRoomKey(localDorm.roomKeyB64)
                )
            }

            else -> {
                val previousDormId = localDorm.dormId
                val wasActive = localDorm.membershipStatus == DormRules.STATUS_ACTIVE
                var removedCount = 0
                if (previousDormId.isNotBlank() || wasActive) {
                    removedCount = withContext(NonCancellable) {
                        syncEngine.cleanupAfterDormExit(previousDormId)
                    }
                } else if (localDorm.membershipStatus != DormRules.STATUS_NONE || localDorm.pendingRequestId.isNotBlank()) {
                    clearNonActiveDormFields()
                }
                val notice = remoteState.recentNotice?.message?.takeIf { it.isNotBlank() }
                    ?: if (wasActive) {
                        if (removedCount > 0) {
                            "你已不在寝室中，已清理 $removedCount 个寝室导入账号（原手动添加账号已保留）"
                        } else {
                            "你已不在寝室中（原手动添加账号已保留）"
                        }
                    } else {
                        null
                    }
                DormRefreshOutcome(
                    remoteState = remoteState,
                    myMemberId = identity.memberId,
                    hasRoomKey = false,
                    noticeMessage = notice
                )
            }
        }
    }

    private suspend fun processActiveState(
        identity: DormLocalState,
        localDorm: DormLocalState,
        loginPhone: String,
        remoteState: DormMeStateResponse
    ): DormRefreshOutcome {
        val dorm = remoteState.dorm
            ?: return DormRefreshOutcome(remoteState = remoteState, myMemberId = identity.memberId)

        val isMismatch = isMainAccountMismatched(localDorm.ownerPhoneNumber, loginPhone)
        val roomKey = if (localDorm.roomKeyB64.isNotBlank()) {
            runCatching { DormCrypto.decodeRoomKey(localDorm.roomKeyB64) }.getOrNull()
        } else {
            null
        }

        // 先落库寝室元信息，但不提前推进 membershipEpoch；待全量账号同步无失败后再提交，避免 304 饥饿跳过重试
        dataStore.updateData { current ->
            val isSameDorm = current.dormState.dormId == dorm.dormId
            val nextDorm = current.dormState.toBuilder()
                .setDormId(dorm.dormId)
                .setDormName(dorm.dormName)
                .setMembershipStatus(DormRules.STATUS_ACTIVE)
                .setRole(dorm.myRole)
                .setMaxMembers(dorm.maxMembers)
                .setIsLocked(dorm.isLocked)
                .setMembershipEpoch(if (isSameDorm) current.dormState.membershipEpoch else 0L)
                .setPendingRequestId("")
                .apply {
                    if (!isSameDorm) {
                        setLastSyncedStatsHash("")
                    }
                    if (ownerPhoneNumber.isBlank() && loginPhone.isNotBlank()) {
                        setOwnerPhoneNumber(loginPhone)
                    }
                }
                .build()
            current.toBuilder().setDormState(nextDorm).build()
        }

        if (roomKey == null) {
            val statuses = LinkedHashMap<String, DormAccountLocalSyncStatus>()
            remoteState.accounts.forEach { acc ->
                statuses[acc.accountId] = if (acc.ownerMemberId == identity.memberId) {
                    DormAccountLocalSyncStatus.SELF
                } else {
                    DormAccountLocalSyncStatus.KEY_UNAVAILABLE
                }
            }
            DormDiagnosticLog.logCrypto(
                message = "本地缺少寝室对称密钥，无法解密账号池",
                level = DiagnosticLevel.WARN,
                dormId = dorm.dormId
            )
            return DormRefreshOutcome(
                remoteState = remoteState,
                myMemberId = identity.memberId,
                hasRoomKey = false,
                isAccountMismatch = isMismatch,
                accountSyncStatuses = statuses,
                noticeMessage = "本机缺少寝室加密密钥，请让群主重新发送邀请链接或退寝后重进"
            )
        }

        val myPhoneHash = if (loginPhone.isNotBlank()) {
            DormCrypto.computePhoneHash(roomKey, dorm.dormId, loginPhone)
        } else {
            ""
        }

        val statuses = LinkedHashMap<String, DormAccountLocalSyncStatus>()
        val decryptedAccounts = ArrayList<DormDecryptedAccount>()
        var hasUnresolved = false

        for (acc in remoteState.accounts) {
            val isSelfAccount = acc.ownerMemberId == identity.memberId ||
                (myPhoneHash.isNotEmpty() && acc.phoneHash.equals(myPhoneHash, ignoreCase = true))
            if (isSelfAccount) {
                statuses[acc.accountId] = DormAccountLocalSyncStatus.SELF
                continue
            }

            val decryptedPayload = runCatching {
                val plainJson = DormCrypto.decryptAccountPayload(
                    roomKey = roomKey,
                    dormId = dorm.dormId,
                    phoneHash = acc.phoneHash.trim().lowercase(),
                    ivB64 = acc.ivB64,
                    ciphertextB64 = acc.ciphertextB64
                )
                json.decodeFromString<DormAccountPayload>(plainJson)
            }.onFailure { err ->
                // 反序列化异常可能夹带明文 JSON 片段，严禁向诊断日志传入原始 JsonDecodingException message
                val safeThrowable = if (err is SerializationException) null else err
                DormDiagnosticLog.logCrypto(
                    message = if (err is SerializationException) {
                        "解密后账号载荷 JSON 格式异常"
                    } else {
                        "解密寝室账号密文失败"
                    },
                    level = DiagnosticLevel.WARN,
                    dormId = dorm.dormId,
                    fields = mapOf(
                        "accountId" to acc.accountId,
                        "exceptionType" to err.javaClass.simpleName
                    ),
                    throwable = safeThrowable
                )
            }.getOrNull()

            if (decryptedPayload == null) {
                statuses[acc.accountId] = DormAccountLocalSyncStatus.DECRYPT_FAILED
                hasUnresolved = true
            } else {
                decryptedAccounts.add(
                    DormDecryptedAccount(
                        accountId = acc.accountId,
                        ownerMemberId = acc.ownerMemberId,
                        sourceType = acc.sourceType,
                        displayName = acc.displayName,
                        expectedMaskedPhone = acc.maskedPhone,
                        expectedPhoneHash = acc.phoneHash,
                        payloadVersion = acc.payloadVersion,
                        payload = decryptedPayload
                    )
                )
            }
        }

        val activeAccountIds = remoteState.accounts.mapTo(HashSet()) { it.accountId }
        val syncReport = syncEngine.syncAccounts(
            dormId = dorm.dormId,
            dormName = dorm.dormName,
            roomKey = roomKey,
            myPhoneNumber = loginPhone,
            activeAccountIds = activeAccountIds,
            decryptedAccounts = decryptedAccounts,
            hasUnresolvedActiveAccounts = hasUnresolved
        )

        val failedMap = syncReport.failedAccounts.associateBy { it.accountId }
        decryptedAccounts.forEach { acc ->
            statuses[acc.accountId] = if (acc.accountId in failedMap) {
                DormAccountLocalSyncStatus.LOGIN_FAILED
            } else {
                DormAccountLocalSyncStatus.SYNCED
            }
        }

        val isFullySynced = !hasUnresolved && syncReport.failedAccounts.isEmpty()
        dataStore.updateData { current ->
            if (current.dormState.dormId != dorm.dormId) return@updateData current
            val nextEpoch = if (isFullySynced) dorm.membershipEpoch else 0L
            current.toBuilder()
                .setDormState(current.dormState.toBuilder().setMembershipEpoch(nextEpoch).build())
                .build()
        }

        // 若本机无账号错配且本人账号缺失或已变更，静默补传最新密文（失败隔离，不拖垮本次同步）
        var finalState = remoteState
        if (!isMismatch && loginPhone.isNotBlank()) {
            val hasSelfOnServer = remoteState.accounts.any { it.ownerMemberId == identity.memberId }
            val updated = runCatching {
                uploadSelfAccountIfDirtyInternal(
                    forceUpload = !hasSelfOnServer,
                    shouldCommitEpoch = isFullySynced
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
                DormDiagnosticLog.logActionFailure("同步后静默补传本人凭据失败", err)
            }.getOrNull()
            if (updated != null) {
                finalState = updated
                updated.accounts
                    .firstOrNull { it.ownerMemberId == identity.memberId }
                    ?.let { selfAcc -> statuses[selfAcc.accountId] = DormAccountLocalSyncStatus.SELF }
            }
        }
        // 若本机无账号错配且本人签到统计缺失或已变更，静默上报用于寝室代签排行榜（失败隔离，兼容未升级服务端 404）
        if (!isMismatch) {
            val hasSelfStatsOnServer = finalState.members.any {
                it.memberId == identity.memberId && it.signStats != null
            }
            val updatedStatsState = runCatching {
                uploadSelfStatsIfDirtyInternal(
                    forceUpload = !hasSelfStatsOnServer,
                    shouldCommitEpoch = isFullySynced
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
                DormDiagnosticLog.logActionFailure("同步后静默补传本人签到统计失败", err)
            }.getOrNull()
            if (updatedStatsState != null) {
                finalState = updatedStatsState
            }
        }

        return DormRefreshOutcome(
            remoteState = finalState,
            myMemberId = identity.memberId,
            hasRoomKey = true,
            syncReport = syncReport,
            isAccountMismatch = isMismatch,
            accountSyncStatuses = statuses
        )
    }

    private suspend fun uploadSelfAccountIfDirtyInternal(
        forceUpload: Boolean = false,
        shouldCommitEpoch: Boolean = true
    ): DormMeStateResponse? {
        val snapshot = dataStore.data.first()
        val dorm = snapshot.dormState
        val login = snapshot.loginSession
        if (dorm.membershipStatus != DormRules.STATUS_ACTIVE ||
            dorm.dormId.isBlank() ||
            dorm.roomKeyB64.isBlank() ||
            dorm.memberId.isBlank() ||
            dorm.authSecret.isBlank()
        ) {
            return null
        }
        if (login.phoneNumber.isBlank() || login.password.isBlank()) return null
        if (isMainAccountMismatched(dorm.ownerPhoneNumber, login.phoneNumber)) return null

        val ownPayload = buildOwnAccountPayload(snapshot)
        val payloadHash = computePayloadHash(ownPayload)
        if (!forceUpload && payloadHash == dorm.lastSyncedPayloadHash) {
            return null
        }

        val roomKey = runCatching { DormCrypto.decodeRoomKey(dorm.roomKeyB64) }.getOrNull() ?: return null
        val upload = encryptAccountUpload(roomKey, dorm.dormId, ownPayload)
        val state = apiClient.upsertSelfAccount(dorm.toAuth(), dorm.dormId, upload)

        dataStore.updateData { current ->
            val prevEpoch = current.dormState.membershipEpoch
            val serverEpoch = state.dorm?.membershipEpoch ?: 0L
            // 仅在原状态已完全同步且服务端 epoch 恰好仅因本次自传递增 +1 时推进本地 epoch，避免跳过其他成员并发更新
            val nextEpoch = if (shouldCommitEpoch && prevEpoch > 0L && serverEpoch == prevEpoch + 1L) {
                serverEpoch
            } else {
                prevEpoch
            }
            val nextDorm = current.dormState.toBuilder()
                .setOwnerPhoneNumber(login.phoneNumber)
                .setLastSyncedPayloadHash(payloadHash)
                .setMembershipEpoch(nextEpoch)
                .setLastSyncTimestamp(System.currentTimeMillis())
                .build()
            current.toBuilder().setDormState(nextDorm).build()
        }
        DormDiagnosticLog.logSync(
            message = "已自动加密上报本人最新账号凭据",
            dormId = dorm.dormId,
            fields = mapOf("hasFaces" to upload.hasFacePhotos)
        )
        return state
    }

    private suspend fun uploadSelfStatsIfDirtyInternal(
        forceUpload: Boolean = false,
        shouldCommitEpoch: Boolean = true
    ): DormMeStateResponse? {
        val snapshot = dataStore.data.first()
        val dorm = snapshot.dormState
        val login = snapshot.loginSession
        if (dorm.membershipStatus != DormRules.STATUS_ACTIVE ||
            dorm.dormId.isBlank() ||
            dorm.memberId.isBlank() ||
            dorm.authSecret.isBlank()
        ) {
            return null
        }
        if (isMainAccountMismatched(dorm.ownerPhoneNumber, login.phoneNumber)) return null

        val analysis = snapshot.analysis
        val statsHash = computeSignStatsHash(dorm.dormId, analysis)
        if (!forceUpload && statsHash == dorm.lastSyncedStatsHash) {
            return null
        }

        val state = runCatching {
            apiClient.upsertSelfStats(
                auth = dorm.toAuth(),
                dormId = dorm.dormId,
                stats = analysis.toUpsertDormSignStatsRequest()
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
            // 服务端未升级支持 /stats/self 时返回 404，按降级处理不中断主同步
            if (err is DormApiException && err.httpCode == 404) {
                DormDiagnosticLog.logSync(
                    message = "寝室服务端暂不支持签到统计上报（404），已降级忽略",
                    level = DiagnosticLevel.DEBUG,
                    dormId = dorm.dormId
                )
                return null
            }
        }.getOrThrow()

        dataStore.updateData { current ->
            if (current.dormState.dormId != dorm.dormId) return@updateData current
            val prevEpoch = current.dormState.membershipEpoch
            val serverEpoch = state.dorm?.membershipEpoch ?: 0L
            val nextEpoch = if (shouldCommitEpoch && prevEpoch > 0L && serverEpoch == prevEpoch + 1L) {
                serverEpoch
            } else {
                prevEpoch
            }
            val nextDorm = current.dormState.toBuilder()
                .setLastSyncedStatsHash(statsHash)
                .setMembershipEpoch(nextEpoch)
                .build()
            current.toBuilder().setDormState(nextDorm).build()
        }
        return state
    }

    private suspend fun buildOwnAccountPayload(snapshot: ChaoxingSignFakerDataStore): DormAccountPayload {
        val login = snapshot.loginSession
        val phone = login.phoneNumber.trim()
        val userName = ChaoxingHttpClient.instance?.name?.takeIf { it.isNotBlank() }
            ?: login.name.ifBlank { DormCrypto.maskPhoneNumber(phone) }
        val availableFaces = snapshot.faceRecognitionConfiguresMap[phone]
            ?.imagesList
            .orEmpty()
            .map { it.objectId }
        val dormPref = snapshot.dormState
        val isAttachFace = if (dormPref.isFacePreferenceInitialized) dormPref.isAttachFacePhotos else true
        val chosenFaces = if (!isAttachFace) {
            emptyList()
        } else if (dormPref.isFacePreferenceInitialized) {
            dormPref.selectedFaceObjectIdsList.distinct().filter { it in availableFaces }
                .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
        } else {
            availableFaces.take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
        }
        val deviceCode = ChaoxingDeviceInfoHelper.getOrRandomDeviceCode(context, phone)
        val uniqueId = ChaoxingDeviceInfoHelper.getOrRandomUniqueId(context, phone)
        val deviceModel = ChaoxingDeviceInfoHelper.getOrRandomDeviceModel(context, phone)
        return DormAccountPayload(
            phoneNumber = phone,
            encryptedPassword = login.password,
            userName = userName,
            faceObjectIds = chosenFaces,
            deviceCode = deviceCode,
            uniqueId = uniqueId,
            deviceModel = deviceModel,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    private fun buildPreImportUploads(
        snapshot: ChaoxingSignFakerDataStore,
        phones: List<String>,
        roomKey: ByteArray,
        dormId: String,
        myPhone: String
    ): List<DormEncryptedAccountUpload> {
        val selectedPhones = phones.map { it.trim() }.filter { it.isNotEmpty() && it != myPhone }.distinct()
        val sessionByPhone = snapshot.otherUsersList.associateBy { it.phoneNumber.trim() }
        val uploads = ArrayList<DormEncryptedAccountUpload>(selectedPhones.size)
        for (phone in selectedPhones) {
            val session = sessionByPhone[phone] ?: continue
            // 严禁把从其他寝室导入的账号二次转存导出
            if (session.isFromDorm) continue
            if (session.password.isBlank()) continue
            val faceIds = snapshot.faceRecognitionConfiguresMap[phone]
                ?.imagesList
                .orEmpty()
                .map { it.objectId }
                .let(ChaoxingFaceHelper::sanitizeFaceObjectIds)
            val payload = DormAccountPayload(
                phoneNumber = phone,
                encryptedPassword = session.password,
                userName = session.name.ifBlank { DormCrypto.maskPhoneNumber(phone) },
                faceObjectIds = faceIds,
                deviceCode = session.deviceCode.takeIf { it.isNotBlank() },
                uniqueId = session.uniqueId.takeIf { it.isNotBlank() },
                deviceModel = session.deviceModel.takeIf { it.isNotBlank() },
                updatedAtMs = System.currentTimeMillis()
            )
            uploads.add(encryptAccountUpload(roomKey, dormId, payload))
        }
        return uploads
    }

    private fun encryptAccountUpload(
        roomKey: ByteArray,
        dormId: String,
        payload: DormAccountPayload
    ): DormEncryptedAccountUpload {
        val phoneHash = DormCrypto.computePhoneHash(roomKey, dormId, payload.phoneNumber)
        val blob = DormCrypto.encryptAccountPayload(
            roomKey = roomKey,
            dormId = dormId,
            phoneHash = phoneHash,
            plaintextJson = json.encodeToString(payload)
        )
        val masked = DormCrypto.maskPhoneNumber(payload.phoneNumber)
        return DormEncryptedAccountUpload(
            phoneHash = phoneHash,
            displayName = payload.userName.ifBlank { masked }.take(32),
            maskedPhone = masked,
            hasFacePhotos = payload.faceObjectIds.isNotEmpty(),
            ivB64 = blob.ivB64,
            ciphertextB64 = blob.ciphertextB64
        )
    }

    private suspend fun buildIdentityProfile(): DormIdentityProfileRequest {
        val snapshot = dataStore.data.first()
        val login = snapshot.loginSession
        val displayName = ChaoxingHttpClient.instance?.name?.takeIf { it.isNotBlank() }
            ?: login.name.takeIf { it.isNotBlank() }
            ?: "未命名同学"
        return DormIdentityProfileRequest(
            displayName = displayName.take(32),
            maskedPhone = DormCrypto.maskPhoneNumber(login.phoneNumber)
        )
    }

    private suspend fun requireLoggedInMainAccount(): String {
        val snapshot = dataStore.data.first()
        val phone = snapshot.loginSession.phoneNumber.trim()
        if (phone.isEmpty() || snapshot.loginSession.password.isBlank()) {
            throw ChaoxingPredictableException("请先登录学习通主账号（需已保存登录密码）后再使用寝室同步")
        }
        return phone
    }

    private fun requireLocalRoomKey(dormState: DormLocalState): ByteArray {
        checkPredictable(dormState.roomKeyB64.isNotBlank()) { "本机缺少寝室加密密钥，无法加密账号" }
        return DormCrypto.decodeRoomKey(dormState.roomKeyB64)
    }

    private suspend fun persistDormJoinSecrets(
        dormId: String,
        dormName: String,
        roomKeyB64Url: String,
        ownerPhoneNumber: String,
        lastSyncedPayloadHash: String,
        membershipStatus: String,
        role: String,
        maxMembers: Int,
        membershipEpoch: Long,
        pendingRequestId: String = ""
    ) {
        dataStore.updateData { current ->
            val nextDorm = current.dormState.toBuilder()
                .setDormId(dormId)
                .setDormName(dormName)
                .setRoomKeyB64(roomKeyB64Url)
                .setOwnerPhoneNumber(ownerPhoneNumber)
                .setLastSyncedPayloadHash(lastSyncedPayloadHash)
                .setLastSyncedStatsHash("")
                .setMembershipStatus(membershipStatus)
                .setRole(role)
                .setMaxMembers(maxMembers)
                .setMembershipEpoch(membershipEpoch)
                .setPendingRequestId(pendingRequestId)
                .setLastSyncTimestamp(System.currentTimeMillis())
                .build()
            current.toBuilder().setDormState(nextDorm).build()
        }
    }

    private suspend fun clearNonActiveDormFields() {
        dataStore.updateData { current ->
            val nextDorm = current.dormState.toBuilder()
                .setDormId("")
                .setDormName("")
                .setMembershipStatus(DormRules.STATUS_NONE)
                .setPendingRequestId("")
                .setRoomKeyB64("")
                .setMembershipEpoch(0L)
                .setIsLocked(false)
                .setRole("")
                .setOwnerPhoneNumber("")
                .setLastSyncedPayloadHash("")
                .setLastSyncedStatsHash("")
                .build()
            current.toBuilder().setDormState(nextDorm).build()
        }
    }

    private fun DormLocalState.toAuth(): DormAuthCredentials =
        DormAuthCredentials(memberId = memberId, authSecret = authSecret)
}

// ====================== 纯逻辑辅助函数（便于单测覆盖） ======================

internal fun computePayloadHash(payload: DormAccountPayload): String {
    val canonical = listOf(
        payload.phoneNumber.trim(),
        payload.encryptedPassword,
        payload.userName,
        payload.faceObjectIds.joinToString(","),
        payload.deviceCode.orEmpty(),
        payload.uniqueId.orEmpty(),
        payload.deviceModel.orEmpty()
    ).joinToString("|")
    return DormCrypto.sha256Hex(canonical)
}

internal fun ChaoxingAnalysis.toDormSignStatsDto(): DormSignStatsDto = DormSignStatsDto(
    otherUserSign = otherUserSign,
    photoSign = photoSign,
    locationSign = locationSign,
    qrcodeSign = qrcodeSign,
    clickSign = clickSign,
    gestureSign = gestureSign,
    passwordSign = passwordSign
)

internal fun ChaoxingAnalysis.toUpsertDormSignStatsRequest(): UpsertDormSignStatsRequest = UpsertDormSignStatsRequest(
    otherUserSign = otherUserSign,
    photoSign = photoSign,
    locationSign = locationSign,
    qrcodeSign = qrcodeSign,
    clickSign = clickSign,
    gestureSign = gestureSign,
    passwordSign = passwordSign
)

internal fun computeSignStatsHash(dormId: String, analysis: ChaoxingAnalysis): String {
    val canonical = listOf(
        dormId.trim(),
        analysis.otherUserSign,
        analysis.photoSign,
        analysis.locationSign,
        analysis.qrcodeSign,
        analysis.clickSign,
        analysis.gestureSign,
        analysis.passwordSign
    ).joinToString("|")
    return DormCrypto.sha256Hex(canonical)
}

internal fun isMainAccountMismatched(dormOwnerPhone: String, currentPhone: String): Boolean =
    dormOwnerPhone.isNotBlank() && currentPhone.isNotBlank() && dormOwnerPhone.trim() != currentPhone.trim()

internal fun applyIdentityInitializationToStore(
    current: ChaoxingSignFakerDataStore,
    newMemberId: String,
    newSecret: String
): ChaoxingSignFakerDataStore {
    val existing = current.dormState
    val builder = existing.toBuilder()
    var isChanged = false

    if (existing.memberId.isBlank() || existing.authSecret.isBlank()) {
        if (newMemberId.isNotBlank() && newSecret.isNotBlank()) {
            builder.setMemberId(newMemberId).setAuthSecret(newSecret)
            isChanged = true
        }
    }

    val loginPhone = current.loginSession.phoneNumber
    if (!existing.isFacePreferenceInitialized && loginPhone.isNotBlank()) {
        val existingFaceIds = current.faceRecognitionConfiguresMap[loginPhone]
            ?.imagesList
            .orEmpty()
            .map { it.objectId }
            .distinct()
            .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
        builder
            .setIsAttachFacePhotos(true)
            .setIsFacePreferenceInitialized(true)
            .clearSelectedFaceObjectIds()
            .addAllSelectedFaceObjectIds(existingFaceIds)
        isChanged = true
    }

    if (!isChanged) return current
    return current.toBuilder().setDormState(builder.build()).build()
}

internal fun filterCandidateLocalOtherUsers(
    snapshot: ChaoxingSignFakerDataStore,
    dormId: String,
    roomKey: ByteArray?,
    existingPhoneHashes: Set<String>
): List<DormCandidateOtherUser> {
    val myPhone = snapshot.loginSession.phoneNumber.trim()
    val candidates = ArrayList<DormCandidateOtherUser>()
    val seenPhones = HashSet<String>()
    for (session: ChaoxingOtherUserSession in snapshot.otherUsersList) {
        val phone = session.phoneNumber.trim()
        if (phone.isEmpty() || phone == myPhone || !seenPhones.add(phone)) continue
        if (session.isFromDorm) continue
        if (session.password.isBlank()) continue
        if (roomKey != null && dormId.isNotBlank() && existingPhoneHashes.isNotEmpty()) {
            val hash = DormCrypto.computePhoneHash(roomKey, dormId, phone)
            if (hash in existingPhoneHashes) continue
        }
        val faceCount = snapshot.faceRecognitionConfiguresMap[phone]?.imagesCount ?: 0
        candidates.add(
            DormCandidateOtherUser(
                phoneNumber = phone,
                maskedPhone = DormCrypto.maskPhoneNumber(phone),
                displayName = session.name.ifBlank { DormCrypto.maskPhoneNumber(phone) },
                faceCount = faceCount,
                isObsoleteSession = session.isObsoleteSession
            )
        )
    }
    return candidates
}
