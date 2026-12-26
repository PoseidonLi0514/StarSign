package io.starsign.app.data.dorm

import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.logging.DiagnosticLogSanitizer
import io.starsign.app.logging.DiagnosticLogger

/**
 * 寝室端到端同步诊断日志辅助工具：
 * - 复用现有 DiagnosticLogger 一级分类（http / fetch / error），以 `dorm.*` 子分类上报；
 * - 严格脱敏：绝不记录服务端 IP/域名/端口、App Token、设备私钥、寝室密钥、邀请码/建寝码、明文手机号与密码。
 */
internal object DormDiagnosticLog {
    private val URL_PATTERN = Regex("""https?://[^\s,)"']+""", RegexOption.IGNORE_CASE)
    private val IPV4_WITH_PORT_PATTERN = Regex("""(?<!\d)(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?(?!\d)""")
    private val BRACKETED_IPV6_PATTERN = Regex("""\[[0-9a-fA-F:]+](?::\d{1,5})?""")

    /** 将动态 ID 路径段归一化为路由模板，便于日志聚合且不泄露路径参数细节。 */
    fun normalizeApiPath(pathSegments: List<String>): String {
        if (pathSegments.isEmpty()) return "/"
        val normalized = pathSegments.toMutableList()
        // /v1/dorms/{dormId}/...（排除 lobbies 与 invites 静态段）
        if (normalized.size >= 3 &&
            normalized[0] == "v1" &&
            normalized[1] == "dorms" &&
            normalized[2] != "lobbies" &&
            normalized[2] != "invites"
        ) {
            normalized[2] = "{dormId}"
            if (normalized.size >= 5 && (normalized[3] == "requests" || normalized[3] == "kicks")) {
                normalized[4] = "{id}"
            }
        } else if (normalized.size >= 3 && normalized[0] == "v1" && normalized[1] == "requests") {
            normalized[2] = "{requestId}"
        }
        return "/" + normalized.joinToString("/")
    }

    /** 擦除异常消息中的服务端 URL、IP/端口、手机号与凭据片段，保留故障诊断所需语义。 */
    fun sanitizeDormErrorReason(rawMessage: String?): String {
        if (rawMessage.isNullOrBlank()) return ""
        var cleaned = URL_PATTERN.replace(rawMessage, "<redacted-endpoint>")
        cleaned = IPV4_WITH_PORT_PATTERN.replace(cleaned, "<redacted-endpoint>")
        cleaned = BRACKETED_IPV6_PATTERN.replace(cleaned, "<redacted-endpoint>")
        return DiagnosticLogSanitizer.sanitizeText(cleaned, 300)
    }

    fun sanitizeDormErrorReason(throwable: Throwable): String {
        val root = rootCauseOf(throwable)
        val raw = throwable.message?.takeIf { it.isNotBlank() } ?: root.message
        val cleaned = sanitizeDormErrorReason(raw)
        return cleaned.ifBlank { root.javaClass.simpleName }
    }

    fun rootCauseOf(throwable: Throwable): Throwable {
        var current: Throwable = throwable
        var depth = 0
        while (current.cause != null && current.cause !== current && depth < 12) {
            current = current.cause!!
            depth++
        }
        return current
    }

    fun logConfigIssue(status: DormServerConfigStatus, reason: String, throwable: Throwable? = null) {
        val fields = LinkedHashMap<String, Any?>()
        fields["configStatus"] = status.name
        if (throwable != null) {
            val root = rootCauseOf(throwable)
            fields["exceptionType"] = throwable.javaClass.simpleName
            fields["rootCauseType"] = root.javaClass.simpleName
            fields["reason"] = sanitizeDormErrorReason(throwable)
        }
        DiagnosticLogger.logFetch(
            subCategory = "dorm.config",
            message = "寝室同步服务端配置异常: $reason",
            level = if (status == DormServerConfigStatus.MISCONFIGURED) DiagnosticLevel.ERROR else DiagnosticLevel.WARN,
            fields = fields
        )
    }

    fun logApiSuccess(method: String, pathSegments: List<String>, httpCode: Int, elapsedMs: Long) {
        val route = normalizeApiPath(pathSegments)
        val level = if (method == "GET") DiagnosticLevel.DEBUG else DiagnosticLevel.INFO
        DiagnosticLogger.logHttp(
            subCategory = "dorm.api",
            message = "寝室接口请求成功: $method $route ($httpCode, ${elapsedMs}ms)",
            level = level,
            fields = mapOf(
                "method" to method,
                "route" to route,
                "httpCode" to httpCode,
                "elapsedMs" to elapsedMs
            )
        )
    }

    fun logApiError(method: String, pathSegments: List<String>, elapsedMs: Long, throwable: Throwable) {
        val route = normalizeApiPath(pathSegments)
        if (throwable is DormApiException) {
            val isFirstTimeAuth = throwable.httpCode == 401 &&
                throwable.errorCode == DormRules.ERROR_UNAUTHORIZED &&
                route == "/v1/me/state"
            val level = when {
                isFirstTimeAuth -> DiagnosticLevel.INFO
                throwable.httpCode >= 500 -> DiagnosticLevel.ERROR
                else -> DiagnosticLevel.WARN
            }
            DiagnosticLogger.logHttp(
                subCategory = "dorm.api",
                message = "寝室接口返回异常: $method $route -> HTTP ${throwable.httpCode} [${throwable.errorCode}]",
                level = level,
                fields = mapOf(
                    "method" to method,
                    "route" to route,
                    "httpCode" to throwable.httpCode,
                    "errorCode" to throwable.errorCode,
                    "elapsedMs" to elapsedMs,
                    "reason" to sanitizeDormErrorReason(throwable.message)
                )
            )
            return
        }
        val root = rootCauseOf(throwable)
        DiagnosticLogger.logHttp(
            subCategory = "dorm.api",
            message = "寝室接口网络/解析失败: $method $route (${root.javaClass.simpleName}, ${elapsedMs}ms)",
            level = DiagnosticLevel.ERROR,
            fields = mapOf(
                "method" to method,
                "route" to route,
                "elapsedMs" to elapsedMs,
                "exceptionType" to throwable.javaClass.simpleName,
                "rootCauseType" to root.javaClass.simpleName,
                "reason" to sanitizeDormErrorReason(throwable)
            )
        )
    }

    fun logCrypto(
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        dormId: String = "",
        keyVersion: Int? = null,
        fields: Map<String, Any?> = emptyMap(),
        throwable: Throwable? = null
    ) {
        val merged = LinkedHashMap<String, Any?>(fields.size + 5)
        if (dormId.isNotBlank()) merged["dormId"] = dormId
        if (keyVersion != null) merged["keyVersion"] = keyVersion
        merged.putAll(fields)
        if (throwable != null) {
            val root = rootCauseOf(throwable)
            merged["exceptionType"] = throwable.javaClass.simpleName
            merged["rootCauseType"] = root.javaClass.simpleName
            merged["reason"] = sanitizeDormErrorReason(throwable)
        }
        DiagnosticLogger.logFetch(
            subCategory = "dorm.crypto",
            message = message,
            level = level,
            fields = merged
        )
    }

    fun logSync(
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        dormId: String = "",
        keyVersion: Int? = null,
        fields: Map<String, Any?> = emptyMap()
    ) {
        val merged = LinkedHashMap<String, Any?>(fields.size + 2)
        if (dormId.isNotBlank()) merged["dormId"] = dormId
        if (keyVersion != null) merged["keyVersion"] = keyVersion
        merged.putAll(fields)
        DiagnosticLogger.logFetch(
            subCategory = "dorm.sync",
            message = message,
            level = level,
            fields = merged
        )
    }

    fun logAction(
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        dormId: String = "",
        fields: Map<String, Any?> = emptyMap()
    ) {
        val merged = LinkedHashMap<String, Any?>(fields.size + 1)
        if (dormId.isNotBlank()) merged["dormId"] = dormId
        merged.putAll(fields)
        DiagnosticLogger.logFetch(
            subCategory = "dorm.action",
            message = message,
            level = level,
            fields = merged
        )
    }

    fun logActionFailure(actionTitle: String, throwable: Throwable) {
        val root = rootCauseOf(throwable)
        val fields = LinkedHashMap<String, Any?>()
        fields["action"] = actionTitle
        fields["exceptionType"] = throwable.javaClass.simpleName
        fields["rootCauseType"] = root.javaClass.simpleName
        if (throwable is DormApiException) {
            fields["httpCode"] = throwable.httpCode
            fields["errorCode"] = throwable.errorCode
        }
        fields["reason"] = sanitizeDormErrorReason(throwable)
        DiagnosticLogger.logError(
            subCategory = "dorm.error",
            message = "$actionTitle: ${sanitizeDormErrorReason(throwable)}",
            throwable = null,
            fields = fields
        )
    }

    fun maskName(rawName: String?): String = DiagnosticLogSanitizer.maskDisplayName(rawName)
}
