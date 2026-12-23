package org.aquamarine5.brainspark.chaoxingsignfaker.update

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.aquamarine5.brainspark.chaoxingsignfaker.BuildConfig
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.checkPredictable
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.requirePredictable
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.sha256
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed interface AppUpdateCheckResult {
    data object Disabled : AppUpdateCheckResult
    data class UpToDate(val manifest: AppUpdateManifest) : AppUpdateCheckResult
    data class Ignored(val manifest: AppUpdateManifest) : AppUpdateCheckResult
    data class UpdateAvailable(
        val manifest: AppUpdateManifest,
        val cachedApkFile: File?
    ) : AppUpdateCheckResult
}

data class AppUpdateDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val isVerifying: Boolean = false
) {
    val fraction: Float?
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
}

/**
 * 基于 Cloudflare R2 静态清单的应用内自动更新管理器。
 * 使用独立的纯净 OkHttpClient，不复用学习通业务连接池、CookieJar 或伪装请求头。
 */
object AppUpdateManager {
    private const val CHANNEL_STABLE = "stable"
    private const val UPDATE_CACHE_SUBDIR = "updates"
    private const val PROGRESS_CALLBACK_INTERVAL_MS = 80L
    private val SAFE_FILENAME_REGEX = Regex("[^A-Za-z0-9._-]")

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val metadataClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        metadataClient.newBuilder()
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    val updateBaseUrl: String
        get() = BuildConfig.UPDATE_BASE_URL.trim().trimEnd('/')

    val isConfigured: Boolean
        get() = updateBaseUrl.isNotEmpty()

    /**
     * 检查 R2 上指定通道的最新版本清单。
     * @param isManual 手动检查时忽略「跳过此版本」偏好，确保用户随时可重新更新。
     */
    suspend fun checkForUpdate(
        context: Context,
        isManual: Boolean,
        channel: String = CHANNEL_STABLE
    ): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext AppUpdateCheckResult.Disabled
        }
        requirePredictable(updateBaseUrl.startsWith("https://", ignoreCase = true)) {
            "更新源地址必须使用 HTTPS 协议"
        }

        val manifestUrl = "$updateBaseUrl/$channel.json"
        val request = Request.Builder()
            .url(manifestUrl)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Cache-Control", "no-cache, no-store")
            .header("Pragma", "no-cache")
            .header("Accept", "application/json")
            .build()

        val call = metadataClient.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        val manifestBody = try {
            runCatching {
                call.execute().use { response ->
                    checkPredictable(response.isSuccessful) {
                        "检查更新失败（HTTP ${response.code}）"
                    }
                    val bodyString = response.body.string()
                    checkPredictable(bodyString.isNotBlank()) { "更新清单内容为空" }
                    bodyString
                }
            }.getOrElse { throwable ->
                if (throwable is CancellationException) throw throwable
                // 协程取消触发 call.cancel() 时 OkHttp 会抛 IOException，需确保还原并传播 CancellationException。
                currentCoroutineContext().ensureActive()
                throw throwable
            }
        } finally {
            cancelHandle?.dispose()
        }

        val manifest = runCatching {
            json.decodeFromString<AppUpdateManifest>(manifestBody)
        }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            checkPredictable(false) {
                "解析更新清单失败：${throwable.message ?: throwable.javaClass.simpleName}"
            }
            error("unreachable")
        }

        if (manifest.versionCode <= BuildConfig.VERSION_CODE) {
            cleanupUpdateCache(context, keepFileName = null)
            return@withContext AppUpdateCheckResult.UpToDate(manifest)
        }

        val targetApkFile = resolveTargetApkFile(context, manifest)
        cleanupUpdateCache(context, keepFileName = targetApkFile.name)

        if (!isManual && !manifest.isForceRequired(BuildConfig.VERSION_CODE)) {
            val ignoredCode = context.chaoxingDataStore.data.first()
                .preferences.ignoredUpdateVersionCode
            if (ignoredCode == manifest.versionCode) {
                return@withContext AppUpdateCheckResult.Ignored(manifest)
            }
        }

        val verifiedCachedApk = if (isApkFileValid(targetApkFile, manifest)) {
            targetApkFile
        } else {
            if (targetApkFile.exists()) targetApkFile.delete()
            null
        }

        AppUpdateCheckResult.UpdateAvailable(
            manifest = manifest,
            cachedApkFile = verifiedCachedApk
        )
    }

    /**
     * 下载目标版本 APK 至应用私有缓存目录，并在完成后执行文件大小与 SHA-256 完整性校验。
     */
    suspend fun downloadApk(
        context: Context,
        manifest: AppUpdateManifest,
        onProgress: (AppUpdateDownloadProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val targetFile = resolveTargetApkFile(context, manifest)
        if (isApkFileValid(targetFile, manifest)) {
            onProgress(
                AppUpdateDownloadProgress(
                    downloadedBytes = targetFile.length(),
                    totalBytes = targetFile.length(),
                    isVerifying = false
                )
            )
            return@withContext targetFile
        }

        val updateDir = getUpdateCacheDir(context)
        cleanupUpdateCache(context, keepFileName = null)

        val downloadUrl = manifest.resolveApkDownloadUrl(updateBaseUrl)
        val tempFile = File(updateDir, "${targetFile.name}.tmp")
        if (tempFile.exists()) tempFile.delete()

        val request = Request.Builder()
            .url(downloadUrl)
            .build()
        val call = downloadClient.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }

        val downloadResult = runCatching {
            call.execute().use { response ->
                checkPredictable(response.isSuccessful) {
                    "下载安装包失败（HTTP ${response.code}）"
                }
                val body = response.body
                val contentLength = body.contentLength()
                val totalBytes = when {
                    contentLength > 0L -> contentLength
                    manifest.apk.size > 0L -> manifest.apk.size
                    else -> -1L
                }

                var downloadedBytes = 0L
                var lastReportTimeMs = 0L
                val buffer = ByteArray(32 * 1024)

                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportTimeMs >= PROGRESS_CALLBACK_INTERVAL_MS) {
                                lastReportTimeMs = now
                                onProgress(
                                    AppUpdateDownloadProgress(
                                        downloadedBytes = downloadedBytes,
                                        totalBytes = totalBytes
                                    )
                                )
                            }
                        }
                        output.flush()
                    }
                }

                onProgress(
                    AppUpdateDownloadProgress(
                        downloadedBytes = downloadedBytes,
                        totalBytes = if (totalBytes > 0L) totalBytes else downloadedBytes,
                        isVerifying = true
                    )
                )
            }

            if (manifest.apk.size > 0L) {
                val actualSize = tempFile.length()
                checkPredictable(actualSize == manifest.apk.size) {
                    "安装包大小校验失败（期望 ${manifest.apk.size} 字节，实际 $actualSize 字节）"
                }
            }

            val expectedSha256 = manifest.apk.sha256.trim().lowercase(Locale.ROOT)
            if (expectedSha256.isNotEmpty()) {
                val actualSha256 = sha256(tempFile).lowercase(Locale.ROOT)
                checkPredictable(actualSha256 == expectedSha256) {
                    "安装包 SHA-256 校验未通过，文件可能已损坏，请重试"
                }
            }

            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            targetFile
        }

        cancelHandle?.dispose()

        downloadResult.getOrElse { throwable ->
            if (tempFile.exists()) tempFile.delete()
            if (throwable is CancellationException) throw throwable
            currentCoroutineContext().ensureActive()
            throw throwable
        }
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri()
        )

    fun installApk(context: Context, apkFile: File) {
        requirePredictable(apkFile.exists() && apkFile.length() > 0L) {
            "安装包文件不存在，请重新下载"
        }
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }

    fun openDownloadUrlInBrowser(context: Context, manifest: AppUpdateManifest) {
        val downloadUrl = manifest.resolveApkDownloadUrl(updateBaseUrl)
        val intent = Intent(Intent.ACTION_VIEW, downloadUrl.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    suspend fun ignoreVersion(context: Context, versionCode: Int) {
        context.chaoxingDataStore.updateData { current ->
            current.toBuilder()
                .setPreferences(
                    current.preferences.toBuilder()
                        .setIgnoredUpdateVersionCode(versionCode)
                        .build()
                )
                .build()
        }
    }

    suspend fun setAutoCheckUpdateEnabled(context: Context, isEnabled: Boolean) {
        context.chaoxingDataStore.updateData { current ->
            current.toBuilder()
                .setPreferences(
                    current.preferences.toBuilder()
                        .setIsDisableAutoCheckUpdate(!isEnabled)
                        .build()
                )
                .build()
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "未知大小"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun getUpdateCacheDir(context: Context): File =
        File(context.cacheDir, UPDATE_CACHE_SUBDIR).apply { mkdirs() }

    private fun resolveTargetApkFile(context: Context, manifest: AppUpdateManifest): File {
        val safeVersionName = manifest.versionName.replace(SAFE_FILENAME_REGEX, "_")
        val fileName = "StarSign-v${safeVersionName}-${manifest.versionCode}.apk"
        return File(getUpdateCacheDir(context), fileName)
    }

    private fun isApkFileValid(file: File, manifest: AppUpdateManifest): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return false
        if (manifest.apk.size > 0L && file.length() != manifest.apk.size) return false
        val expectedSha256 = manifest.apk.sha256.trim().lowercase(Locale.ROOT)
        if (expectedSha256.isEmpty()) return true
        return runCatching {
            sha256(file).lowercase(Locale.ROOT) == expectedSha256
        }.getOrDefault(false)
    }

    private fun cleanupUpdateCache(context: Context, keepFileName: String?) {
        val updateDir = File(context.cacheDir, UPDATE_CACHE_SUBDIR)
        if (!updateDir.exists()) return
        updateDir.listFiles()?.forEach { file ->
            if (file.name != keepFileName) {
                file.delete()
            }
        }
    }
}
