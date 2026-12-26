package io.starsign.app.data.dorm

import kotlinx.serialization.Serializable
import java.net.URLDecoder

/**
 * 寝室端到端同步协议模型与纯规则函数。
 * 所有网络字段名与 server/dorm-sync/dorm_server.py 严格一一对应。
 */
internal object DormRules {
    const val MIN_MAX_MEMBERS = 2
    const val MAX_MAX_MEMBERS = 20
    const val DEFAULT_MAX_MEMBERS = 12
    const val DEFAULT_INVITE_TTL_MINUTES = 15

    const val STATUS_NONE = "NONE"
    const val STATUS_LOBBY = "LOBBY"
    const val STATUS_PENDING = "PENDING"
    const val STATUS_ACTIVE = "ACTIVE"

    const val ROLE_OWNER = "OWNER"
    const val ROLE_MEMBER = "MEMBER"

    const val DECISION_APPROVE = "APPROVE"
    const val DECISION_REJECT = "REJECT"

    const val ERROR_UNAUTHORIZED = "UNAUTHORIZED"
    const val ERROR_INVALID_APP_TOKEN = "INVALID_APP_TOKEN"
    const val ERROR_REQUEST_RESOLVED = "REQUEST_RESOLVED"
    const val ERROR_PROPOSAL_RESOLVED = "PROPOSAL_RESOLVED"
    const val ERROR_NOT_ACTIVE_MEMBER = "NOT_ACTIVE_MEMBER"
    const val ERROR_LOBBY_MEMBERS_CHANGED = "LOBBY_MEMBERS_CHANGED"
    const val ERROR_STALE_KEY_VERSION = "STALE_KEY_VERSION"
    const val ERROR_KEY_ROTATION_REQUIRED = "KEY_ROTATION_REQUIRED"
    const val ERROR_TWO_MEMBER_DORM_USE_LEAVE = "TWO_MEMBER_DORM_USE_LEAVE"
    const val ERROR_APPLICANT_ALREADY_IN_DORM = "APPLICANT_ALREADY_IN_DORM"
    const val ERROR_DORM_LOCKED = "DORM_LOCKED"
    const val ERROR_DORM_FULL = "DORM_FULL"
    const val ERROR_LOBBY_NOT_FOUND = "LOBBY_NOT_FOUND"
    const val ERROR_MEMBER_NOT_FOUND = "MEMBER_NOT_FOUND"
    const val ERROR_REQUEST_NOT_FOUND = "REQUEST_NOT_FOUND"
    const val ERROR_PROPOSAL_NOT_FOUND = "PROPOSAL_NOT_FOUND"
    const val ERROR_KICK_PROPOSAL_EXISTS = "KICK_PROPOSAL_EXISTS"
    const val ERROR_PROFILE_LOCKED = "PROFILE_LOCKED"

    const val DEFAULT_LOBBY_TTL_MINUTES = 3
    val MEMBER_PRESETS = listOf(2, 4, 6, 8, 10, 12, 16, 20)
    val LOBBY_TTL_OPTIONS = listOf(1, 3, 5)
    val INVITE_TTL_OPTIONS = listOf(10, 15, 30, 60)
    val CONFLICT_AUTO_REFRESH_ERRORS = setOf(
        ERROR_REQUEST_RESOLVED,
        ERROR_PROPOSAL_RESOLVED,
        ERROR_NOT_ACTIVE_MEMBER,
        ERROR_LOBBY_MEMBERS_CHANGED,
        ERROR_STALE_KEY_VERSION,
        ERROR_KEY_ROTATION_REQUIRED,
        ERROR_TWO_MEMBER_DORM_USE_LEAVE,
        ERROR_APPLICANT_ALREADY_IN_DORM,
        ERROR_DORM_LOCKED,
        ERROR_DORM_FULL,
        ERROR_LOBBY_NOT_FOUND,
        ERROR_MEMBER_NOT_FOUND,
        ERROR_REQUEST_NOT_FOUND,
        ERROR_PROPOSAL_NOT_FOUND,
        ERROR_KICK_PROPOSAL_EXISTS
    )

    // 仅匹配合法查询字符集，避免被分享文本中的中文/英文标点（如 ）」】!）截断或污染 token
    private val INVITE_URL_REGEX = Regex("""starsign://dorm-join\?([A-Za-z0-9_~%+&=-]+)""")

    /** 严格过半数审批门槛（>50%），2 人及以上时自动满足至少 2 票。 */
    fun approvalThreshold(voterCount: Int): Int =
        if (voterCount <= 1) 1 else (voterCount / 2) + 1

    data class ParsedDormInvite(
        val dormId: String,
        val inviteToken: String
    )

    /**
     * 解析扫描或粘贴的寝室邀请文本，支持：
     * - 完整深链：`starsign://dorm-join?dormId=xxx&token=yyy`
     * - 夹带中文提示语与各类标点符号的分享文本（按严格查询字符集提取）
     */
    fun parseInviteInput(raw: String): ParsedDormInvite? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val match = INVITE_URL_REGEX.find(text) ?: return null
        val query = match.groupValues.getOrNull(1).orEmpty()
        if (query.isEmpty()) return null
        val params = LinkedHashMap<String, String>()
        query.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = pair.substring(0, eq)
                val v = runCatching {
                    URLDecoder.decode(pair.substring(eq + 1), Charsets.UTF_8.name())
                }.getOrDefault(pair.substring(eq + 1))
                params[k] = v
            }
        }
        val dormId = params["dormId"]?.trim().orEmpty()
        val token = params["token"]?.trim().orEmpty()
        if (dormId.isEmpty() || token.isEmpty()) return null
        return ParsedDormInvite(dormId = dormId, inviteToken = token)
    }
}

/** 仅在客户端本地加密/解密的账号池明文载荷，服务端永远不可见。 */
@Serializable
internal data class DormAccountPayload(
    val phoneNumber: String,
    val encryptedPassword: String,
    val userName: String,
    val faceObjectIds: List<String> = emptyList(),
    val deviceCode: String? = null,
    val uniqueId: String? = null,
    val deviceModel: String? = null,
    val updatedAtMs: Long = 0L
)

@Serializable
internal data class DormKeyEnvelopeDto(
    val keyVersion: Int = 0,
    val senderMemberId: String = "",
    val ephemeralPublicKeyB64: String,
    val ivB64: String,
    val ciphertextB64: String
)

@Serializable
internal data class DormEncryptedPayloadDto(
    val keyVersion: Int = 0,
    val payloadVersion: Long = 0L,
    val ivB64: String,
    val ciphertextB64: String,
    val hasFacePhotos: Boolean = false,
    val updatedAtMs: Long = 0L
)

@Serializable
internal data class DormMemberDto(
    val memberId: String,
    val role: String,
    val displayName: String,
    val maskedPhone: String,
    val publicKeyB64: String = "",
    val joinedAtMs: Long = 0L,
    val payload: DormEncryptedPayloadDto? = null
)

@Serializable
internal data class DormInviteDto(
    val dormId: String = "",
    val inviteToken: String,
    val inviteUrl: String,
    val expiresAtMs: Long,
    val createdByName: String = ""
)

@Serializable
internal data class DormPendingJoinRequestDto(
    val requestId: String,
    val applicantMemberId: String,
    val displayName: String,
    val maskedPhone: String,
    val publicKeyB64: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val approveCount: Int,
    val requiredApprovals: Int,
    val approverNames: List<String> = emptyList(),
    val hasMyVote: Boolean = false
)

@Serializable
internal data class DormPendingKickProposalDto(
    val proposalId: String,
    val targetMemberId: String,
    val targetDisplayName: String,
    val targetMaskedPhone: String,
    val initiatorDisplayName: String,
    val reason: String = "",
    val approveCount: Int,
    val rejectCount: Int,
    val requiredApprovals: Int,
    val approverNames: List<String> = emptyList(),
    val myDecision: String? = null,
    val canVote: Boolean = true,
    val createdAtMs: Long = 0L,
    val expiresAtMs: Long = 0L
)

@Serializable
internal data class DormEventDto(
    val eventId: Long,
    val eventType: String,
    val summary: String,
    val createdAtMs: Long
)

@Serializable
internal data class DormSnapshotDto(
    val dormId: String,
    val dormName: String,
    val ownerMemberId: String,
    val myRole: String,
    val maxMembers: Int,
    val isLocked: Boolean = false,
    val lobbyCode: String? = null,
    val lobbyExpiresAtMs: Long? = null,
    val keyVersion: Int = 0,
    val needsKeyRotation: Boolean = false,
    val membershipEpoch: Long = 0L,
    val myKeyEnvelope: DormKeyEnvelopeDto? = null,
    val activeInvite: DormInviteDto? = null,
    val members: List<DormMemberDto> = emptyList(),
    val pendingJoinRequests: List<DormPendingJoinRequestDto> = emptyList(),
    val pendingKickProposals: List<DormPendingKickProposalDto> = emptyList(),
    val events: List<DormEventDto> = emptyList()
)

@Serializable
internal data class DormMyPendingRequestDto(
    val requestId: String,
    val dormId: String,
    val dormName: String,
    val approveCount: Int,
    val requiredApprovals: Int,
    val approverNames: List<String> = emptyList(),
    val createdAtMs: Long = 0L,
    val expiresAtMs: Long = 0L
)

@Serializable
internal data class DormRecentRejectedDto(
    val requestId: String,
    val dormId: String,
    val dormName: String,
    val resolvedAtMs: Long
)

@Serializable
internal data class DormMeStateResponse(
    val status: String,
    val serverTimeMs: Long = 0L,
    val dorm: DormSnapshotDto? = null,
    val pendingRequest: DormMyPendingRequestDto? = null,
    val recentRejected: DormRecentRejectedDto? = null
)

@Serializable
internal data class DormInvitePreviewResponse(
    val dormId: String,
    val dormName: String,
    val ownerName: String,
    val memberCount: Int,
    val maxMembers: Int,
    val requiredApprovals: Int,
    val expiresAtMs: Long,
    val members: List<DormMemberDto> = emptyList()
)

@Serializable
internal data class DormErrorResponse(
    val error: String = "",
    val message: String = ""
)

// ---------- 请求体 ----------

@Serializable
internal data class DormIdentityProfileRequest(
    val displayName: String,
    val maskedPhone: String,
    val publicKeyB64: String
)

@Serializable
internal data class CreateLobbyRequest(
    val dormName: String,
    val maxMembers: Int,
    val ttlMinutes: Int,
    val displayName: String,
    val maskedPhone: String,
    val publicKeyB64: String
)

@Serializable
internal data class JoinLobbyRequest(
    val lobbyCode: String,
    val displayName: String,
    val maskedPhone: String,
    val publicKeyB64: String
)

@Serializable
internal data class TargetMemberRequest(
    val targetMemberId: String,
    val reason: String = ""
)

@Serializable
internal data class SealLobbyRequest(
    val expectedMemberIds: List<String>,
    val expectedMemberPublicKeys: Map<String, String> = emptyMap(),
    val keyEnvelopes: Map<String, DormKeyEnvelopeUpload>,
    val creatorPayload: DormPayloadUpload
)

@Serializable
internal data class DormKeyEnvelopeUpload(
    val ephemeralPublicKeyB64: String,
    val ivB64: String,
    val ciphertextB64: String
)

@Serializable
internal data class DormPayloadUpload(
    val ivB64: String,
    val ciphertextB64: String,
    val hasFacePhotos: Boolean
)

@Serializable
internal data class CreateInviteRequest(
    val ttlMinutes: Int
)

@Serializable
internal data class InviteTokenRequest(
    val dormId: String,
    val inviteToken: String,
    val displayName: String? = null,
    val maskedPhone: String? = null,
    val publicKeyB64: String? = null
)

@Serializable
internal data class VoteJoinRequestBody(
    val decision: String,
    val keyVersion: Int? = null,
    val keyEnvelope: DormKeyEnvelopeUpload? = null
)

@Serializable
internal data class UpsertPayloadRequest(
    val keyVersion: Int,
    val payload: DormPayloadUpload,
    val isManualUpdate: Boolean
)

@Serializable
internal data class UpdateDormSettingsRequest(
    val isLocked: Boolean? = null,
    val maxMembers: Int? = null,
    val dormName: String? = null
)

@Serializable
internal data class VoteKickRequestBody(
    val decision: String
)

@Serializable
internal data class RotateKeyRequestBody(
    val expectedKeyVersion: Int,
    val expectedMemberIds: List<String>,
    val keyEnvelopes: Map<String, DormKeyEnvelopeUpload>,
    val reencryptedPayloads: Map<String, DormPayloadUpload>
)
