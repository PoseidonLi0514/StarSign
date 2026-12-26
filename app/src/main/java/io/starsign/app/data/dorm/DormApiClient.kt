package io.starsign.app.data.dorm

import io.starsign.app.BuildConfig
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.requirePredictable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.net.Proxy
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** 寝室服务端业务异常，保留错误码以区分并发冲突（如名单变更 / 密钥版本过期）与常规提示。 */
internal class DormApiException(
    val httpCode: Int,
    val errorCode: String,
    message: String
) : ChaoxingPredictableException(message)

internal data class DormAuthCredentials(
    val memberId: String,
    val authSecret: String
)

internal enum class DormServerConfigStatus {
    UNCONFIGURED,
    MISCONFIGURED,
    READY
}

/**
 * 独立于超星业务链路的寝室同步 HTTP 客户端：
 * - 从 BuildConfig Base64 解码端点、应用 Token 与可选自签 IP 证书（源码零明文）
 * - 显式禁用 3xx 重定向（防 X-App-Token / X-Member-Secret 经重定向泄露），强制 HTTPS（单测可显式放行本地环回 HTTP）
 * - 使用 HttpUrl.Builder().addPathSegment 拼接路径，杜绝路径注入
 * - OkHttpClient 与 X.509 证书在 IO 线程惰性初始化，避免阻塞主线程组合阶段
 */
internal class DormApiClient internal constructor(
    rawEndpoint: String,
    appToken: String,
    certPem: String,
    private val isAllowCleartextLoopbackForTests: Boolean = false,
    private val isConfigBase64Malformed: Boolean = false
) {
    constructor() : this(
        rawEndpoint = decodeBase64Utf8OrNull(BuildConfig.DORM_ENDPOINT_B64).orEmpty(),
        appToken = decodeBase64Utf8OrNull(BuildConfig.DORM_APP_TOKEN_B64).orEmpty(),
        certPem = decodeBase64Utf8OrNull(BuildConfig.DORM_CERT_PEM_B64).orEmpty(),
        isAllowCleartextLoopbackForTests = false,
        isConfigBase64Malformed =
            decodeBase64Utf8OrNull(BuildConfig.DORM_ENDPOINT_B64) == null ||
                decodeBase64Utf8OrNull(BuildConfig.DORM_APP_TOKEN_B64) == null ||
                decodeBase64Utf8OrNull(BuildConfig.DORM_CERT_PEM_B64) == null
    )

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val rawEndpointTrimmed: String = rawEndpoint.trim()
    private val endpoint: String = rawEndpointTrimmed.trimEnd('/')
    private val appToken: String = appToken.trim()
    private val certPem: String = certPem.trim()

    private val validatedBaseUrl: HttpUrl? =
        if (isConfigBase64Malformed) null else parseAndValidateBaseUrl(this.endpoint, isAllowCleartextLoopbackForTests)

    @Volatile
    private var cachedClient: OkHttpClient? = null

    @Volatile
    private var clientInitError: String? = null

    private val clientInitLock = Any()

    val configStatus: DormServerConfigStatus
        get() = when {
            isConfigBase64Malformed -> DormServerConfigStatus.MISCONFIGURED
            rawEndpointTrimmed.isEmpty() -> DormServerConfigStatus.UNCONFIGURED
            validatedBaseUrl == null || clientInitError != null -> DormServerConfigStatus.MISCONFIGURED
            else -> DormServerConfigStatus.READY
        }

    val isConfigured: Boolean
        get() = configStatus == DormServerConfigStatus.READY

    suspend fun getMyState(auth: DormAuthCredentials): DormMeStateResponse =
        requestJson("GET", listOf("v1", "me", "state"), auth, null)

    suspend fun registerIdentity(
        auth: DormAuthCredentials,
        profile: DormIdentityProfileRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "me", "register"), auth, json.encodeToString(profile))

    suspend fun createLobby(
        auth: DormAuthCredentials,
        body: CreateLobbyRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", "lobbies"), auth, json.encodeToString(body))

    suspend fun joinLobby(
        auth: DormAuthCredentials,
        body: JoinLobbyRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", "lobbies", "join"), auth, json.encodeToString(body))

    suspend fun lobbyKick(
        auth: DormAuthCredentials,
        dormId: String,
        targetMemberId: String
    ): DormMeStateResponse =
        requestJson(
            "POST",
            listOf("v1", "dorms", dormId, "lobby", "kick"),
            auth,
            json.encodeToString(TargetMemberRequest(targetMemberId = targetMemberId))
        )

    suspend fun leaveOrCancelLobby(
        auth: DormAuthCredentials,
        dormId: String
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", dormId, "lobby", "leave"), auth, "{}")

    suspend fun sealLobby(
        auth: DormAuthCredentials,
        dormId: String,
        body: SealLobbyRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", dormId, "lobby", "seal"), auth, json.encodeToString(body))

    suspend fun createInvite(
        auth: DormAuthCredentials,
        dormId: String,
        ttlMinutes: Int
    ): DormInviteDto =
        requestJson(
            "POST",
            listOf("v1", "dorms", dormId, "invite"),
            auth,
            json.encodeToString(CreateInviteRequest(ttlMinutes = ttlMinutes))
        )

    suspend fun revokeInvites(
        auth: DormAuthCredentials,
        dormId: String
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", dormId, "invite", "revoke"), auth, "{}")

    suspend fun previewInvite(
        dormId: String,
        inviteToken: String
    ): DormInvitePreviewResponse =
        requestJson(
            "POST",
            listOf("v1", "dorms", "invites", "preview"),
            null,
            json.encodeToString(InviteTokenRequest(dormId = dormId, inviteToken = inviteToken))
        )

    suspend fun applyInvite(
        auth: DormAuthCredentials,
        body: InviteTokenRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", "invites", "apply"), auth, json.encodeToString(body))

    suspend fun cancelJoinRequest(
        auth: DormAuthCredentials,
        requestId: String
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "requests", requestId, "cancel"), auth, "{}")

    suspend fun voteJoinRequest(
        auth: DormAuthCredentials,
        dormId: String,
        requestId: String,
        body: VoteJoinRequestBody
    ): DormMeStateResponse =
        requestJson(
            "POST",
            listOf("v1", "dorms", dormId, "requests", requestId, "vote"),
            auth,
            json.encodeToString(body)
        )

    suspend fun upsertPayload(
        auth: DormAuthCredentials,
        dormId: String,
        body: UpsertPayloadRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", dormId, "payload"), auth, json.encodeToString(body))

    suspend fun updateSettings(
        auth: DormAuthCredentials,
        dormId: String,
        body: UpdateDormSettingsRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", dormId, "settings"), auth, json.encodeToString(body))

    suspend fun leaveDorm(
        auth: DormAuthCredentials,
        dormId: String
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", dormId, "leave"), auth, "{}")

    suspend fun createKickProposal(
        auth: DormAuthCredentials,
        dormId: String,
        targetMemberId: String,
        reason: String
    ): DormMeStateResponse =
        requestJson(
            "POST",
            listOf("v1", "dorms", dormId, "kicks"),
            auth,
            json.encodeToString(TargetMemberRequest(targetMemberId = targetMemberId, reason = reason))
        )

    suspend fun voteKickProposal(
        auth: DormAuthCredentials,
        dormId: String,
        proposalId: String,
        decision: String
    ): DormMeStateResponse =
        requestJson(
            "POST",
            listOf("v1", "dorms", dormId, "kicks", proposalId, "vote"),
            auth,
            json.encodeToString(VoteKickRequestBody(decision = decision))
        )

    suspend fun rotateRoomKey(
        auth: DormAuthCredentials,
        dormId: String,
        body: RotateKeyRequestBody
    ): DormMeStateResponse =
        requestJson("POST", listOf("v1", "dorms", dormId, "keys", "rotate"), auth, json.encodeToString(body))

    private suspend inline fun <reified T> requestJson(
        method: String,
        pathSegments: List<String>,
        auth: DormAuthCredentials?,
        jsonBody: String?
    ): T = withContext(Dispatchers.IO) {
        val (baseUrl, client) = getOrCreateClient()
        val requestUrl = buildRequestUrl(baseUrl, pathSegments)
        val startedNs = System.nanoTime()
        runCatching {
            val builder = Request.Builder()
                .url(requestUrl)
                .header("Accept", "application/json")
            if (appToken.isNotEmpty()) {
                builder.header("X-App-Token", appToken)
            }
            if (auth != null) {
                builder.header("X-Member-Id", auth.memberId)
                builder.header("X-Member-Secret", auth.authSecret)
            }
            when (method) {
                "GET" -> builder.get()
                else -> {
                    val bodyText = jsonBody ?: "{}"
                    builder.method(method, bodyText.toRequestBody(MEDIA_TYPE_JSON))
                }
            }
            val call = client.newCall(builder.build())
            // 绑定协程取消句柄，取消请求时立即中断阻塞中的 OkHttp Call，避免滞留锁或连接
            val cancelHandle = coroutineContext.job.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    call.cancel()
                }
            }
            try {
                call.execute().use { response ->
                    val rawBody = response.body.string()
                    if (!response.isSuccessful) {
                        val parsedErr = runCatching {
                            json.decodeFromString<DormErrorResponse>(rawBody)
                        }.getOrNull()
                        val code = parsedErr?.error?.ifBlank { "HTTP_${response.code}" } ?: "HTTP_${response.code}"
                        val message = parsedErr?.message?.ifBlank { "请求失败（HTTP ${response.code}）" }
                            ?: "请求失败（HTTP ${response.code}）"
                        throw DormApiException(response.code, code, message)
                    }
                    val decoded = json.decodeFromString<T>(rawBody)
                    val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                    DormDiagnosticLog.logApiSuccess(method, pathSegments, response.code, elapsedMs)
                    decoded
                }
            } finally {
                cancelHandle.dispose()
            }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
            DormDiagnosticLog.logApiError(method, pathSegments, elapsedMs, throwable)
        }.getOrThrow()
    }

    private fun getOrCreateClient(): Pair<HttpUrl, OkHttpClient> {
        if (isConfigBase64Malformed) {
            DormDiagnosticLog.logConfigIssue(DormServerConfigStatus.MISCONFIGURED, "构建配置 Base64 编码无效")
            throw ChaoxingPredictableException("寝室同步服务端配置编码无效，请检查构建配置与证书内容")
        }
        if (rawEndpointTrimmed.isEmpty()) {
            throw ChaoxingPredictableException("寝室同步服务未配置，请联系管理员配置服务端地址")
        }
        val baseUrl = validatedBaseUrl ?: run {
            DormDiagnosticLog.logConfigIssue(DormServerConfigStatus.MISCONFIGURED, "服务端端点地址不符合 HTTPS 校验规则")
            throw ChaoxingPredictableException("寝室同步服务端地址配置无效（仅支持 HTTPS）")
        }

        cachedClient?.let { return baseUrl to it }
        clientInitError?.let { throw ChaoxingPredictableException(it) }

        return synchronized(clientInitLock) {
            cachedClient?.let { return@synchronized baseUrl to it }
            clientInitError?.let { throw ChaoxingPredictableException(it) }

            val built = runCatching { buildOkHttpClient(baseUrl) }
                .onFailure { initErr ->
                    clientInitError = "寝室同步服务端证书或网络配置无效，请检查证书配置"
                    DormDiagnosticLog.logConfigIssue(
                        DormServerConfigStatus.MISCONFIGURED,
                        "OkHttpClient 或自签证书初始化失败",
                        initErr
                    )
                }
                .getOrElse {
                    throw ChaoxingPredictableException("寝室同步服务端证书或网络配置无效，请检查证书配置")
                }
            cachedClient = built
            baseUrl to built
        }
    }

    private fun buildOkHttpClient(targetUrl: HttpUrl): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            // 严禁跟随 3xx 重定向，避免 X-App-Token / X-Member-Secret 泄露到第三方主机
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(ConnectionPool(4, 2, TimeUnit.MINUTES))

        if (certPem.isNotEmpty()) {
            val targetHost = targetUrl.host
            val certFactory = CertificateFactory.getInstance("X.509")
            val pinnedCert = ByteArrayInputStream(certPem.toByteArray(Charsets.UTF_8)).use { input ->
                certFactory.generateCertificate(input) as X509Certificate
            }
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("starsign_dorm_sync", pinnedCert)
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore)
            }
            val trustManager = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(trustManager), SecureRandom())
            }
            val pinnedEncoded = pinnedCert.encoded
            val hostnameVerifier = HostnameVerifier { hostname, session ->
                if (!hostname.equals(targetHost, ignoreCase = true)) return@HostnameVerifier false
                val peerCert = runCatching {
                    session.peerCertificates.firstOrNull() as? X509Certificate
                }.getOrNull() ?: return@HostnameVerifier false
                peerCert.encoded.contentEquals(pinnedEncoded)
            }
            // 与日志上传一致：使用自签 IP 证书时强制直连，防止系统代理拦截导致证书固定失败
            builder
                .proxy(Proxy.NO_PROXY)
                .sslSocketFactory(sslContext.socketFactory, trustManager)
                .hostnameVerifier(hostnameVerifier)
        }

        return builder.build()
    }

    companion object {
        private val MEDIA_TYPE_JSON = "application/json; charset=utf-8".toMediaType()
        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")
        private val FORBIDDEN_DOT_SEGMENTS = setOf(".", "..", "%2e", "%2e%2e")

        internal fun fromBase64Config(
            endpointB64: String,
            appTokenB64: String = "",
            certPemB64: String = "",
            isAllowCleartextLoopbackForTests: Boolean = false
        ): DormApiClient {
            val decodedEndpoint = decodeBase64Utf8OrNull(endpointB64)
            val decodedToken = decodeBase64Utf8OrNull(appTokenB64)
            val decodedCert = decodeBase64Utf8OrNull(certPemB64)
            val isMalformed = decodedEndpoint == null || decodedToken == null || decodedCert == null
            return DormApiClient(
                rawEndpoint = decodedEndpoint.orEmpty(),
                appToken = decodedToken.orEmpty(),
                certPem = decodedCert.orEmpty(),
                isAllowCleartextLoopbackForTests = isAllowCleartextLoopbackForTests,
                isConfigBase64Malformed = isMalformed
            )
        }

        internal fun parseAndValidateBaseUrl(
            endpoint: String,
            isAllowCleartextLoopbackForTests: Boolean = false
        ): HttpUrl? {
            val clean = endpoint.trim().trimEnd('/')
            if (clean.isEmpty()) return null
            val parsed = clean.toHttpUrlOrNull() ?: return null
            if (parsed.query != null || parsed.fragment != null || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
                return null
            }
            val isAllowedScheme = when (parsed.scheme) {
                "https" -> true
                "http" -> isAllowCleartextLoopbackForTests && parsed.host.lowercase() in LOOPBACK_HOSTS
                else -> false
            }
            return if (isAllowedScheme) parsed else null
        }

        internal fun buildRequestUrl(baseUrl: HttpUrl, pathSegments: List<String>): HttpUrl {
            val builder = baseUrl.newBuilder()
            pathSegments.forEach { segment ->
                requirePredictable(
                    segment.isNotBlank() && segment.lowercase() !in FORBIDDEN_DOT_SEGMENTS
                ) { "寝室同步接口路径参数无效" }
                builder.addPathSegment(segment)
            }
            return builder.build()
        }

        /** 空字符串返回 ""；非空但 Base64 非法时返回 null 以触发 Fail-Closed 拒绝降级。 */
        internal fun decodeBase64Utf8OrNull(encoded: String): String? =
            if (encoded.isBlank()) {
                ""
            } else {
                runCatching {
                    String(Base64.getDecoder().decode(encoded.trim()), Charsets.UTF_8)
                }.getOrNull()
            }
    }
}
