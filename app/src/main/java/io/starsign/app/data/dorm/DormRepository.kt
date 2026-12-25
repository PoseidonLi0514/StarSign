package io.starsign.app.data.dorm

import android.content.Context
import androidx.datastore.core.DataStore
import io.starsign.app.api.ChaoxingDeviceInfoHelper
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.DormLocalState
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.checkPredictable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal data class DormRefreshOutcome(
    val remoteState: DormMeStateResponse,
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
    FAILED
}

/**
 * 寝室端到端同步核心仓库：
 * - 统一管理设备 E2EE 密钥身份、面对面建寝大厅、补录邀请与过半审批、离群密钥轮换与显式凭据更新；
 * - 严格遵守“改密/改人脸后由用户点一下确认再同步”，绝不静默上传更新后的敏感凭据。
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

    val isServerConfigured: Boolean
        get() = apiClient.isConfigured

    suspend fun ensureLocalIdentity(): DormLocalState {
        var identity = dataStore.data.first().dormState
        if (identity.memberId.isNotBlank() &&
            identity.authSecret.isNotBlank() &&
            identity.ecPublicKeyB64.isNotBlank() &&
            identity.ecPrivateKeyB64.isNotBlank()
        ) {
            return identity
        }
        val keyPair = DormCrypto.generateEcKeyPair()
        val newMemberId = DormCrypto.generateMemberId()
        val newSecret = DormCrypto.generateMemberIdentitySecret()
        dataStore.updateData { current ->
            val existing = current.dormState
            if (existing.memberId.isNotBlank() && existing.ecPrivateKeyB64.isNotBlank()) {
                identity = existing
                return@updateData current
            }
            val loginPhone = current.loginSession.phoneNumber
            val defaultFaces = current.faceRecognitionConfiguresMap[loginPhone]
                ?.imagesList
                .orEmpty()
                .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
                .map { it.objectId }
            val built = existing.toBuilder()
                .setMemberId(newMemberId)
                .setAuthSecret(newSecret)
                .setEcPublicKeyB64(keyPair.publicKeyB64)
                .setEcPrivateKeyB64(keyPair.privateKeyB64)
                .apply {
                    if (!existing.isFacePreferenceInitialized) {
                        setIsAttachFacePhotos(true)
                        setIsFacePreferenceInitialized(true)
                        clearSelectedFaceObjectIds()
                        addAllSelectedFaceObjectIds(defaultFaces)
                    }
                }
                .build()
            identity = built
            current.toBuilder().setDormState(built).build()
        }
        return identity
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
        if (dorm.membershipStatus != "ACTIVE" || dorm.lastSyncedPayloadHash.isBlank()) return false
        if (snapshot.loginSession.phoneNumber.isBlank() || snapshot.loginSession.password.isBlank()) return false
        if (dorm.ownerPhoneNumber.isNotBlank() && dorm.ownerPhoneNumber != snapshot.loginSession.phoneNumber) {
            return false
        }
        val currentPayload = buildOwnAccountPayload(snapshot)
        return computePayloadHash(currentPayload) != dorm.lastSyncedPayloadHash
    }

    /** 拉取最新寝室状态并按当前状态执行解包、自动密钥轮换、首传或账号池去重同步。 */
    suspend fun refreshAndSync(): DormRefreshOutcome {
        val identity = ensureLocalIdentity()
        val auth = identity.toAuth()
        val profile = buildIdentityProfile(identity)

        val remoteState = runCatching {
            apiClient.getMyState(auth)
        }.recoverCatching { err ->
            if (err is CancellationException) throw err
            if (err is DormApiException && err.httpCode == 401) {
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
        requireLoggedInMainAccount()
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
        return handleRemoteState(remote, identity)
    }

    suspend fun joinLobby(lobbyCode: String): DormRefreshOutcome {
        requireLoggedInMainAccount()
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
        return handleRemoteState(remote, identity)
    }

    /** 发起人核对大厅名单后生成寝室对称密钥，逐人公钥信封封装并封口建寝。 */
    suspend fun sealLobby(
        dormId: String,
        expectedMembers: List<DormMemberDto>,
        isAttachFacePhotos: Boolean,
        selectedFaceObjectIds: List<String>
    ): DormRefreshOutcome {
        requireLoggedInMainAccount()
        updateFacePreference(isAttachFacePhotos, selectedFaceObjectIds)
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()
        val ownPayload = buildOwnAccountPayload(snapshot)
        val payloadJson = json.encodeToString(ownPayload)
        val roomKey = DormCrypto.generateRoomKey()

        val envelopes = LinkedHashMap<String, DormKeyEnvelopeUpload>(expectedMembers.size)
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
        requireLoggedInMainAccount()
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
            checkPredictable(local.roomKeyB64.isNotBlank() && local.keyVersion > 0) {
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
                decision = "APPROVE",
                keyVersion = local.keyVersion,
                keyEnvelope = wrapped.toUpload()
            )
        } else {
            VoteJoinRequestBody(decision = "REJECT")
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
        updateFacePreference(isAttachFacePhotos, selectedFaceObjectIds)
        val identity = ensureLocalIdentity()
        val snapshot = dataStore.data.first()
        val local = snapshot.dormState
        checkPredictable(local.membershipStatus == "ACTIVE" && local.dormId.isNotBlank()) {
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

    /** 主动退出寝室并按选法 A 彻底清理本地所有寝室同步账号。 */
    suspend fun leaveDorm(dormId: String): Pair<DormRefreshOutcome, Int> {
        val identity = ensureLocalIdentity()
        val remote = apiClient.leaveDorm(identity.toAuth(), dormId)
        val removedCount = syncEngine.cleanupAfterDormExit(dormId)
        val outcome = handleRemoteState(remote, identity, isSkipAutoExitNotice = true)
        return outcome to removedCount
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
            if (isApprove) "APPROVE" else "REJECT"
        )
        return handleRemoteState(remote, identity)
    }

    // ---------- 内部状态机收敛 ----------

    private suspend fun handleRemoteState(
        initialState: DormMeStateResponse,
        identity: DormLocalState,
        isSkipAutoExitNotice: Boolean = false
    ): DormRefreshOutcome {
        var state = initialState
        val localBefore = dataStore.data.first().dormState

        if (state.status == "NONE") {
            val wasActive = localBefore.membershipStatus == "ACTIVE" || localBefore.syncedPhoneNumbersCount > 0
            val notice = if (wasActive && !isSkipAutoExitNotice) {
                val removed = syncEngine.cleanupAfterDormExit(localBefore.dormId)
                "你已不在原寝室中，已自动清理本地 $removed 个寝室同步账号。如有安全顾虑，建议修改一次学习通密码。"
            } else {
                clearNonActiveDormFields()
                state.recentRejected?.let { rejected ->
                    "加入「${rejected.dormName}」的申请已被室友标记为不认识并拒绝"
                }
            }
            return DormRefreshOutcome(remoteState = state, noticeMessage = notice)
        }

        if (state.status == "LOBBY" && state.dorm != null) {
            val dorm = state.dorm
            dataStore.updateData { current ->
                current.toBuilder().setDormState(
                    current.dormState.toBuilder()
                        .setDormId(dorm.dormId)
                        .setDormName(dorm.dormName)
                        .setMembershipStatus("LOBBY")
                        .setLobbyCode(dorm.lobbyCode.orEmpty())
                        .setLobbyExpiresAtMs(dorm.lobbyExpiresAtMs ?: 0L)
                        .setMaxMembers(dorm.maxMembers)
                        .setRole(dorm.myRole)
                        .build()
                ).build()
            }
            return DormRefreshOutcome(remoteState = state)
        }

        if (state.status == "PENDING" && state.pendingRequest != null) {
            val pending = state.pendingRequest
            dataStore.updateData { current ->
                current.toBuilder().setDormState(
                    current.dormState.toBuilder()
                        .setDormId(pending.dormId)
                        .setDormName(pending.dormName)
                        .setMembershipStatus("PENDING")
                        .setPendingRequestId(pending.requestId)
                        .setLobbyCode("")
                        .setLobbyExpiresAtMs(0L)
                        .build()
                ).build()
            }
            return DormRefreshOutcome(remoteState = state)
        }

        // ACTIVE 状态收敛
        var dorm = state.dorm ?: return DormRefreshOutcome(remoteState = state)
        val snapshot = dataStore.data.first()
        val currentLoginPhone = snapshot.loginSession.phoneNumber
        val isAccountMismatch = localBefore.ownerPhoneNumber.isNotBlank() &&
            currentLoginPhone.isNotBlank() &&
            localBefore.ownerPhoneNumber != currentLoginPhone

        // 1) 解包当前版本的寝室对称密钥
        var roomKey = resolveOrUnwrapRoomKey(dorm, identity)

        // 2) 若有成员退出/被移出且本机持有旧密钥，自动执行离群密钥轮换，确保离开者无法解密后续更新
        if (dorm.needsKeyRotation && roomKey != null && dorm.keyVersion > 0) {
            val rotatedState = tryRotateRoomKey(dorm, identity, roomKey)
            if (rotatedState != null) {
                state = rotatedState
                dorm = rotatedState.dorm ?: dorm
                roomKey = resolveOrUnwrapRoomKey(dorm, identity)
            }
        }

        // 3) 首次正式加入寝室（服务端尚无本人加密账号）时，自动完成首次上传；后续变更仍需用户手动点击
        val myRemoteMember = dorm.members.firstOrNull { it.memberId == identity.memberId }
        if (myRemoteMember?.payload == null && roomKey != null && !isAccountMismatch && isLocalAccountReadyForDorm()) {
            val latestSnapshot = dataStore.data.first()
            val ownPayload = buildOwnAccountPayload(latestSnapshot)
            val encrypted = DormCrypto.encryptPayload(
                roomKey = roomKey,
                plaintextJson = json.encodeToString(ownPayload),
                dormId = dorm.dormId,
                memberId = identity.memberId,
                keyVersion = dorm.keyVersion
            )
            state = apiClient.upsertPayload(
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
            dorm = state.dorm ?: dorm
            persistOwnSyncedPayloadMetadata(
                ownerPhoneNumber = ownPayload.phoneNumber,
                payloadHash = computePayloadHash(ownPayload),
                roomKey = roomKey,
                keyVersion = dorm.keyVersion
            )
        }

        // 保存最新寝室元信息
        val finalKey = roomKey
        dataStore.updateData { current ->
            val builder = current.dormState.toBuilder()
                .setDormId(dorm.dormId)
                .setDormName(dorm.dormName)
                .setMembershipStatus("ACTIVE")
                .setKeyVersion(dorm.keyVersion)
                .setMaxMembers(dorm.maxMembers)
                .setIsLocked(dorm.isLocked)
                .setRole(dorm.myRole)
                .setPendingRequestId("")
                .setLobbyCode("")
                .setLobbyExpiresAtMs(0L)
            if (finalKey != null) {
                builder.setRoomKeyB64(DormCrypto.encodeRoomKey(finalKey))
            }
            if (current.dormState.ownerPhoneNumber.isBlank() && currentLoginPhone.isNotBlank()) {
                builder.setOwnerPhoneNumber(currentLoginPhone)
            }
            current.toBuilder().setDormState(builder.build()).build()
        }

        // 4) 解密其他室友账号并落盘去重同步
        var syncReport: DormSyncReport? = null
        val memberStatuses = LinkedHashMap<String, DormMemberLocalSyncStatus>()
        if (finalKey != null) {
            val decryptedRoommates = ArrayList<DormDecryptedRoommate>()
            dorm.members.forEach { member ->
                if (member.memberId == identity.memberId) {
                    memberStatuses[member.memberId] = DormMemberLocalSyncStatus.SELF
                    return@forEach
                }
                val enc = member.payload
                if (enc == null) {
                    memberStatuses[member.memberId] = DormMemberLocalSyncStatus.WAITING_UPLOAD
                    return@forEach
                }
                if (enc.keyVersion != dorm.keyVersion) {
                    memberStatuses[member.memberId] = DormMemberLocalSyncStatus.WAITING_UPLOAD
                    return@forEach
                }
                val decrypted = runCatching {
                    val plaintext = DormCrypto.decryptPayload(
                        roomKey = finalKey,
                        ivB64 = enc.ivB64,
                        ciphertextB64 = enc.ciphertextB64,
                        dormId = dorm.dormId,
                        memberId = member.memberId,
                        keyVersion = enc.keyVersion
                    )
                    json.decodeFromString<DormAccountPayload>(plaintext)
                }.getOrNull()
                if (decrypted != null) {
                    decryptedRoommates.add(
                        DormDecryptedRoommate(
                            memberId = member.memberId,
                            displayName = member.displayName,
                            payloadVersion = enc.payloadVersion,
                            payload = decrypted
                        )
                    )
                } else {
                    memberStatuses[member.memberId] = DormMemberLocalSyncStatus.FAILED
                }
            }

            syncReport = syncEngine.syncRoommates(
                dormId = dorm.dormId,
                dormName = dorm.dormName,
                myPhoneNumber = currentLoginPhone,
                roommates = decryptedRoommates
            )
            val failedIds = syncReport.failedMembers.mapTo(HashSet()) { it.memberId }
            decryptedRoommates.forEach { rm ->
                memberStatuses[rm.memberId] = if (rm.memberId in failedIds) {
                    DormMemberLocalSyncStatus.FAILED
                } else {
                    DormMemberLocalSyncStatus.SYNCED
                }
            }
        }

        val isDirty = !isAccountMismatch && computeLocalProfileDirty()
        return DormRefreshOutcome(
            remoteState = state,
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
            local.roomKeyB64.isNotBlank()
        ) {
            return runCatching { DormCrypto.decodeRoomKey(local.roomKeyB64) }.getOrNull()
        }
        val envelope = dorm.myKeyEnvelope ?: return null
        if (envelope.keyVersion != dorm.keyVersion) return null
        return runCatching {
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
        }.getOrNull()
    }

    private suspend fun tryRotateRoomKey(
        dorm: DormSnapshotDto,
        identity: DormLocalState,
        oldRoomKey: ByteArray
    ): DormMeStateResponse? {
        val newVersion = dorm.keyVersion + 1
        val newRoomKey = DormCrypto.generateRoomKey()

        val newEnvelopes = LinkedHashMap<String, DormKeyEnvelopeUpload>(dorm.members.size)
        for (member in dorm.members) {
            if (member.publicKeyB64.isBlank()) return null
            val wrapped = runCatching {
                DormCrypto.wrapRoomKeyForRecipient(
                    roomKey = newRoomKey,
                    recipientPublicKeyB64 = member.publicKeyB64,
                    dormId = dorm.dormId,
                    recipientMemberId = member.memberId,
                    keyVersion = newVersion
                )
            }.getOrNull() ?: return null
            newEnvelopes[member.memberId] = wrapped.toUpload()
        }

        val reencryptedPayloads = LinkedHashMap<String, DormPayloadUpload>()
        for (member in dorm.members) {
            val enc = member.payload ?: continue
            if (enc.keyVersion != dorm.keyVersion) continue
            val plaintext = runCatching {
                DormCrypto.decryptPayload(
                    roomKey = oldRoomKey,
                    ivB64 = enc.ivB64,
                    ciphertextB64 = enc.ciphertextB64,
                    dormId = dorm.dormId,
                    memberId = member.memberId,
                    keyVersion = enc.keyVersion
                )
            }.getOrNull() ?: continue
            val reenc = DormCrypto.encryptPayload(
                roomKey = newRoomKey,
                plaintextJson = plaintext,
                dormId = dorm.dormId,
                memberId = member.memberId,
                keyVersion = newVersion
            )
            reencryptedPayloads[member.memberId] = DormPayloadUpload(
                ivB64 = reenc.ivB64,
                ciphertextB64 = reenc.ciphertextB64,
                hasFacePhotos = enc.hasFacePhotos
            )
        }

        return runCatching {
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
            dataStore.updateData { current ->
                current.toBuilder().setDormState(
                    current.dormState.toBuilder()
                        .setKeyVersion(newVersion)
                        .setRoomKeyB64(DormCrypto.encodeRoomKey(newRoomKey))
                        .build()
                ).build()
            }
            rotated
        }.recoverCatching { err ->
            if (err is CancellationException) throw err
            // 并发情况下其他室友抢先完成轮换，重新拉取最新状态即可
            if (err is DormApiException && err.httpCode == 409) {
                apiClient.getMyState(identity.toAuth())
            } else {
                null
            }
        }.getOrNull()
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

    private suspend fun requireLoggedInMainAccount() {
        val snapshot = dataStore.data.first()
        if (snapshot.loginSession.phoneNumber.isBlank() || snapshot.loginSession.password.isBlank()) {
            throw ChaoxingPredictableException("请先登录学习通主账号（需已保存登录密码）后再使用寝室同步")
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
                    .setMembershipStatus("NONE")
                    .setPendingRequestId("")
                    .setLobbyCode("")
                    .setLobbyExpiresAtMs(0L)
                    .setKeyVersion(0)
                    .setRoomKeyB64("")
                    .setIsLocked(false)
                    .setRole("")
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
