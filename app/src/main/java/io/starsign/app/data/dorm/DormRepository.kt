package io.starsign.app.data.dorm

import android.content.Context
import androidx.datastore.core.DataStore
import io.starsign.app.api.ChaoxingDeviceInfoHelper
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.DormLocalState
import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.checkPredictable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal data class DormRefreshOutcome(
    val remoteState: DormMeStateResponse,
    val myMemberId: String = "",
    val hasRoomKey: Boolean = false,
    val needsKeyRotation: Boolean = false,
    val syncReport: DormSyncReport? = null,
    val noticeMessage: String? = null,
    val isLocalProfileDirty: Boolean = false,
    val isAccountMismatch: Boolean = false,
    val memberSyncStatuses: Map<String, DormMemberLocalSyncStatus> = emptyMap()
)

internal enum class DormMemberLocalSyncStatus {
    SELF,
    SYNCED,
    WAITING_UPLOAD,
    KEY_UNAVAILABLE,
    DECRYPT_FAILED,
    LOGIN_FAILED
}

/**
 * 寝室端到端同步核心仓库：
 * - 统一管理设备 E2EE 密钥身份、面对面建寝大厅、补录邀请与过半审批、离群密钥轮换与显式凭据更新；
 * - 严格遵守“改密/改人脸后由用户点一下确认再同步”，绝不静默上传更新后的敏感凭据；
 * - 密钥轮换时仅重传调用方本人密文，其余成员刷新获取到新密钥后自动重传未变更的本人密文。
 */
internal class DormRepository(
    private val context: Context,
    private val dataStore: DataStore<ChaoxingSignFakerDataStore>,
    private val apiClient: DormApiClient = DormApiClient(),
    private val syncEngine: DormAccountSyncEngine = DormAccountSyncEngine(context, dataStore)
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    val serverConfigStatus: DormServerConfigStatus
        get() = apiClient.configStatus

    val isServerConfigured: Boolean
        get() = apiClient.isConfigured

    suspend fun ensureLocalIdentity(): DormLocalState {
        val currentSnapshot = dataStore.data.first()
        val existing = currentSnapshot.dormState
        val isIdentityComplete = existing.memberId.isNotBlank() &&
            existing.authSecret.isNotBlank() &&
            existing.ecPublicKeyB64.isNotBlank() &&
            existing.ecPrivateKeyB64.isNotBlank()
        val shouldInitFacePrefNow = !existing.isFacePreferenceInitialized &&
            currentSnapshot.loginSession.phoneNumber.isNotBlank()

        if (isIdentityComplete && !shouldInitFacePrefNow) {
            return existing
        }

        val generatedKeyPair = if (isIdentityComplete) null else DormCrypto.generateEcKeyPair()
        val generatedMemberId = if (isIdentityComplete) "" else DormCrypto.generateMemberId()
        val generatedSecret = if (isIdentityComplete) "" else DormCrypto.generateMemberIdentitySecret()
        var resolved = existing
        dataStore.updateData { current ->
            val updated = applyIdentityInitializationToStore(
                current = current,
                newMemberId = generatedMemberId,
                newSecret = generatedSecret,
                keyPair = generatedKeyPair
            )
            resolved = updated.dormState
            updated
        }
        return resolved
    }

    suspend fun updateFacePreference(
        isAttachFacePhotos: Boolean,
        selectedFaceObjectIds: List<String>
    ) {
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

    suspend fun isLocalAccountReadyForDorm(): Boolean {
        val snapshot = dataStore.data.first()
        return snapshot.loginSession.phoneNumber.isNotBlank() &&
            snapshot.loginSession.password.isNotBlank()
    }

    suspend fun computeLocalProfileDirty(): Boolean {
        val snapshot = dataStore.data.first()
        val dorm = snapshot.dormState
        if (dorm.membershipStatus != DormRules.STATUS_ACTIVE || dorm.lastSyncedPayloadHash.isBlank()) return false
        if (snapshot.loginSession.phoneNumber.isBlank() || snapshot.loginSession.password.isBlank()) return false
        if (dorm.ownerPhoneNumber.isNotBlank() && dorm.ownerPhoneNumber != snapshot.loginSession.phoneNumber) {
            return false
        }
        val currentPayload = buildOwnAccountPayload(snapshot)
        return computePayloadHash(currentPayload) != dorm.lastSyncedPayloadHash
    }

    /** 拉取最新寝室状态并按当前状态执行解包、自动密钥轮换、首传/密钥升级重传或账号池去重同步。 */
    suspend fun refreshAndSync(): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val auth = identity.toAuth()
        val profile = buildIdentityProfile(identity)

        val remoteState = runCatching {
            apiClient.getMyState(auth)
        }.recoverCatching { err ->
            if (err is CancellationException) throw err
            // 仅在设备身份未注册（UNAUTHORIZED）时自动注册，避免 INVALID_APP_TOKEN 触发无意义重试
            if (err is DormApiException && err.httpCode == 401 && err.errorCode == DormRules.ERROR_UNAUTHORIZED) {
                apiClient.registerIdentity(auth, profile)
            } else {
                throw err
            }
        }.getOrThrow()

        return handleRemoteState(remoteState, identity)
    }

    suspend fun createLobby(
        dormName: String,
        maxMembers: Int,
        ttlMinutes: Int
    ): DormRefreshOutcome {
        val loginPhone = requireLoggedInMainAccount()
        val identity = ensureLocalIdentity()
        val profile = buildIdentityProfile(identity)
        val remote = apiClient.createLobby(
            identity.toAuth(),
            CreateLobbyRequest(
                dormName = dormName.trim(),
                maxMembers = maxMembers,
                ttlMinutes = ttlMinutes,
                displayName = profile.displayName,
                maskedPhone = profile.maskedPhone,
                publicKeyB64 = profile.publicKeyB64
            )
        )
        bindOwnerPhoneNumber(loginPhone)
        return handleRemoteState(remote, identity)
    }

    suspend fun joinLobby(lobbyCode: String): DormRefreshOutcome {
        val loginPhone = requireLoggedInMainAccount()
        val identity = ensureLocalIdentity()
        val profile = buildIdentityProfile(identity)
        val remote = apiClient.joinLobby(
            identity.toAuth(),
            JoinLobbyRequest(
                lobbyCode = lobbyCode.trim(),
                displayName = profile.displayName,
                maskedPhone = profile.maskedPhone,
                publicKeyB64 = profile.publicKeyB64
            )
        )
        bindOwnerPhoneNumber(loginPhone)
        return handleRemoteState(remote, identity)
    }

    suspend fun kickLobbyMember(dormId: String, targetMemberId: String): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val remote = apiClient.lobbyKick(identity.toAuth(), dormId, targetMemberId)
        return handleRemoteState(remote, identity)
    }

    suspend fun leaveOrCancelLobby(dormId: String): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val remote = apiClient.leaveOrCancelLobby(identity.toAuth(), dormId)
        // 若与房主封口建寝并发导致返回 ACTIVE，绝不自动上传当前账号密码，交由用户显式确认或退出
        val outcome = handleRemoteState(remote, identity, isAllowAutoUpload = false)
        return if (outcome.remoteState.status == DormRules.STATUS_ACTIVE && outcome.noticeMessage.isNullOrBlank()) {
            outcome.copy(
                noticeMessage = "发起人已抢先确认建寝，本次未自动上传你的学习通账号；如需同步请手动确认，或直接退出寝室。"
            )
        } else {
            outcome
        }
    }

    /** 发起人核对大厅名单后生成寝室对称密钥，逐人公钥信封封装并绑定公钥映射封口建寝。 */
    suspend fun sealLobby(
        dormId: String,
        expectedMembers: List<DormMemberDto>,
        isAttachFacePhotos: Boolean,
        selectedFaceObjectIds: List<String>
    ): DormRefreshOutcome {
        requireLoggedInMainAccount()
        val preSnapshot = dataStore.data.first()
        val boundOwnerPhone = preSnapshot.dormState.ownerPhoneNumber
        val loginPhone = preSnapshot.loginSession.phoneNumber
        checkPredictable(boundOwnerPhone.isBlank() || boundOwnerPhone == loginPhone) {
            "当前登录的学习通账号与创建大厅时绑定的账号不一致，请切换回原账号后再确认建寝"
        }
        updateFacePreference(isAttachFacePhotos, selectedFaceObjectIds)
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()
        val ownPayload = buildOwnAccountPayload(snapshot)
        val payloadJson = json.encodeToString(ownPayload)
        val roomKey = DormCrypto.generateRoomKey()

        val envelopes = LinkedHashMap<String, DormKeyEnvelopeUpload>(expectedMembers.size)
        val expectedPublicKeys = LinkedHashMap<String, String>(expectedMembers.size)
        expectedMembers.forEach { member ->
            checkPredictable(member.publicKeyB64.isNotBlank()) { "成员 ${member.displayName} 缺少加密公钥" }
            val wrapped = DormCrypto.wrapRoomKeyForRecipient(
                roomKey = roomKey,
                recipientPublicKeyB64 = member.publicKeyB64,
                dormId = dormId,
                recipientMemberId = member.memberId,
                keyVersion = 1
            )
            envelopes[member.memberId] = wrapped.toUpload()
            expectedPublicKeys[member.memberId] = member.publicKeyB64
        }
        val encryptedOwn = DormCrypto.encryptPayload(
            roomKey = roomKey,
            plaintextJson = payloadJson,
            dormId = dormId,
            memberId = identity.memberId,
            keyVersion = 1
        )
        val remote = apiClient.sealLobby(
            identity.toAuth(),
            dormId,
            SealLobbyRequest(
                expectedMemberIds = expectedMembers.map { it.memberId },
                expectedMemberPublicKeys = expectedPublicKeys,
                keyEnvelopes = envelopes,
                creatorPayload = DormPayloadUpload(
                    ivB64 = encryptedOwn.ivB64,
                    ciphertextB64 = encryptedOwn.ciphertextB64,
                    hasFacePhotos = ownPayload.faceObjectIds.isNotEmpty()
                )
            )
        )
        persistOwnSyncedPayloadMetadata(
            ownerPhoneNumber = ownPayload.phoneNumber,
            payloadHash = computePayloadHash(ownPayload),
            roomKey = roomKey,
            keyVersion = 1
        )
        DormDiagnosticLog.logAction(
            message = "寝室封口建寝成功",
            dormId = dormId,
            fields = mapOf(
                "memberCount" to expectedMembers.size,
                "hasFacePhotos" to ownPayload.faceObjectIds.isNotEmpty()
            )
        )
        return handleRemoteState(remote, identity)
    }

    suspend fun createInvite(dormId: String, ttlMinutes: Int): DormInviteDto {
        val identity = ensureLocalIdentity()
        return apiClient.createInvite(identity.toAuth(), dormId, ttlMinutes)
    }

    suspend fun revokeInvites(dormId: String): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val remote = apiClient.revokeInvites(identity.toAuth(), dormId)
        return handleRemoteState(remote, identity)
    }

    suspend fun previewInvite(dormId: String, inviteToken: String): DormInvitePreviewResponse =
        apiClient.previewInvite(dormId, inviteToken)

    suspend fun applyInvite(
        dormId: String,
        inviteToken: String,
        isAttachFacePhotos: Boolean,
        selectedFaceObjectIds: List<String>
    ): DormRefreshOutcome {
        val loginPhone = requireLoggedInMainAccount()
        updateFacePreference(isAttachFacePhotos, selectedFaceObjectIds)
        val identity = ensureLocalIdentity()
        val profile = buildIdentityProfile(identity)
        val remote = apiClient.applyInvite(
            identity.toAuth(),
            InviteTokenRequest(
                dormId = dormId,
                inviteToken = inviteToken,
                displayName = profile.displayName,
                maskedPhone = profile.maskedPhone,
                publicKeyB64 = profile.publicKeyB64
            )
        )
        bindOwnerPhoneNumber(loginPhone)
        return handleRemoteState(remote, identity)
    }

    suspend fun cancelJoinRequest(requestId: String): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val remote = apiClient.cancelJoinRequest(identity.toAuth(), requestId)
        return handleRemoteState(remote, identity)
    }

    /** 对入寝申请投票：同意时使用当前寝室密钥包裹给申请人公钥，拒绝时一票拦停。 */
    suspend fun voteJoinRequest(
        dormId: String,
        request: DormPendingJoinRequestDto,
        isApprove: Boolean
    ): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val body = if (isApprove) {
            val local = dataStore.data.first().dormState
            checkPredictable(local.dormId == dormId && local.roomKeyB64.isNotBlank() && local.keyVersion > 0) {
                "本地尚未获取到寝室密钥，请先刷新同步后再审批"
            }
            val roomKey = DormCrypto.decodeRoomKey(local.roomKeyB64)
            val wrapped = DormCrypto.wrapRoomKeyForRecipient(
                roomKey = roomKey,
                recipientPublicKeyB64 = request.publicKeyB64,
                dormId = dormId,
                recipientMemberId = request.applicantMemberId,
                keyVersion = local.keyVersion
            )
            VoteJoinRequestBody(
                decision = DormRules.DECISION_APPROVE,
                keyVersion = local.keyVersion,
                keyEnvelope = wrapped.toUpload()
            )
        } else {
            VoteJoinRequestBody(decision = DormRules.DECISION_REJECT)
        }
        val remote = apiClient.voteJoinRequest(identity.toAuth(), dormId, request.requestId, body)
        return handleRemoteState(remote, identity)
    }

    /** 用户手动点击确认后，将最新的学习通密码、设备信息与人脸共享清单加密同步到寝室。 */
    suspend fun syncMyUpdatedAccount(
        isAttachFacePhotos: Boolean,
        selectedFaceObjectIds: List<String>
    ): DormRefreshOutcome {
        requireLoggedInMainAccount()
        val preSnapshot = dataStore.data.first()
        val preLocal = preSnapshot.dormState
        checkPredictable(preLocal.membershipStatus == DormRules.STATUS_ACTIVE && preLocal.dormId.isNotBlank()) {
            "当前未加入有效寝室"
        }
        checkPredictable(
            preLocal.ownerPhoneNumber.isBlank() || preLocal.ownerPhoneNumber == preSnapshot.loginSession.phoneNumber
        ) {
            "当前登录的学习通账号与入寝绑定账号不一致，请切换回原账号后再同步"
        }
        updateFacePreference(isAttachFacePhotos, selectedFaceObjectIds)
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()
        val local = snapshot.dormState
        checkPredictable(local.membershipStatus == DormRules.STATUS_ACTIVE && local.dormId.isNotBlank()) {
            "当前未加入有效寝室"
        }
        checkPredictable(local.roomKeyB64.isNotBlank() && local.keyVersion > 0) {
            "本地寝室密钥尚未就绪，请先刷新"
        }
        val ownPayload = buildOwnAccountPayload(snapshot)
        val roomKey = DormCrypto.decodeRoomKey(local.roomKeyB64)
        val encrypted = DormCrypto.encryptPayload(
            roomKey = roomKey,
            plaintextJson = json.encodeToString(ownPayload),
            dormId = local.dormId,
            memberId = identity.memberId,
            keyVersion = local.keyVersion
        )
        val remote = apiClient.upsertPayload(
            identity.toAuth(),
            local.dormId,
            UpsertPayloadRequest(
                keyVersion = local.keyVersion,
                payload = DormPayloadUpload(
                    ivB64 = encrypted.ivB64,
                    ciphertextB64 = encrypted.ciphertextB64,
                    hasFacePhotos = ownPayload.faceObjectIds.isNotEmpty()
                ),
                isManualUpdate = true
            )
        )
        persistOwnSyncedPayloadMetadata(
            ownerPhoneNumber = ownPayload.phoneNumber,
            payloadHash = computePayloadHash(ownPayload),
            roomKey = roomKey,
            keyVersion = local.keyVersion
        )
        DormDiagnosticLog.logAction(
            message = "手动同步更新本人寝室账号成功",
            dormId = local.dormId,
            fields = mapOf(
                "keyVersion" to local.keyVersion,
                "hasFacePhotos" to ownPayload.faceObjectIds.isNotEmpty()
            )
        )
        return handleRemoteState(remote, identity)
    }

    suspend fun updateDormSettings(
        dormId: String,
        isLocked: Boolean? = null,
        maxMembers: Int? = null
    ): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val remote = apiClient.updateSettings(
            identity.toAuth(),
            dormId,
            UpdateDormSettingsRequest(isLocked = isLocked, maxMembers = maxMembers)
        )
        return handleRemoteState(remote, identity)
    }

    /** 主动退出寝室并按选法 A 彻底清理本地所有寝室同步账号（受 NonCancellable 保护防中断残留）。 */
    suspend fun leaveDorm(dormId: String): Pair<DormRefreshOutcome, Int> {
        val identity = ensureLocalIdentity()
        val remote = apiClient.leaveDorm(identity.toAuth(), dormId)
        return withContext(NonCancellable) {
            val removedCount = syncEngine.cleanupAfterDormExit(dormId)
            DormDiagnosticLog.logAction(
                message = "主动退出寝室并清理本地同步账号完成",
                dormId = dormId,
                fields = mapOf("removedCount" to removedCount)
            )
            val outcome = handleRemoteState(remote, identity, isSkipAutoExitNotice = true)
            outcome to removedCount
        }
    }

    suspend fun createKickProposal(
        dormId: String,
        targetMemberId: String,
        reason: String
    ): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val remote = apiClient.createKickProposal(identity.toAuth(), dormId, targetMemberId, reason)
        return handleRemoteState(remote, identity)
    }

    suspend fun voteKickProposal(
        dormId: String,
        proposalId: String,
        isApprove: Boolean
    ): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val remote = apiClient.voteKickProposal(
            identity.toAuth(),
            dormId,
            proposalId,
            if (isApprove) DormRules.DECISION_APPROVE else DormRules.DECISION_REJECT
        )
        return handleRemoteState(remote, identity)
    }

    // ---------- 内部状态机收敛 ----------

    private suspend fun handleRemoteState(
        initialState: DormMeStateResponse,
        identity: DormLocalState,
        isSkipAutoExitNotice: Boolean = false,
        isAllowAutoUpload: Boolean = true
    ): DormRefreshOutcome {
        var state = initialState
        val localBefore = dataStore.data.first().dormState

        if (state.status == DormRules.STATUS_NONE) {
            val isPreviouslyActive = localBefore.membershipStatus == DormRules.STATUS_ACTIVE ||
                localBefore.syncedPhoneNumbersCount > 0 ||
                localBefore.syncedMemberPhonesCount > 0
            val notice = withContext(NonCancellable) {
                if (isPreviouslyActive && !isSkipAutoExitNotice) {
                    val removed = syncEngine.cleanupAfterDormExit(localBefore.dormId)
                    DormDiagnosticLog.logAction(
                        message = "检测到已离开原寝室，自动清理本地同步账号",
                        level = DiagnosticLevel.WARN,
                        dormId = localBefore.dormId,
                        fields = mapOf("removedCount" to removed)
                    )
                    "你已不在原寝室中，已自动清理本地 $removed 个寝室同步账号。如有安全顾虑，建议修改一次学习通密码。"
                } else {
                    clearNonActiveDormFields()
                    state.recentRejected?.let { rejected ->
                        DormDiagnosticLog.logAction(
                            message = "入寝申请已被室友拒绝",
                            level = DiagnosticLevel.WARN,
                            dormId = rejected.dormId
                        )
                        "加入「${rejected.dormName}」的申请已被室友标记为不认识并拒绝"
                    }
                }
            }
            return DormRefreshOutcome(
                remoteState = state,
                myMemberId = identity.memberId,
                noticeMessage = notice
            )
        }

        if (state.status == DormRules.STATUS_LOBBY && state.dorm != null) {
            val dorm = state.dorm
            dataStore.updateData { current ->
                current.toBuilder().setDormState(
                    current.dormState.toBuilder()
                        .setDormId(dorm.dormId)
                        .setDormName(dorm.dormName)
                        .setMembershipStatus(DormRules.STATUS_LOBBY)
                        .setLobbyCode(dorm.lobbyCode.orEmpty())
                        .setLobbyExpiresAtMs(dorm.lobbyExpiresAtMs ?: 0L)
                        .setMaxMembers(dorm.maxMembers)
                        .setRole(dorm.myRole)
                        .build()
                ).build()
            }
            return DormRefreshOutcome(
                remoteState = state,
                myMemberId = identity.memberId
            )
        }

        if (state.status == DormRules.STATUS_PENDING && state.pendingRequest != null) {
            val pending = state.pendingRequest
            dataStore.updateData { current ->
                current.toBuilder().setDormState(
                    current.dormState.toBuilder()
                        .setDormId(pending.dormId)
                        .setDormName(pending.dormName)
                        .setMembershipStatus(DormRules.STATUS_PENDING)
                        .setPendingRequestId(pending.requestId)
                        .setLobbyCode("")
                        .setLobbyExpiresAtMs(0L)
                        .build()
                ).build()
            }
            return DormRefreshOutcome(
                remoteState = state,
                myMemberId = identity.memberId
            )
        }

        // ACTIVE 状态收敛
        var dorm = state.dorm ?: return DormRefreshOutcome(
            remoteState = state,
            myMemberId = identity.memberId
        )
        val snapshot = dataStore.data.first()
        val currentLoginPhone = snapshot.loginSession.phoneNumber
        val myRemoteMemberBefore = dorm.members.firstOrNull { it.memberId == identity.memberId }
        val isMaskedPhoneMismatch = localBefore.ownerPhoneNumber.isBlank() &&
            currentLoginPhone.isNotBlank() &&
            myRemoteMemberBefore != null &&
            myRemoteMemberBefore.maskedPhone.isNotBlank() &&
            DormCrypto.maskPhoneNumber(currentLoginPhone) != myRemoteMemberBefore.maskedPhone
        val isAccountMismatch = isMaskedPhoneMismatch || (
            localBefore.ownerPhoneNumber.isNotBlank() &&
                currentLoginPhone.isNotBlank() &&
                localBefore.ownerPhoneNumber != currentLoginPhone
            )
        val isAccountReady = currentLoginPhone.isNotBlank() && snapshot.loginSession.password.isNotBlank()
        if (isAccountMismatch) {
            DormDiagnosticLog.logSync(
                message = "当前登录主账号与寝室绑定账号不一致，已暂停自动上传",
                level = DiagnosticLevel.WARN,
                dormId = dorm.dormId,
                keyVersion = dorm.keyVersion,
                fields = mapOf("isMaskedPhoneMismatch" to isMaskedPhoneMismatch)
            )
        }

        // 1) 解包当前版本的寝室对称密钥
        var roomKey = resolveOrUnwrapRoomKey(dorm, identity)

        // 2) 若有成员退出/被移出，自动执行离群密钥轮换（不依赖旧密钥，仅重传本人未变更密文，不代写他人）
        if (dorm.needsKeyRotation && dorm.keyVersion > 0) {
            val rotatedState = tryRotateRoomKey(
                dorm = dorm,
                identity = identity,
                isAccountMismatch = isAccountMismatch,
                isAccountReady = isAccountReady
            )
            if (rotatedState != null) {
                // 并发被移出导致 409 回查返回 NONE/非 ACTIVE 时，走正常离寝清理分支，绝不回落到旧 dorm
                if (rotatedState.status != DormRules.STATUS_ACTIVE || rotatedState.dorm == null) {
                    return handleRemoteState(
                        initialState = rotatedState,
                        identity = identity,
                        isSkipAutoExitNotice = isSkipAutoExitNotice,
                        isAllowAutoUpload = isAllowAutoUpload
                    )
                }
                state = rotatedState
                dorm = rotatedState.dorm
                roomKey = resolveOrUnwrapRoomKey(dorm, identity)
            }
        }

        // 3) 首次正式加入寝室（服务端无本人密文）或密钥轮换后本人密文版本落后且本地未改动时，自动上传本人密文
        //    若本地密码/人脸已修改（脏标）或本次禁止自动上传（如退大厅竞态封口），严格等待用户手动确认
        val myRemoteMember = dorm.members.firstOrNull { it.memberId == identity.memberId }
        val isMyPayloadMissing = myRemoteMember != null && myRemoteMember.payload == null
        val isMyPayloadStaleKeyVersion = myRemoteMember?.payload != null &&
            myRemoteMember.payload.keyVersion != dorm.keyVersion
        if (isAllowAutoUpload &&
            roomKey != null &&
            !isAccountMismatch &&
            isAccountReady &&
            (isMyPayloadMissing || isMyPayloadStaleKeyVersion)
        ) {
            val latestSnapshot = dataStore.data.first()
            val ownPayload = buildOwnAccountPayload(latestSnapshot)
            val ownHash = computePayloadHash(ownPayload)
            val isUnchangedSinceLastSync = latestSnapshot.dormState.lastSyncedPayloadHash.isNotBlank() &&
                latestSnapshot.dormState.lastSyncedPayloadHash == ownHash
            if (isMyPayloadMissing || isUnchangedSinceLastSync) {
                val encrypted = DormCrypto.encryptPayload(
                    roomKey = roomKey,
                    plaintextJson = json.encodeToString(ownPayload),
                    dormId = dorm.dormId,
                    memberId = identity.memberId,
                    keyVersion = dorm.keyVersion
                )
                val uploadResult = runCatching {
                    apiClient.upsertPayload(
                        identity.toAuth(),
                        dorm.dormId,
                        UpsertPayloadRequest(
                            keyVersion = dorm.keyVersion,
                            payload = DormPayloadUpload(
                                ivB64 = encrypted.ivB64,
                                ciphertextB64 = encrypted.ciphertextB64,
                                hasFacePhotos = ownPayload.faceObjectIds.isNotEmpty()
                            ),
                            isManualUpdate = false
                        )
                    )
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    DormDiagnosticLog.logSync(
                        message = "自动上传/重传本人寝室密文失败",
                        level = DiagnosticLevel.WARN,
                        dormId = dorm.dormId,
                        keyVersion = dorm.keyVersion,
                        fields = mapOf(
                            "isFirstUpload" to isMyPayloadMissing,
                            "reason" to DormDiagnosticLog.sanitizeDormErrorReason(throwable)
                        )
                    )
                }
                val uploadedState = uploadResult.getOrNull()
                if (uploadedState != null && uploadedState.status == DormRules.STATUS_ACTIVE && uploadedState.dorm != null) {
                    state = uploadedState
                    dorm = uploadedState.dorm
                    persistOwnSyncedPayloadMetadata(
                        ownerPhoneNumber = ownPayload.phoneNumber,
                        payloadHash = ownHash,
                        roomKey = roomKey,
                        keyVersion = dorm.keyVersion
                    )
                    DormDiagnosticLog.logSync(
                        message = if (isMyPayloadMissing) "首次自动上传本人寝室密文成功" else "密钥升级后自动重传本人密文成功",
                        dormId = dorm.dormId,
                        keyVersion = dorm.keyVersion,
                        fields = mapOf("hasFacePhotos" to ownPayload.faceObjectIds.isNotEmpty())
                    )
                }
            }
        }

        // 保存最新寝室元信息（finalKey == null 时清空失效缓存，绝不将旧密钥绑定到新 keyVersion）
        val finalKey = roomKey
        val finalMyRemoteMember = dorm.members.firstOrNull { it.memberId == identity.memberId }
        dataStore.updateData { current ->
            val updatedDormState = applyActiveDormMetadataToLocalState(
                current = current.dormState,
                dorm = dorm,
                resolvedRoomKey = finalKey,
                currentLoginPhone = currentLoginPhone,
                myRemoteMaskedPhone = finalMyRemoteMember?.maskedPhone.orEmpty()
            )
            current.toBuilder().setDormState(updatedDormState).build()
        }

        // 4) 解密其他室友账号并落盘去重同步
        val otherActiveMemberIds = dorm.members
            .filter { it.memberId != identity.memberId }
            .mapTo(HashSet()) { it.memberId }
        var syncReport: DormSyncReport? = null
        val memberStatuses = LinkedHashMap<String, DormMemberLocalSyncStatus>()

        if (finalKey != null) {
            val decryptedRoommates = ArrayList<DormDecryptedRoommate>()
            val decryptFailures = ArrayList<DormMemberSyncFailure>()
            var hasUnresolvedActiveMembers = false

            dorm.members.forEach { member ->
                if (member.memberId == identity.memberId) {
                    memberStatuses[member.memberId] = DormMemberLocalSyncStatus.SELF
                    return@forEach
                }
                val enc = member.payload
                if (enc == null || enc.keyVersion != dorm.keyVersion) {
                    memberStatuses[member.memberId] = DormMemberLocalSyncStatus.WAITING_UPLOAD
                    hasUnresolvedActiveMembers = true
                    return@forEach
                }
                val decryptResult = runCatching {
                    val plaintext = DormCrypto.decryptPayload(
                        roomKey = finalKey,
                        ivB64 = enc.ivB64,
                        ciphertextB64 = enc.ciphertextB64,
                        dormId = dorm.dormId,
                        memberId = member.memberId,
                        keyVersion = enc.keyVersion
                    )
                    json.decodeFromString<DormAccountPayload>(plaintext)
                }
                val decrypted = decryptResult.getOrNull()
                if (decrypted != null) {
                    decryptedRoommates.add(
                        DormDecryptedRoommate(
                            memberId = member.memberId,
                            displayName = member.displayName,
                            expectedMaskedPhone = member.maskedPhone,
                            payloadVersion = enc.payloadVersion,
                            payload = decrypted
                        )
                    )
                } else {
                    hasUnresolvedActiveMembers = true
                    memberStatuses[member.memberId] = DormMemberLocalSyncStatus.DECRYPT_FAILED
                    DormDiagnosticLog.logCrypto(
                        message = "室友账号密文解密失败",
                        level = DiagnosticLevel.ERROR,
                        dormId = dorm.dormId,
                        keyVersion = enc.keyVersion,
                        fields = mapOf(
                            "targetMemberId" to member.memberId,
                            "maskedName" to DormDiagnosticLog.maskName(member.displayName)
                        ),
                        throwable = decryptResult.exceptionOrNull()
                    )
                    decryptFailures.add(
                        DormMemberSyncFailure(
                            memberId = member.memberId,
                            displayName = member.displayName,
                            message = "账号密文解密失败，请等待室友刷新重传"
                        )
                    )
                }
            }

            val engineReport = syncEngine.syncRoommates(
                dormId = dorm.dormId,
                dormName = dorm.dormName,
                myPhoneNumber = currentLoginPhone,
                activeMemberIds = otherActiveMemberIds,
                roommates = decryptedRoommates,
                hasUnresolvedActiveMembers = hasUnresolvedActiveMembers
            )
            val engineFailedIds = engineReport.failedMembers.mapTo(HashSet()) { it.memberId }
            decryptedRoommates.forEach { rm ->
                memberStatuses[rm.memberId] = if (rm.memberId in engineFailedIds) {
                    DormMemberLocalSyncStatus.LOGIN_FAILED
                } else {
                    DormMemberLocalSyncStatus.SYNCED
                }
            }
            val mergedFailures = decryptFailures + engineReport.failedMembers
            syncReport = engineReport.copy(
                failedMembers = mergedFailures
            )
            if (engineReport.newlyImportedCount > 0 || engineReport.removedCount > 0 || mergedFailures.isNotEmpty()) {
                DormDiagnosticLog.logSync(
                    message = "寝室账号池同步完成 (同步=${engineReport.syncedCount}, 新增=${engineReport.newlyImportedCount}, 清理=${engineReport.removedCount}, 失败=${mergedFailures.size})",
                    level = if (mergedFailures.isNotEmpty()) DiagnosticLevel.WARN else DiagnosticLevel.INFO,
                    dormId = dorm.dormId,
                    keyVersion = dorm.keyVersion,
                    fields = mapOf(
                        "memberCount" to dorm.members.size,
                        "syncedCount" to engineReport.syncedCount,
                        "newlyImportedCount" to engineReport.newlyImportedCount,
                        "removedCount" to engineReport.removedCount,
                        "failedCount" to mergedFailures.size,
                        "waitingUploadCount" to memberStatuses.values.count { it == DormMemberLocalSyncStatus.WAITING_UPLOAD }
                    )
                )
            }
        } else {
            // 本机暂未拿到当前版本寝室密钥：准确标记为 KEY_UNAVAILABLE，并照常清理已离群室友
            dorm.members.forEach { member ->
                memberStatuses[member.memberId] = when {
                    member.memberId == identity.memberId -> DormMemberLocalSyncStatus.SELF
                    member.payload == null -> DormMemberLocalSyncStatus.WAITING_UPLOAD
                    else -> DormMemberLocalSyncStatus.KEY_UNAVAILABLE
                }
            }
            val removed = syncEngine.removeDepartedMembersOnly(dorm.dormId, otherActiveMemberIds)
            if (removed > 0) {
                syncReport = DormSyncReport(removedCount = removed)
            }
            DormDiagnosticLog.logSync(
                message = "本机暂未获取到当前版本寝室密钥 (KEY_UNAVAILABLE)",
                level = DiagnosticLevel.WARN,
                dormId = dorm.dormId,
                keyVersion = dorm.keyVersion,
                fields = mapOf(
                    "memberCount" to dorm.members.size,
                    "hasEnvelope" to (dorm.myKeyEnvelope != null),
                    "envelopeKeyVersion" to (dorm.myKeyEnvelope?.keyVersion ?: 0),
                    "removedCount" to removed
                )
            )
        }

        val needsManualUpload = finalMyRemoteMember != null &&
            (finalMyRemoteMember.payload == null || finalMyRemoteMember.payload.keyVersion != dorm.keyVersion)
        val isDirty = !isAccountMismatch && isAccountReady && (computeLocalProfileDirty() || needsManualUpload)
        return DormRefreshOutcome(
            remoteState = state,
            myMemberId = identity.memberId,
            hasRoomKey = finalKey != null,
            needsKeyRotation = dorm.needsKeyRotation,
            syncReport = syncReport,
            isLocalProfileDirty = isDirty,
            isAccountMismatch = isAccountMismatch,
            memberSyncStatuses = memberStatuses
        )
    }

    private suspend fun resolveOrUnwrapRoomKey(
        dorm: DormSnapshotDto,
        identity: DormLocalState
    ): ByteArray? {
        val local = dataStore.data.first().dormState
        if (local.dormId == dorm.dormId &&
            local.keyVersion == dorm.keyVersion &&
            local.keyVersion > 0 &&
            local.roomKeyB64.isNotBlank()
        ) {
            // 若本地缓存的密钥损坏，不要提前返回 null，继续尝试用服务端信封重新解包恢复
            val cachedResult = runCatching { DormCrypto.decodeRoomKey(local.roomKeyB64) }
            cachedResult.getOrNull()?.let { return it }
            DormDiagnosticLog.logCrypto(
                message = "本地缓存寝室密钥解码异常，尝试用服务端信封恢复",
                level = DiagnosticLevel.WARN,
                dormId = dorm.dormId,
                keyVersion = dorm.keyVersion,
                throwable = cachedResult.exceptionOrNull()
            )
        }
        val envelope = dorm.myKeyEnvelope ?: return null
        if (envelope.keyVersion != dorm.keyVersion) return null
        val unwrapResult = runCatching {
            DormCrypto.unwrapRoomKey(
                envelope = DormCrypto.WrappedKeyEnvelope(
                    ephemeralPublicKeyB64 = envelope.ephemeralPublicKeyB64,
                    ivB64 = envelope.ivB64,
                    ciphertextB64 = envelope.ciphertextB64
                ),
                recipientPrivateKeyB64 = identity.ecPrivateKeyB64,
                dormId = dorm.dormId,
                recipientMemberId = identity.memberId,
                keyVersion = envelope.keyVersion
            )
        }
        unwrapResult.exceptionOrNull()?.let { err ->
            DormDiagnosticLog.logCrypto(
                message = "服务端寝室密钥信封解包失败",
                level = DiagnosticLevel.ERROR,
                dormId = dorm.dormId,
                keyVersion = envelope.keyVersion,
                fields = mapOf("senderMemberId" to envelope.senderMemberId),
                throwable = err
            )
        }
        return unwrapResult.getOrNull()
    }

    private suspend fun tryRotateRoomKey(
        dorm: DormSnapshotDto,
        identity: DormLocalState,
        isAccountMismatch: Boolean,
        isAccountReady: Boolean
    ): DormMeStateResponse? {
        val newVersion = dorm.keyVersion + 1
        val newRoomKey = DormCrypto.generateRoomKey()

        val newEnvelopes = LinkedHashMap<String, DormKeyEnvelopeUpload>(dorm.members.size)
        for (member in dorm.members) {
            if (member.publicKeyB64.isBlank()) {
                DormDiagnosticLog.logCrypto(
                    message = "密钥轮换中止：成员缺少公钥",
                    level = DiagnosticLevel.WARN,
                    dormId = dorm.dormId,
                    keyVersion = dorm.keyVersion,
                    fields = mapOf("targetMemberId" to member.memberId)
                )
                return null
            }
            val wrapResult = runCatching {
                DormCrypto.wrapRoomKeyForRecipient(
                    roomKey = newRoomKey,
                    recipientPublicKeyB64 = member.publicKeyB64,
                    dormId = dorm.dormId,
                    recipientMemberId = member.memberId,
                    keyVersion = newVersion
                )
            }
            val wrapped = wrapResult.getOrNull()
            if (wrapped == null) {
                DormDiagnosticLog.logCrypto(
                    message = "密钥轮换中止：成员密钥信封封装失败",
                    level = DiagnosticLevel.WARN,
                    dormId = dorm.dormId,
                    keyVersion = newVersion,
                    fields = mapOf("targetMemberId" to member.memberId),
                    throwable = wrapResult.exceptionOrNull()
                )
                return null
            }
            newEnvelopes[member.memberId] = wrapped.toUpload()
        }

        // 安全策略：密钥轮换仅重传调用方本人且未改动过的账号密文，绝不代写其他室友密文
        val reencryptedPayloads = LinkedHashMap<String, DormPayloadUpload>()
        var reencryptedOwnMeta: Pair<String, String>? = null
        if (!isAccountMismatch && isAccountReady) {
            val latestSnapshot = dataStore.data.first()
            val ownPayload = buildOwnAccountPayload(latestSnapshot)
            val ownHash = computePayloadHash(ownPayload)
            val isUnchanged = latestSnapshot.dormState.lastSyncedPayloadHash.isNotBlank() &&
                latestSnapshot.dormState.lastSyncedPayloadHash == ownHash
            val hasOwnPayloadOnServer = dorm.members.firstOrNull { it.memberId == identity.memberId }?.payload != null
            if (!hasOwnPayloadOnServer || isUnchanged) {
                val reenc = DormCrypto.encryptPayload(
                    roomKey = newRoomKey,
                    plaintextJson = json.encodeToString(ownPayload),
                    dormId = dorm.dormId,
                    memberId = identity.memberId,
                    keyVersion = newVersion
                )
                reencryptedPayloads[identity.memberId] = DormPayloadUpload(
                    ivB64 = reenc.ivB64,
                    ciphertextB64 = reenc.ciphertextB64,
                    hasFacePhotos = ownPayload.faceObjectIds.isNotEmpty()
                )
                reencryptedOwnMeta = ownPayload.phoneNumber to ownHash
            }
        }

        val rotateResult = runCatching {
            val rotated = apiClient.rotateRoomKey(
                identity.toAuth(),
                dorm.dormId,
                RotateKeyRequestBody(
                    expectedKeyVersion = dorm.keyVersion,
                    expectedMemberIds = dorm.members.map { it.memberId },
                    keyEnvelopes = newEnvelopes,
                    reencryptedPayloads = reencryptedPayloads
                )
            )
            if (reencryptedOwnMeta != null) {
                persistOwnSyncedPayloadMetadata(
                    ownerPhoneNumber = reencryptedOwnMeta.first,
                    payloadHash = reencryptedOwnMeta.second,
                    roomKey = newRoomKey,
                    keyVersion = newVersion
                )
            } else {
                dataStore.updateData { current ->
                    current.toBuilder().setDormState(
                        current.dormState.toBuilder()
                            .setKeyVersion(newVersion)
                            .setRoomKeyB64(DormCrypto.encodeRoomKey(newRoomKey))
                            .build()
                    ).build()
                }
            }
            DormDiagnosticLog.logCrypto(
                message = "自动完成离群密钥轮换 (v${dorm.keyVersion} -> v$newVersion)",
                dormId = dorm.dormId,
                keyVersion = newVersion,
                fields = mapOf(
                    "fromKeyVersion" to dorm.keyVersion,
                    "memberCount" to dorm.members.size,
                    "isReencryptedSelf" to (reencryptedOwnMeta != null)
                )
            )
            rotated
        }.recoverCatching { err ->
            if (err is CancellationException) throw err
            // 并发情况下其他室友抢先完成轮换，重新拉取最新状态即可
            if (err is DormApiException && err.httpCode == 409) {
                DormDiagnosticLog.logCrypto(
                    message = "密钥轮换遇并发 409 [${err.errorCode}]，回查最新状态",
                    dormId = dorm.dormId,
                    keyVersion = dorm.keyVersion,
                    fields = mapOf("errorCode" to err.errorCode)
                )
                apiClient.getMyState(identity.toAuth())
            } else {
                DormDiagnosticLog.logCrypto(
                    message = "自动密钥轮换失败",
                    level = DiagnosticLevel.WARN,
                    dormId = dorm.dormId,
                    keyVersion = newVersion,
                    throwable = err
                )
                null
            }
        }
        rotateResult.exceptionOrNull()?.let { throwable ->
            if (throwable is CancellationException) throw throwable
        }
        return rotateResult.getOrNull()
    }

    private suspend fun buildOwnAccountPayload(snapshot: ChaoxingSignFakerDataStore): DormAccountPayload {
        val login = snapshot.loginSession
        checkPredictable(login.phoneNumber.isNotBlank() && login.password.isNotBlank()) {
            "请先使用密码登录本机学习通主账号后再同步到寝室"
        }
        val phone = login.phoneNumber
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

    private suspend fun buildIdentityProfile(identity: DormLocalState): DormIdentityProfileRequest {
        val snapshot = dataStore.data.first()
        val login = snapshot.loginSession
        val displayName = ChaoxingHttpClient.instance?.name?.takeIf { it.isNotBlank() }
            ?: login.name.takeIf { it.isNotBlank() }
            ?: "未命名同学"
        val maskedPhone = DormCrypto.maskPhoneNumber(login.phoneNumber)
        return DormIdentityProfileRequest(
            displayName = displayName,
            maskedPhone = maskedPhone,
            publicKeyB64 = identity.ecPublicKeyB64
        )
    }

    private suspend fun requireLoggedInMainAccount(): String {
        val snapshot = dataStore.data.first()
        val phone = snapshot.loginSession.phoneNumber
        if (phone.isBlank() || snapshot.loginSession.password.isBlank()) {
            throw ChaoxingPredictableException("请先登录学习通主账号（需已保存登录密码）后再使用寝室同步")
        }
        return phone
    }

    private suspend fun bindOwnerPhoneNumber(phoneNumber: String) {
        if (phoneNumber.isBlank()) return
        dataStore.updateData { current ->
            current.toBuilder().setDormState(
                current.dormState.toBuilder()
                    .setOwnerPhoneNumber(phoneNumber)
                    .build()
            ).build()
        }
    }

    private suspend fun persistOwnSyncedPayloadMetadata(
        ownerPhoneNumber: String,
        payloadHash: String,
        roomKey: ByteArray,
        keyVersion: Int
    ) {
        dataStore.updateData { current ->
            current.toBuilder().setDormState(
                current.dormState.toBuilder()
                    .setOwnerPhoneNumber(ownerPhoneNumber)
                    .setLastSyncedPayloadHash(payloadHash)
                    .setRoomKeyB64(DormCrypto.encodeRoomKey(roomKey))
                    .setKeyVersion(keyVersion)
                    .setLastSyncTimestamp(System.currentTimeMillis())
                    .build()
            ).build()
        }
    }

    private suspend fun clearNonActiveDormFields() {
        dataStore.updateData { current ->
            current.toBuilder().setDormState(
                current.dormState.toBuilder()
                    .setDormId("")
                    .setDormName("")
                    .setMembershipStatus(DormRules.STATUS_NONE)
                    .setPendingRequestId("")
                    .setLobbyCode("")
                    .setLobbyExpiresAtMs(0L)
                    .setKeyVersion(0)
                    .setRoomKeyB64("")
                    .setIsLocked(false)
                    .setRole("")
                    .setOwnerPhoneNumber("")
                    .setLastSyncedPayloadHash("")
                    .build()
            ).build()
        }
    }

    private fun computePayloadHash(payload: DormAccountPayload): String {
        val canonical = listOf(
            payload.phoneNumber,
            payload.encryptedPassword,
            payload.userName,
            payload.faceObjectIds.joinToString(","),
            payload.deviceCode.orEmpty(),
            payload.uniqueId.orEmpty(),
            payload.deviceModel.orEmpty()
        ).joinToString("|")
        return DormCrypto.sha256Hex(canonical)
    }

    private fun DormLocalState.toAuth(): DormAuthCredentials =
        DormAuthCredentials(memberId = memberId, authSecret = authSecret)

    private fun DormCrypto.WrappedKeyEnvelope.toUpload(): DormKeyEnvelopeUpload =
        DormKeyEnvelopeUpload(
            ephemeralPublicKeyB64 = ephemeralPublicKeyB64,
            ivB64 = ivB64,
            ciphertextB64 = ciphertextB64
        )
}

/**
 * 纯函数：初始化本地设备 E2EE 身份与默认人脸共享偏好。
 * 未登录主账号时仅生成密钥身份，绝不将 isFacePreferenceInitialized 固化为空列表，
 * 以便用户登录后首次进入寝室时自动勾选其真实人脸照片。
 */
internal fun applyIdentityInitializationToStore(
    current: ChaoxingSignFakerDataStore,
    newMemberId: String,
    newSecret: String,
    keyPair: DormCrypto.EcKeyPairEncoded?
): ChaoxingSignFakerDataStore {
    val existing = current.dormState
    val builder = existing.toBuilder()
    var isChanged = false

    val isIdentityMissing = existing.memberId.isBlank() ||
        existing.authSecret.isBlank() ||
        existing.ecPublicKeyB64.isBlank() ||
        existing.ecPrivateKeyB64.isBlank()
    if (isIdentityMissing && keyPair != null && newMemberId.isNotBlank() && newSecret.isNotBlank()) {
        builder
            .setMemberId(newMemberId)
            .setAuthSecret(newSecret)
            .setEcPublicKeyB64(keyPair.publicKeyB64)
            .setEcPrivateKeyB64(keyPair.privateKeyB64)
        isChanged = true
    }

    val loginPhone = current.loginSession.phoneNumber
    if (!existing.isFacePreferenceInitialized && loginPhone.isNotBlank()) {
        val defaultFaces = current.faceRecognitionConfiguresMap[loginPhone]
            ?.imagesList
            .orEmpty()
            .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
            .map { it.objectId }
        builder
            .setIsAttachFacePhotos(true)
            .setIsFacePreferenceInitialized(true)
            .clearSelectedFaceObjectIds()
            .addAllSelectedFaceObjectIds(defaultFaces)
        isChanged = true
    }

    return if (isChanged) {
        current.toBuilder().setDormState(builder.build()).build()
    } else {
        current
    }
}

/**
 * 纯函数：将 ACTIVE 寝室元信息安全写入本地 DormLocalState。
 * 仅在成功解出当前版本寝室对称密钥（resolvedRoomKey != null）时写入 keyVersion 与 roomKeyB64；
 * 若未能解出密钥则强制清空本地密钥缓存与版本号，彻底杜绝旧密钥污染新版本号的致命问题。
 */
internal fun applyActiveDormMetadataToLocalState(
    current: DormLocalState,
    dorm: DormSnapshotDto,
    resolvedRoomKey: ByteArray?,
    currentLoginPhone: String,
    myRemoteMaskedPhone: String = ""
): DormLocalState {
    val builder = current.toBuilder()
        .setDormId(dorm.dormId)
        .setDormName(dorm.dormName)
        .setMembershipStatus(DormRules.STATUS_ACTIVE)
        .setMaxMembers(dorm.maxMembers)
        .setIsLocked(dorm.isLocked)
        .setRole(dorm.myRole)
        .setPendingRequestId("")
        .setLobbyCode("")
        .setLobbyExpiresAtMs(0L)

    if (resolvedRoomKey != null) {
        builder
            .setKeyVersion(dorm.keyVersion)
            .setRoomKeyB64(DormCrypto.encodeRoomKey(resolvedRoomKey))
    } else {
        builder
            .setKeyVersion(0)
            .setRoomKeyB64("")
    }

    val isMaskedPhoneCompatible = myRemoteMaskedPhone.isBlank() ||
        DormCrypto.maskPhoneNumber(currentLoginPhone) == myRemoteMaskedPhone
    if (current.ownerPhoneNumber.isBlank() && currentLoginPhone.isNotBlank() && isMaskedPhoneCompatible) {
        builder.setOwnerPhoneNumber(currentLoginPhone)
    }
    return builder.build()
}
