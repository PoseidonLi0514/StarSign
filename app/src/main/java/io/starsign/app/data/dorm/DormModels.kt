package io.starsign.app.data.dorm

import kotlinx.serialization.Serializable
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.max

/** 客户端 AES-256-GCM 密文内部的账号载荷明文结构（服务端不可见）。 */
@Serializable
internal data class DormAccountPayload(
    val phoneNumber: String,
    val encryptedPassword: String,
    val userName: String = "",
    val faceObjectIds: List<String> = emptyList(),
    val deviceCode: String? = null,
    val uniqueId: String? = null,
    val deviceModel: String? = null,
    val updatedAtMs: Long = 0L
)

// ====================== 请求 DTO（/v2/*） ======================

@Serializable
internal data class DormIdentityProfileRequest(
    val displayName: String,
    val maskedPhone: String
)

@Serializable
internal data class DormEncryptedAccountUpload(
    val phoneHash: String,
    val displayName: String,
    val maskedPhone: String,
    val hasFacePhotos: Boolean = false,
    val ivB64: String,
    val ciphertextB64: String
)

@Serializable
internal data class CreateDormRequest(
    val dormId: String,
    val dormName: String,
    val maxMembers: Int,
    val displayName: String,
    val maskedPhone: String,
    val selfAccount: DormEncryptedAccountUpload,
    val preImportAccounts: List<DormEncryptedAccountUpload> = emptyList()
)

@Serializable
internal data class UpdateDormSettingsRequest(
    val dormName: String? = null,
    val maxMembers: Int? = null,
    val isLocked: Boolean? = null
)

@Serializable
internal data class TransferOwnerRequest(
    val targetMemberId: String
)

@Serializable
internal data class BatchAccountsRequest(
    val accounts: List<DormEncryptedAccountUpload>
)

@Serializable
internal data class CreateInviteRequest(
    val ttlMinutes: Int = DormRules.DEFAULT_INVITE_TTL_MINUTES,
    val maxUses: Int? = null,
    val requiresApproval: Boolean = false
)

@Serializable
internal data class PreviewInviteRequest(
    val dormId: String,
    val inviteCode: String
)

@Serializable
internal data class JoinByInviteRequest(
    val dormId: String,
    val inviteCode: String,
    val displayName: String,
    val maskedPhone: String,
    val account: DormEncryptedAccountUpload
)

@Serializable
internal data class DecideRequest(
    val decision: String
)

@Serializable
internal data class UpsertDormSignStatsRequest(
    val otherUserSign: Int = 0,
    val photoSign: Int = 0,
    val locationSign: Int = 0,
    val qrcodeSign: Int = 0,
    val clickSign: Int = 0,
    val gestureSign: Int = 0,
    val passwordSign: Int = 0
)

// ====================== 响应 DTO（/v2/*） ======================

@Serializable
internal data class DormErrorResponse(
    val error: String = "",
    val message: String = ""
)

@Serializable
internal data class DormSummaryDto(
    val dormId: String = "",
    val dormName: String = "",
    val ownerMemberId: String = "",
    val myRole: String = DormRules.ROLE_MEMBER,
    val maxMembers: Int = DormRules.DEFAULT_MAX_MEMBERS,
    val isLocked: Boolean = false,
    val membershipEpoch: Long = 0L,
    val memberCount: Int = 0,
    val activeAccountCount: Int = 0,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
internal data class DormSignStatsDto(
    val otherUserSign: Int = 0,
    val photoSign: Int = 0,
    val locationSign: Int = 0,
    val qrcodeSign: Int = 0,
    val clickSign: Int = 0,
    val gestureSign: Int = 0,
    val passwordSign: Int = 0,
    val updatedAtMs: Long = 0L
) {
    /** 6 种签到方式次数总和（含自己签到与帮他人代签，代签次数已包含在其中）。 */
    val totalSignCount: Int
        get() = photoSign + locationSign + qrcodeSign + clickSign + gestureSign + passwordSign
}

@Serializable
internal data class DormMemberDto(
    val memberId: String = "",
    val role: String = DormRules.ROLE_MEMBER,
    val displayName: String = "",
    val maskedPhone: String = "",
    val joinedAtMs: Long = 0L,
    val signStats: DormSignStatsDto? = null
)

@Serializable
internal data class DormAccountDto(
    val accountId: String = "",
    val dormId: String = "",
    val phoneHash: String = "",
    val ownerMemberId: String? = null,
    val sourceType: String = DormRules.SOURCE_SELF,
    val uploadedByMemberId: String = "",
    val displayName: String = "",
    val maskedPhone: String = "",
    val hasFacePhotos: Boolean = false,
    val ivB64: String = "",
    val ciphertextB64: String = "",
    val payloadVersion: Long = 0L,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
internal data class DormPendingJoinRequestDto(
    val requestId: String = "",
    val dormId: String = "",
    val applicantMemberId: String = "",
    val displayName: String = "",
    val maskedPhone: String = "",
    val phoneHash: String = "",
    val hasFacePhotos: Boolean = false,
    val expiresAtMs: Long = 0L,
    val createdAtMs: Long = 0L
)

@Serializable
internal data class DormPendingNominationDto(
    val accountId: String = "",
    val dormId: String = "",
    val uploadedByMemberId: String = "",
    val uploadedByName: String = "",
    val displayName: String = "",
    val maskedPhone: String = "",
    val hasFacePhotos: Boolean = false,
    val createdAtMs: Long = 0L
)

@Serializable
internal data class DormMyPendingRequestDto(
    val requestId: String = "",
    val dormId: String = "",
    val dormName: String = "",
    val status: String = DormRules.STATUS_PENDING,
    val expiresAtMs: Long = 0L,
    val createdAtMs: Long = 0L
)

@Serializable
internal data class DormActiveInviteDto(
    val inviteId: String = "",
    val requiresApproval: Boolean = false,
    val maxUses: Int = 0,
    val usedCount: Int = 0,
    val expiresAtMs: Long = 0L,
    val createdAtMs: Long = 0L
)

@Serializable
internal data class DormEventDto(
    val eventId: String = "",
    val eventType: String = "",
    val actorName: String = "",
    val summary: String = "",
    val createdAtMs: Long = 0L
)

@Serializable
internal data class DormRecentNoticeDto(
    val type: String = "",
    val dormName: String = "",
    val message: String = "",
    val createdAtMs: Long = 0L
)

@Serializable
internal data class DormMeStateResponse(
    val status: String = DormRules.STATUS_NONE,
    val serverTimeMs: Long = 0L,
    val dorm: DormSummaryDto? = null,
    val members: List<DormMemberDto> = emptyList(),
    val accounts: List<DormAccountDto> = emptyList(),
    val pendingJoinRequests: List<DormPendingJoinRequestDto> = emptyList(),
    val pendingNominations: List<DormPendingNominationDto> = emptyList(),
    val pendingRequest: DormMyPendingRequestDto? = null,
    val activeInvite: DormActiveInviteDto? = null,
    val events: List<DormEventDto> = emptyList(),
    val recentNotice: DormRecentNoticeDto? = null
)

@Serializable
internal data class CreateInviteResponse(
    val inviteCode: String = "",
    val invite: DormActiveInviteDto = DormActiveInviteDto(),
    val state: DormMeStateResponse = DormMeStateResponse()
)

@Serializable
internal data class DormInvitePreviewResponse(
    val dormId: String = "",
    val dormName: String = "",
    val ownerName: String = "",
    val memberCount: Int = 0,
    val activeAccountCount: Int = 0,
    val maxMembers: Int = DormRules.DEFAULT_MAX_MEMBERS,
    val isLocked: Boolean = false,
    val isFull: Boolean = false,
    val canClaimOnly: Boolean = false,
    val requiresApproval: Boolean = false,
    val expiresAtMs: Long = 0L,
    val remainingUses: Int = 0
)

@Serializable
internal data class PreImportAccountsResponse(
    val importedCount: Int = 0,
    val updatedCount: Int = 0,
    val skippedCount: Int = 0,
    val state: DormMeStateResponse = DormMeStateResponse()
)

@Serializable
internal data class NominationsSubmitResponse(
    val submittedCount: Int = 0,
    val skippedCount: Int = 0,
    val state: DormMeStateResponse = DormMeStateResponse()
)

internal sealed interface DormStateFetchResult {
    data class NotModified(
        val epoch: Long,
        val serverTimeMs: Long
    ) : DormStateFetchResult

    data class Full(
        val state: DormMeStateResponse
    ) : DormStateFetchResult
}

// ====================== SuperLink 生成与解析 ======================

/**
 * 寝室 SuperLink 统一生成与离线解析器：
 * - 支持静态域名格式：`https://<domain>/dorm/join?d=<dormId>&c=<inviteCode>#k=<roomKeyB64Url>`
 * - 支持兜底深链格式：`starsign://dorm-join?d=<dormId>&c=<inviteCode>#k=<roomKeyB64Url>`
 * - 支持从微信/QQ 混杂中文分享文案中自动抽取上述链接并严格校验参数与 32 字节密钥。
 */
internal object DormSuperLink {
    private const val FALLBACK_BASE_URL = "starsign://dorm-join"
    private val ID_REGEX = Regex("^[A-Za-z0-9_-]{12,64}$")
    // 仅匹配合法 ASCII URL 字符，避免吞掉紧贴链接后的中文文本或中文弯引号
    private val URL_EXTRACT_REGEX = Regex(
        """(?:https://|starsign://)[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', '!', '?', ')', ']', '}')

    data class ParsedDormInvite(
        val dormId: String,
        val inviteCode: String,
        val roomKeyB64Url: String
    )

    fun buildInviteUrl(
        dormId: String,
        inviteCode: String,
        roomKeyB64Url: String,
        superlinkBaseUrl: String = ""
    ): String {
        val cleanBase = normalizeSuperlinkBase(superlinkBaseUrl) ?: FALLBACK_BASE_URL
        val encodedDormId = URLEncoder.encode(dormId.trim(), "UTF-8")
        val encodedCode = URLEncoder.encode(inviteCode.trim(), "UTF-8")
        val encodedKey = URLEncoder.encode(roomKeyB64Url.trim(), "UTF-8")
        return "$cleanBase?d=$encodedDormId&c=$encodedCode#k=$encodedKey"
    }

    fun buildShareMessage(
        dormName: String,
        inviteUrl: String,
        requiresApproval: Boolean
    ): String {
        val modeNote = if (requiresApproval) "（需群主确认）" else "（点开直接入寝）"
        return buildString {
            append("邀请你加入 StarSign 寝室「${dormName.ifBlank { "我的寝室" }}」$modeNote\n")
            append("点击链接或在 StarSign 寝室页扫码/粘贴即可加入：\n")
            append(inviteUrl)
        }
    }

    fun parseInviteInput(rawInput: String): ParsedDormInvite? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val candidates = buildList {
            if (trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("starsign://", ignoreCase = true)
            ) {
                add(trimmed)
            }
            URL_EXTRACT_REGEX.findAll(trimmed).forEach { match ->
                add(match.value.trimEnd(*TRAILING_PUNCTUATION))
            }
        }.distinct()

        for (candidate in candidates) {
            parseSingleUrl(candidate)?.let { return it }
        }
        return null
    }

    fun isSupportedDeepLink(rawUrl: String?): Boolean =
        rawUrl != null && parseInviteInput(rawUrl) != null

    private fun parseSingleUrl(rawUrl: String): ParsedDormInvite? {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        when (scheme) {
            "starsign" -> {
                if (!"dorm-join".equals(uri.host, ignoreCase = true)) return null
            }

            "https" -> {
                if (uri.host.isNullOrBlank()) return null
            }

            else -> return null
        }

        val queryParams = parseQueryString(uri.rawQuery.orEmpty())
        val fragmentParams = parseQueryString(uri.rawFragment.orEmpty())
        val dormId = queryParams["d"].orEmpty().trim()
        val inviteCode = queryParams["c"].orEmpty().trim()
        val roomKey = fragmentParams["k"].orEmpty().trim()

        if (!ID_REGEX.matches(dormId) || !ID_REGEX.matches(inviteCode)) return null
        val decodedKey = runCatching { DormCrypto.decodeRoomKey(roomKey) }.getOrNull() ?: return null
        val canonicalKey = DormCrypto.encodeRoomKey(decodedKey)
        return ParsedDormInvite(
            dormId = dormId,
            inviteCode = inviteCode,
            roomKeyB64Url = canonicalKey
        )
    }

    private fun parseQueryString(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        raw.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx <= 0) return@forEach
            val key = decodeUrlPart(pair.substring(0, idx))
            val value = decodeUrlPart(pair.substring(idx + 1))
            if (key.isNotEmpty() && key !in result) {
                result[key] = value
            }
        }
        return result
    }

    private fun decodeUrlPart(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    private fun normalizeSuperlinkBase(raw: String): String? {
        val cleaned = raw.trim().trimEnd('/')
        if (cleaned.isEmpty()) return null
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return null
        if (!"https".equals(uri.scheme, ignoreCase = true) || uri.host.isNullOrBlank()) return null
        return cleaned
    }
}

// ====================== 业务规则与常量 ======================

internal object DormRules {
    const val STATUS_NONE = "NONE"
    const val STATUS_PENDING = "PENDING"
    const val STATUS_ACTIVE = "ACTIVE"

    const val ROLE_OWNER = "OWNER"
    const val ROLE_MEMBER = "MEMBER"

    const val SOURCE_SELF = "SELF"
    const val SOURCE_PREIMPORTED = "PREIMPORTED"
    const val SOURCE_NOMINATED = "NOMINATED"

    const val DECISION_APPROVE = "APPROVE"
    const val DECISION_REJECT = "REJECT"

    const val MIN_MAX_MEMBERS = 2
    const val MAX_MAX_MEMBERS = 12
    const val DEFAULT_MAX_MEMBERS = 6

    const val MIN_INVITE_TTL_MINUTES = 5
    const val MAX_INVITE_TTL_MINUTES = 7 * 24 * 60
    const val DEFAULT_INVITE_TTL_MINUTES = 60

    const val ERROR_AUTH_FAILED = "AUTH_FAILED"
    const val ERROR_UPGRADE_REQUIRED = "UPGRADE_REQUIRED"

    fun formatRemainingTime(expiresAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val remainingSec = max(0L, (expiresAtMs - nowMs) / 1000L)
        if (remainingSec == 0L) return "已过期"
        val days = remainingSec / 86400L
        val hours = (remainingSec % 86400L) / 3600L
        val minutes = (remainingSec % 3600L) / 60L
        val seconds = remainingSec % 60L
        return when {
            days > 0 -> "${days}天${hours}小时"
            hours > 0 -> "${hours}小时${minutes}分"
            minutes > 0 -> "${minutes}分${seconds}秒"
            else -> "${seconds}秒"
        }
    }
}
