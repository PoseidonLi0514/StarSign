package io.starsign.app.data.dorm

import io.starsign.app.BuildConfig
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.requirePredictable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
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
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.SocketException
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** 寝室服务端业务异常，保留 HTTP 状态码与服务端 errorCode 供上层精准分支处理。 */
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
 * 寝室同步 v2 独立 HTTP 客户端：
 * - 从 BuildConfig Base64 解码服务端地址、App Token、可选自签证书与可选 SuperLink 静态域名；
 * - 强制 HTTPS（单测可放行回环 HTTP）、禁止 3xx 重定向防凭据外泄、自签证书模式直连绕开系统代理；
 * - 支持 `GET /v2/me/state?ifEpoch=<n>` 304 零正文短路与旧版 v1 协议 `410 UPGRADE_REQUIRED` 友好提示。
 */
internal class DormApiClient internal constructor(
    rawEndpoint: String,
    appToken: String,
    certPem: String,
    rawSuperlinkBaseUrl: String = "",
    private val isAllowCleartextLoopbackForTests: Boolean = false,
    private val isConfigBase64Malformed: Boolean = false,
    private val idlePoolEvictThresholdMs: Long = DEFAULT_IDLE_POOL_EVICT_THRESHOLD_MS
) {
    constructor() : this(
        rawEndpoint = decodeBase64Utf8OrNull(BuildConfig.DORM_ENDPOINT_B64).orEmpty(),
        appToken = decodeBase64Utf8OrNull(BuildConfig.DORM_APP_TOKEN_B64).orEmpty(),
        certPem = decodeBase64Utf8OrNull(BuildConfig.DORM_CERT_PEM_B64).orEmpty(),
        rawSuperlinkBaseUrl = decodeBase64Utf8OrNull(BuildConfig.DORM_SUPERLINK_BASE_URL_B64).orEmpty(),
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
        coerceInputValues = true
    }

    private val rawEndpointTrimmed: String = rawEndpoint.trim()
    private val endpoint: String = rawEndpointTrimmed.trimEnd('/')
    private val appToken: String = appToken.trim()
    private val certPem: String = certPem.trim()
    val superlinkBaseUrl: String = rawSuperlinkBaseUrl.trim().trimEnd('/')

    private val validatedBaseUrl: HttpUrl? =
        if (isConfigBase64Malformed) null else parseAndValidateBaseUrl(this.endpoint, isAllowCleartextLoopbackForTests)

    @Volatile
    private var cachedClient: OkHttpClient? = null

    @Volatile
    private var clientInitError: String? = null

    private val clientInitLock = Any()

    // 记录最近一次正常完成请求的墙钟时间戳，用于后台休眠或空闲超窗后主动清理僵尸 Keep-Alive 连接
    private val lastRequestCompletedMs = AtomicLong(0L)

    val configStatus: DormServerConfigStatus
        get() = when {
            isConfigBase64Malformed -> DormServerConfigStatus.MISCONFIGURED
            rawEndpointTrimmed.isEmpty() -> DormServerConfigStatus.UNCONFIGURED
            validatedBaseUrl == null || clientInitError != null -> DormServerConfigStatus.MISCONFIGURED
            else -> DormServerConfigStatus.READY
        }

    val isConfigured: Boolean
        get() = configStatus == DormServerConfigStatus.READY

    // ====================== /v2/* 路由接口 ======================

    suspend fun registerIdentity(
        auth: DormAuthCredentials,
        profile: DormIdentityProfileRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v2", "identities", "register"), auth, json.encodeToString(profile))

    suspend fun getMyState(
        auth: DormAuthCredentials,
        ifEpoch: Long? = null,
        ifDormId: String? = null
    ): DormStateFetchResult = withContext(Dispatchers.IO) {
        val startedNs = System.nanoTime()
        val pathSegments = listOf("v2", "me", "state")
        runCatching {
            val (baseUrl, client) = getOrCreateClient()
            val urlBuilder = buildRequestUrl(baseUrl, pathSegments).newBuilder()
            if (ifEpoch != null && ifEpoch > 0L) {
                urlBuilder.addQueryParameter("ifEpoch", ifEpoch.toString())
            }
            if (!ifDormId.isNullOrBlank()) {
                urlBuilder.addQueryParameter("ifDormId", ifDormId.trim())
            }
            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("Accept", "application/json")
                .apply {
                    if (appToken.isNotEmpty()) header("X-App-Token", appToken)
                    header("X-Member-Id", auth.memberId)
                    header("X-Member-Secret", auth.authSecret)
                }
                .get()
                .build()

            executeCall(
                client = client,
                request = request,
                isRetryStaleSocket = true
            ) { response ->
                val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                if (response.code == 304) {
                    val epoch = response.header("X-Dorm-Epoch")?.toLongOrNull() ?: (ifEpoch ?: 0L)
                    val serverTimeMs = response.header("X-Server-Time-Ms")?.toLongOrNull()
                        ?: System.currentTimeMillis()
                    DormDiagnosticLog.logApiSuccess("GET", pathSegments, 304, elapsedMs)
                    return@executeCall DormStateFetchResult.NotModified(epoch = epoch, serverTimeMs = serverTimeMs)
                }
                val rawBody = response.body.string()
                if (!response.isSuccessful) {
                    throw parseApiError(response.code, rawBody)
                }
                val decoded = json.decodeFromString<DormMeStateResponse>(rawBody)
                DormDiagnosticLog.logApiSuccess("GET", pathSegments, response.code, elapsedMs)
                DormStateFetchResult.Full(decoded)
            }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
            if (!coroutineContext.isActive) {
                throw CancellationException("寝室同步请求已取消", throwable)
            }
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
            DormDiagnosticLog.logApiError("GET", pathSegments, elapsedMs, throwable)
        }.getOrThrow()
    }

    suspend fun createDorm(
        auth: DormAuthCredentials,
        body: CreateDormRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v2", "dorms"), auth, json.encodeToString(body))

    suspend fun updateSettings(
        auth: DormAuthCredentials,
        dormId: String,
        body: UpdateDormSettingsRequest
    ): DormMeStateResponse =
        requestJson("PATCH", listOf("v2", "dorms", dormId, "settings"), auth, json.encodeToString(body))

    suspend fun leaveDorm(
        auth: DormAuthCredentials,
        dormId: String
    ): DormMeStateResponse =
        requestJson("POST", listOf("v2", "dorms", dormId, "leave"), auth, "{}")

    suspend fun dissolveDorm(
        auth: DormAuthCredentials,
        dormId: String
    ): DormMeStateResponse =
        requestJson("DELETE", listOf("v2", "dorms", dormId), auth, null)

    suspend fun transferOwner(
        auth: DormAuthCredentials,
        dormId: String,
        targetMemberId: String
    ): DormMeStateResponse =
        requestJson(
            "POST",
            listOf("v2", "dorms", dormId, "transfer-owner"),
            auth,
            json.encodeToString(TransferOwnerRequest(targetMemberId = targetMemberId))
        )

    suspend fun kickMember(
        auth: DormAuthCredentials,
        dormId: String,
        targetMemberId: String
    ): DormMeStateResponse =
        requestJson("POST", listOf("v2", "dorms", dormId, "members", targetMemberId, "kick"), auth, "{}")

    suspend fun upsertSelfAccount(
        auth: DormAuthCredentials,
        dormId: String,
        account: DormEncryptedAccountUpload
    ): DormMeStateResponse =
        requestJson("PUT", listOf("v2", "dorms", dormId, "accounts", "self"), auth, json.encodeToString(account))

    suspend fun upsertSelfStats(
        auth: DormAuthCredentials,
        dormId: String,
        stats: UpsertDormSignStatsRequest
    ): DormMeStateResponse =
        requestJson("PUT", listOf("v2", "dorms", dormId, "stats", "self"), auth, json.encodeToString(stats))

    suspend fun preImportAccounts(
        auth: DormAuthCredentials,
        dormId: String,
        accounts: List<DormEncryptedAccountUpload>
    ): PreImportAccountsResponse =
        requestJson(
            "POST",
            listOf("v2", "dorms", dormId, "accounts", "preimport"),
            auth,
            json.encodeToString(BatchAccountsRequest(accounts = accounts))
        )

    suspend fun deleteUnclaimedAccount(
        auth: DormAuthCredentials,
        dormId: String,
        accountId: String
    ): DormMeStateResponse =
        requestJson("DELETE", listOf("v2", "dorms", dormId, "accounts", accountId), auth, null)

    suspend fun submitNominations(
        auth: DormAuthCredentials,
        dormId: String,
        accounts: List<DormEncryptedAccountUpload>
    ): NominationsSubmitResponse =
        requestJson(
            "POST",
            listOf("v2", "dorms", dormId, "nominations"),
            auth,
            json.encodeToString(BatchAccountsRequest(accounts = accounts))
        )

    suspend fun decideNomination(
        auth: DormAuthCredentials,
        dormId: String,
        accountId: String,
        decision: String
    ): DormMeStateResponse =
        requestJson(
            "POST",
            listOf("v2", "dorms", dormId, "nominations", accountId, "decide"),
            auth,
            json.encodeToString(DecideRequest(decision = decision))
        )

    suspend fun createInvite(
        auth: DormAuthCredentials,
        dormId: String,
        body: CreateInviteRequest
    ): CreateInviteResponse =
        requestJson("POST", listOf("v2", "dorms", dormId, "invites"), auth, json.encodeToString(body))

    suspend fun revokeInvite(
        auth: DormAuthCredentials,
        dormId: String,
        inviteId: String
    ): DormMeStateResponse =
        requestJson("DELETE", listOf("v2", "dorms", dormId, "invites", inviteId), auth, null)

    suspend fun previewInvite(
        dormId: String,
        inviteCode: String
    ): DormInvitePreviewResponse =
        requestJson(
            "POST",
            listOf("v2", "dorms", "invites", "preview"),
            null,
            json.encodeToString(PreviewInviteRequest(dormId = dormId, inviteCode = inviteCode))
        )

    suspend fun joinByInvite(
        auth: DormAuthCredentials,
        body: JoinByInviteRequest
    ): DormMeStateResponse =
        requestJson("POST", listOf("v2", "dorms", "invites", "join"), auth, json.encodeToString(body))

    suspend fun decideJoinRequest(
        auth: DormAuthCredentials,
        dormId: String,
        requestId: String,
        decision: String
    ): DormMeStateResponse =
        requestJson(
            "POST",
            listOf("v2", "dorms", dormId, "requests", requestId, "decide"),
            auth,
            json.encodeToString(DecideRequest(decision = decision))
        )

    suspend fun cancelJoinRequest(
        auth: DormAuthCredentials,
        requestId: String
    ): DormMeStateResponse =
        requestJson("POST", listOf("v2", "dorms", "requests", requestId, "cancel"), auth, "{}")

    // ====================== 底层请求与连接安全加固 ======================

    private suspend inline fun <reified T> requestJson(
        method: String,
        pathSegments: List<String>,
        auth: DormAuthCredentials?,
        jsonBody: String?
    ): T = withContext(Dispatchers.IO) {
        val startedNs = System.nanoTime()
        runCatching {
            val (baseUrl, client) = getOrCreateClient()
            val url = buildRequestUrl(baseUrl, pathSegments)
            val builder = Request.Builder()
                .url(url)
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
                "DELETE" -> builder.delete()
                else -> builder.method(method, (jsonBody ?: "{}").toRequestBody(MEDIA_TYPE_JSON))
            }

            val isIdempotentRetryable = method == "GET" || method == "PUT"
            executeCall(
                client = client,
                request = builder.build(),
                isRetryStaleSocket = isIdempotentRetryable
            ) { response ->
                val rawBody = response.body.string()
                if (!response.isSuccessful) {
                    throw parseApiError(response.code, rawBody)
                }
                val decoded = json.decodeFromString<T>(rawBody)
                val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                DormDiagnosticLog.logApiSuccess(method, pathSegments, response.code, elapsedMs)
                decoded
            }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
            if (!coroutineContext.isActive) {
                throw CancellationException("寝室同步请求已取消", throwable)
            }
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
            DormDiagnosticLog.logApiError(method, pathSegments, elapsedMs, throwable)
        }.getOrThrow()
    }

    /**
     * 统一执行 OkHttp 请求：
     * - 发起前若空闲时间超过安全阈值，主动驱逐池内陈旧空闲连接（不影响并发在途请求），避免服务端关闭空闲连接后出现 EOFException；
     * - 对幂等请求（GET / PUT），若仍偶发命中被对端或移动网络断开的僵尸连接，清空空闲池后透明重试 1 次。
     */
    private suspend fun <R> executeCall(
        client: OkHttpClient,
        request: Request,
        isRetryStaleSocket: Boolean,
        block: (Response) -> R
    ): R {
        evictIdlePoolIfStale(client)
        var attempt = 0
        while (true) {
            attempt++
            val call = client.newCall(request)
            val cancelHandle = coroutineContext.job.invokeOnCompletion { cause ->
                if (cause is CancellationException) call.cancel()
            }
            val result = runCatching {
                try {
                    call.execute().use { response ->
                        val parsed = block(response)
                        lastRequestCompletedMs.set(System.currentTimeMillis())
                        parsed
                    }
                } finally {
                    cancelHandle.dispose()
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                if (!coroutineContext.isActive) {
                    throw CancellationException("寝室同步请求已取消", throwable)
                }
                if (throwable is DormApiException) {
                    lastRequestCompletedMs.set(System.currentTimeMillis())
                }
            }

            if (result.isSuccess) return result.getOrThrow()
            val error = result.exceptionOrNull()!!
            if (isRetryStaleSocket && attempt == 1 && isStaleSocketFailure(error)) {
                client.connectionPool.evictAll()
                continue
            }
            throw error
        }
    }

    private fun evictIdlePoolIfStale(client: OkHttpClient) {
        val prevMs = lastRequestCompletedMs.get()
        if (prevMs <= 0L) return
        val elapsedMs = System.currentTimeMillis() - prevMs
        if (elapsedMs < 0L || elapsedMs >= idlePoolEvictThresholdMs) {
            client.connectionPool.evictAll()
        }
    }

    private fun parseApiError(httpCode: Int, rawBody: String): DormApiException {
        val parsed = runCatching { json.decodeFromString<DormErrorResponse>(rawBody) }.getOrNull()
        val code = parsed?.error?.ifBlank { "HTTP_$httpCode" } ?: "HTTP_$httpCode"
        val fallbackMsg = if (httpCode == 410 || code == DormRules.ERROR_UPGRADE_REQUIRED) {
            "寝室同步协议已升级，请更新 StarSign 至最新版本"
        } else {
            "请求失败（HTTP $httpCode）"
        }
        val message = parsed?.message?.ifBlank { fallbackMsg } ?: fallbackMsg
        return DormApiException(httpCode, code, message)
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
            .followRedirects(false)
            .followSslRedirects(false)
            // 服务端空闲 Keep-Alive 超时较短（旧版 10s / 新版 15s），客户端须更早主动回收空闲连接
            .connectionPool(ConnectionPool(4, 6, TimeUnit.SECONDS))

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
            builder
                .proxy(Proxy.NO_PROXY)
                .sslSocketFactory(sslContext.socketFactory, trustManager)
                .hostnameVerifier(hostnameVerifier)
        }

        return builder.build()
    }

    companion object {
        private const val DEFAULT_IDLE_POOL_EVICT_THRESHOLD_MS = 5_000L
        private val MEDIA_TYPE_JSON = "application/json; charset=utf-8".toMediaType()
        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")
        private val FORBIDDEN_DOT_SEGMENTS = setOf(".", "..", "%2e", "%2e%2e")

        /** 判断是否为复用已失效 Keep-Alive 连接导致的瞬断（排除建连失败与普通业务/超时异常）。 */
        internal fun isStaleSocketFailure(throwable: Throwable): Boolean =
            generateSequence(throwable) { it.cause }
                .take(12)
                .any { cause ->
                    cause is EOFException ||
                        (cause is SocketException &&
                            cause !is ConnectException &&
                            cause !is NoRouteToHostException)
                }

        internal fun fromBase64Config(
            endpointB64: String,
            appTokenB64: String = "",
            certPemB64: String = "",
            superlinkBaseUrlB64: String = "",
            isAllowCleartextLoopbackForTests: Boolean = false
        ): DormApiClient {
            val decodedEndpoint = decodeBase64Utf8OrNull(endpointB64)
            val decodedToken = decodeBase64Utf8OrNull(appTokenB64)
            val decodedCert = decodeBase64Utf8OrNull(certPemB64)
            val decodedSuperlink = decodeBase64Utf8OrNull(superlinkBaseUrlB64).orEmpty()
            val isMalformed = decodedEndpoint == null || decodedToken == null || decodedCert == null
            return DormApiClient(
                rawEndpoint = decodedEndpoint.orEmpty(),
                appToken = decodedToken.orEmpty(),
                certPem = decodedCert.orEmpty(),
                rawSuperlinkBaseUrl = decodedSuperlink,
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
