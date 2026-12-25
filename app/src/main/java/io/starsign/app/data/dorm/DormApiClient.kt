package io.starsign.app.data.dorm

import io.starsign.app.BuildConfig
import io.starsign.app.utilities.ChaoxingPredictableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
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

/**
 * 独立于超星业务链路的寝室同步 HTTP 客户端：
 * - 从 BuildConfig Base64 解码端点、应用 Token 与可选自签 IP 证书（源码零明文）
 * - 配置了自签证书时，强制直连（Proxy.NO_PROXY）+ 固定证书 TrustManager + 严格 Host/IP 校验
 * - 未配置自签证书时（标准域名 HTTPS 场景），复用系统 CA 校验
 */
internal class DormApiClient(
    endpoint: String = decodeBase64Utf8(BuildConfig.DORM_ENDPOINT_B64),
    appToken: String = decodeBase64Utf8(BuildConfig.DORM_APP_TOKEN_B64),
    certPem: String = decodeBase64Utf8(BuildConfig.DORM_CERT_PEM_B64)
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val endpoint: String = endpoint.trim().trimEnd('/')
    private val appToken: String = appToken.trim()
    private val certPem: String = certPem.trim()

    val isConfigured: Boolean
        get() = endpoint.isNotEmpty() && httpClient != null

    private val httpClient: OkHttpClient? by lazy { buildOkHttpClient() }

    suspend fun getMyState(auth: DormAuthCredentials): DormMeStateResponse =
        requestJson("GET", "/v1/me/state", auth, null)

    suspend fun registerIdentity(
        auth: DormAuthCredentials,
        profile: DormIdentityProfileRequest
    ): DormMeStateResponse =
        requestJson("POST", "/v1/me/register", auth, json.encodeToString(profile))

    suspend fun createLobby(
        auth: DormAuthCredentials,
        body: CreateLobbyRequest
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/lobbies", auth, json.encodeToString(body))

    suspend fun joinLobby(
        auth: DormAuthCredentials,
        body: JoinLobbyRequest
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/lobbies/join", auth, json.encodeToString(body))

    suspend fun lobbyKick(
        auth: DormAuthCredentials,
        dormId: String,
        targetMemberId: String
    ): DormMeStateResponse =
        requestJson(
            "POST",
            "/v1/dorms/$dormId/lobby/kick",
            auth,
            json.encodeToString(TargetMemberRequest(targetMemberId = targetMemberId))
        )

    suspend fun leaveOrCancelLobby(
        auth: DormAuthCredentials,
        dormId: String
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/$dormId/lobby/leave", auth, "{}")

    suspend fun sealLobby(
        auth: DormAuthCredentials,
        dormId: String,
        body: SealLobbyRequest
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/$dormId/lobby/seal", auth, json.encodeToString(body))

    suspend fun createInvite(
        auth: DormAuthCredentials,
        dormId: String,
        ttlMinutes: Int
    ): DormInviteDto =
        requestJson(
            "POST",
            "/v1/dorms/$dormId/invite",
            auth,
            json.encodeToString(CreateInviteRequest(ttlMinutes = ttlMinutes))
        )

    suspend fun revokeInvites(
        auth: DormAuthCredentials,
        dormId: String
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/$dormId/invite/revoke", auth, "{}")

    suspend fun previewInvite(
        dormId: String,
        inviteToken: String
    ): DormInvitePreviewResponse =
        requestJson(
            "POST",
            "/v1/dorms/invites/preview",
            null,
            json.encodeToString(InviteTokenRequest(dormId = dormId, inviteToken = inviteToken))
        )

    suspend fun applyInvite(
        auth: DormAuthCredentials,
        body: InviteTokenRequest
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/invites/apply", auth, json.encodeToString(body))

    suspend fun cancelJoinRequest(
        auth: DormAuthCredentials,
        requestId: String
    ): DormMeStateResponse =
        requestJson("POST", "/v1/requests/$requestId/cancel", auth, "{}")

    suspend fun voteJoinRequest(
        auth: DormAuthCredentials,
        dormId: String,
        requestId: String,
        body: VoteJoinRequestBody
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/$dormId/requests/$requestId/vote", auth, json.encodeToString(body))

    suspend fun upsertPayload(
        auth: DormAuthCredentials,
        dormId: String,
        body: UpsertPayloadRequest
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/$dormId/payload", auth, json.encodeToString(body))

    suspend fun updateSettings(
        auth: DormAuthCredentials,
        dormId: String,
        body: UpdateDormSettingsRequest
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/$dormId/settings", auth, json.encodeToString(body))

    suspend fun leaveDorm(
        auth: DormAuthCredentials,
        dormId: String
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/$dormId/leave", auth, "{}")

    suspend fun createKickProposal(
        auth: DormAuthCredentials,
        dormId: String,
        targetMemberId: String,
        reason: String
    ): DormMeStateResponse =
        requestJson(
            "POST",
            "/v1/dorms/$dormId/kicks",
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
            "/v1/dorms/$dormId/kicks/$proposalId/vote",
            auth,
            json.encodeToString(VoteKickRequestBody(decision = decision))
        )

    suspend fun rotateRoomKey(
        auth: DormAuthCredentials,
        dormId: String,
        body: RotateKeyRequestBody
    ): DormMeStateResponse =
        requestJson("POST", "/v1/dorms/$dormId/keys/rotate", auth, json.encodeToString(body))

    private suspend inline fun <reified T> requestJson(
        method: String,
        path: String,
        auth: DormAuthCredentials?,
        jsonBody: String?
    ): T = withContext(Dispatchers.IO) {
        val client = httpClient
        if (!isConfigured || client == null) {
            throw ChaoxingPredictableException("寝室同步服务未配置，请联系管理员配置服务端地址")
        }
        runCatching {
            val builder = Request.Builder()
                .url("$endpoint$path")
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
            client.newCall(builder.build()).execute().use { response ->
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
                json.decodeFromString<T>(rawBody)
            }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
        }.getOrThrow()
    }

    private fun buildOkHttpClient(): OkHttpClient? {
        if (endpoint.isEmpty()) return null
        val targetUrl = endpoint.toHttpUrlOrNull() ?: return null
        return runCatching {
            val builder = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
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

            builder.build()
        }.getOrNull()
    }

    companion object {
        private val MEDIA_TYPE_JSON = "application/json; charset=utf-8".toMediaType()

        internal fun decodeBase64Utf8(encoded: String): String =
            if (encoded.isBlank()) {
                ""
            } else {
                runCatching {
                    String(Base64.getDecoder().decode(encoded.trim()), Charsets.UTF_8)
                }.getOrDefault("")
            }
    }
}
