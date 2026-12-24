package io.starsign.app.logging

import java.net.URI

/**
 * 诊断日志脱敏与设备标识退化工具（纯逻辑，便于单元测试）：
 * - 姓名中间字脱敏（3字及以上：王*明 / 欧**明；2字：陈*）
 * - 手机号脱敏（****1234）
 * - 自动擦除密码、登录 Cookie、鉴权头等高敏凭据
 */
object DiagnosticLogSanitizer {
    const val DEFAULT_MAX_ALIAS_PROMPT_COUNT = 3
    private const val DEFAULT_MAX_TEXT_LENGTH = 2048

    private val sensitiveQueryKeys = setOf(
        "password",
        "pwd",
        "passwd",
        "pass",
        "cookie",
        "cookies",
        "token",
        "vc3",
        "uf",
        "_d",
        "authorization",
        "fidenc",
        "session"
    )

    private val phoneQueryKeys = setOf("uname", "phone", "phonenumber", "mobile")

    private val sensitiveInlinePatterns = listOf(
        Regex("""(?i)(cookie|set-cookie|authorization)\s*[:=]\s*[^\r\n;]+""") to "$1=<redacted>",
        Regex("""(?i)\b(password|pwd|passwd|vc3|_d|uf)\s*=\s*[^&\s,"'\}]+""") to "$1=<redacted>",
        Regex("""(?i)"(password|pwd|passwd|cookie|cookies|vc3|_d|uf|token)"\s*:\s*"[^"]*"""") to "\"$1\":\"<redacted>\"",
        Regex("""(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)""") to "$1****$2"
    )

    /**
     * 姓名中间字脱敏：
     * - 空串 -> ""
     * - 1 字（如“王”）-> "王"
     * - 2 字（如“陈明”）-> "陈*"
     * - 3 字及以上（如“王小明”、“欧阳小明”）-> 保留首尾，中间全部替换为 '*'（“王*明”、“欧**明”）
     */
    fun maskDisplayName(rawName: String?): String {
        val trimmed = rawName?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val codePoints = trimmed.codePoints().toArray()
        return when (codePoints.size) {
            1 -> String(codePoints, 0, 1)
            2 -> String(codePoints, 0, 1) + "*"
            else -> buildString(codePoints.size) {
                appendCodePoint(codePoints.first())
                repeat(codePoints.size - 2) { append('*') }
                appendCodePoint(codePoints.last())
            }
        }
    }

    fun maskPhoneNumber(phoneNumber: String?): String {
        val trimmed = phoneNumber?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (trimmed.length <= 4) return "****"
        return "****${trimmed.takeLast(4)}"
    }

    /**
     * 统一构造脱敏账号摘要，如 `self:王*明(****1234,puid=10086)`。
     */
    fun formatAccountSummary(
        role: String = "self",
        rawName: String? = null,
        phoneNumber: String? = null,
        puid: Int? = null
    ): String {
        val maskedName = maskDisplayName(rawName)
        val maskedPhone = maskPhoneNumber(phoneNumber)
        val details = buildList {
            if (maskedPhone.isNotEmpty()) add(maskedPhone)
            if (puid != null && puid > 0) add("puid=$puid")
        }.joinToString(",")
        return when {
            maskedName.isNotEmpty() && details.isNotEmpty() -> "$role:$maskedName($details)"
            maskedName.isNotEmpty() -> "$role:$maskedName"
            details.isNotEmpty() -> "$role:$details"
            else -> role
        }
    }

    /**
     * 设备显示名称退化链路：用户手动备注名 > 脱敏超星账号姓名 > 机型_API版本。
     */
    fun resolveDeviceDisplayLabel(
        deviceAlias: String?,
        rawAccountName: String?,
        model: String,
        sdkInt: Int
    ): String {
        val trimmedAlias = deviceAlias?.trim().orEmpty()
        if (trimmedAlias.isNotEmpty()) return trimmedAlias
        val maskedAccountName = maskDisplayName(rawAccountName)
        if (maskedAccountName.isNotEmpty()) return maskedAccountName
        val safeModel = model.trim().ifEmpty { "Android" }.replace(Regex("\\s+"), "_")
        return "${safeModel}_API$sdkInt"
    }

    /**
     * 未设置设备备注名且尚未提示满 3 次时才触发引导弹窗。
     */
    fun shouldPromptDeviceAlias(
        deviceAlias: String?,
        promptCount: Int,
        maxPromptCount: Int = DEFAULT_MAX_ALIAS_PROMPT_COUNT
    ): Boolean = deviceAlias.isNullOrBlank() && promptCount < maxPromptCount

    /**
     * 对 URL 路径和 Query 参数进行脱敏，保留诊断所需参数名与非敏感值。
     */
    fun sanitizeUrl(rawUrl: String): String {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return sanitizeText(rawUrl, 512)
        val host = uri.host.orEmpty()
        val path = uri.rawPath.orEmpty()
        val rawQuery = uri.rawQuery
        if (rawQuery.isNullOrBlank()) {
            return "$host$path"
        }
        val sanitizedParams = rawQuery.split("&").joinToString("&") { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) {
                pair
            } else {
                val key = pair.substring(0, idx)
                val value = pair.substring(idx + 1)
                val lower = key.lowercase()
                when {
                    lower in sensitiveQueryKeys -> "$key=<redacted>"
                    lower in phoneQueryKeys -> "$key=${maskPhoneNumber(value)}"
                    lower == "enc" && value.length > 8 -> "$key=${value.take(6)}...(${value.length})"
                    value.length > 80 -> "$key=${value.take(64)}...(${value.length})"
                    else -> "$key=$value"
                }
            }
        }
        return "$host$path?$sanitizedParams"
    }

    /**
     * 对响应片段、错误信息等自由文本执行凭据擦除和长度截断。
     */
    fun sanitizeText(raw: String?, maxChars: Int = DEFAULT_MAX_TEXT_LENGTH): String {
        if (raw.isNullOrEmpty()) return ""
        var text = raw.replace("\r", "")
        for ((pattern, replacement) in sensitiveInlinePatterns) {
            text = pattern.replace(text, replacement)
        }
        if (text.length <= maxChars) return text
        return "${text.take(maxChars)}...<truncated:${text.length}>"
    }
}
