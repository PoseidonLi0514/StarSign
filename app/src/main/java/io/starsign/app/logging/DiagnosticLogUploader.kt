package io.starsign.app.logging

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
import io.starsign.app.BuildConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * 独立于超星业务链路的诊断日志上传器：
 * - 从 BuildConfig Base64 解码服务端端点、Token 与自签 IP 证书（源码零明文）
 * - 专用 OkHttpClient + 自签证书 TrustManager + 严格 Host/IP 校验（不共享超星连接池与 CookieJar）
 * - 使用 Gzip 压缩上传，只有收到 HTTP 2xx 才视为成功
 */
internal class DiagnosticLogUploader {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val endpoint: String = decodeBase64Utf8(BuildConfig.LOG_UPLOAD_ENDPOINT_B64).trimEnd('/')
    private val uploadToken: String = decodeBase64Utf8(BuildConfig.LOG_UPLOAD_TOKEN_B64).trim()
    private val certPem: String = decodeBase64Utf8(BuildConfig.LOG_UPLOAD_CERT_PEM_B64).trim()

    val isConfigured: Boolean
        get() = endpoint.isNotEmpty() && uploadToken.isNotEmpty() && certPem.isNotEmpty() && httpClient != null

    private val httpClient: OkHttpClient? by lazy {
        buildPinnedOkHttpClient()
    }

    suspend fun uploadBatch(payload: DiagnosticBatchPayload): Result<Unit> =
        postGzipJson("/v1/logs/batch", json.encodeToString(payload))

    suspend fun uploadCrash(payload: DiagnosticCrashPayload): Result<Unit> =
        postGzipJson("/v1/logs/crash", json.encodeToString(payload))

    suspend fun uploadSnapshot(payload: DiagnosticSnapshotPayload): Result<Unit> =
        postGzipJson("/v1/logs/snapshot", json.encodeToString(payload))

    private suspend fun postGzipJson(path: String, jsonBody: String): Result<Unit> = withContext(Dispatchers.IO) {
        val client = httpClient
        if (!isConfigured || client == null) {
            return@withContext Result.failure(IllegalStateException("诊断日志上传端点未配置"))
        }
        runCatching {
            val compressed = gzipBytes(jsonBody.toByteArray(Charsets.UTF_8))
            val request = Request.Builder()
                .url("$endpoint$path")
                .header("X-Upload-Token", uploadToken)
                .header("Content-Encoding", "gzip")
                .header("Content-Type", "application/json; charset=utf-8")
                .post(compressed.toRequestBody(MEDIA_TYPE_JSON))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val bodySnippet = runCatching { response.body.string().take(200) }.getOrDefault("")
                    error("HTTP ${response.code}: $bodySnippet")
                }
            }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
        }
    }

    private fun buildPinnedOkHttpClient(): OkHttpClient? {
        if (endpoint.isEmpty() || uploadToken.isEmpty() || certPem.isEmpty()) return null
        val targetHost = endpoint.toHttpUrlOrNull()?.host ?: return null
        return runCatching {
            val certFactory = CertificateFactory.getInstance("X.509")
            val pinnedCert = ByteArrayInputStream(certPem.toByteArray(Charsets.UTF_8)).use { input ->
                certFactory.generateCertificate(input) as X509Certificate
            }
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("starsign_log_collector", pinnedCert)
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore)
            }
            val trustManager = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(trustManager), SecureRandom())
            }
            val hostnameVerifier = HostnameVerifier { hostname, session ->
                if (!hostname.equals(targetHost, ignoreCase = true)) return@HostnameVerifier false
                val peerCert = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
                    ?: return@HostnameVerifier false
                peerCert.encoded.contentEquals(pinnedCert.encoded)
            }
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(2, 30, TimeUnit.SECONDS))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .sslSocketFactory(sslContext.socketFactory, trustManager)
                .hostnameVerifier(hostnameVerifier)
                .retryOnConnectionFailure(true)
                .build()
        }.getOrNull()
    }

    private fun gzipBytes(raw: ByteArray): ByteArray {
        val output = ByteArrayOutputStream(raw.size / 2 + 64)
        GZIPOutputStream(output).use { gz ->
            gz.write(raw)
        }
        return output.toByteArray()
    }

    companion object {
        private val MEDIA_TYPE_JSON = "application/json; charset=utf-8".toMediaType()

        private fun decodeBase64Utf8(encoded: String): String {
            if (encoded.isBlank()) return ""
            return runCatching {
                String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
            }.getOrDefault("")
        }
    }
}
