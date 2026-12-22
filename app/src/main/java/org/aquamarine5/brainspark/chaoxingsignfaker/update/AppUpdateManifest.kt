package org.aquamarine5.brainspark.chaoxingsignfaker.update

import kotlinx.serialization.Serializable
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.requirePredictable

/**
 * 托管在 Cloudflare R2 上的应用更新清单模型（例如 stable.json）。
 */
@Serializable
data class AppUpdateManifest(
    val schemaVersion: Int = 1,
    val channel: String = "stable",
    val versionCode: Int,
    val versionName: String,
    val minSupportedVersionCode: Int = 0,
    val forceUpdate: Boolean = false,
    val publishedAt: String = "",
    val changelog: String = "",
    val apk: AppUpdateApkInfo
) {
    /**
     * 判断当前安装版本是否必须强制更新（清单显式标记强更，或低于最低兼容版本号）。
     */
    fun isForceRequired(currentVersionCode: Int): Boolean =
        forceUpdate || (minSupportedVersionCode > 0 && currentVersionCode < minSupportedVersionCode)

    /**
     * 将 apk.url 解析为合法的 HTTPS 绝对下载地址，支持相对路径或完整 URL。
     */
    fun resolveApkDownloadUrl(baseUrl: String): String {
        val rawUrl = apk.url.trim()
        requirePredictable(rawUrl.isNotEmpty()) { "更新清单缺少 APK 下载地址" }
        val resolvedUrl = if (
            rawUrl.startsWith("https://", ignoreCase = true) ||
            rawUrl.startsWith("http://", ignoreCase = true)
        ) {
            rawUrl
        } else {
            val normalizedBase = baseUrl.trim().trimEnd('/')
            requirePredictable(normalizedBase.isNotEmpty()) { "未配置更新源地址" }
            "$normalizedBase/${rawUrl.trimStart('/')}"
        }
        requirePredictable(resolvedUrl.startsWith("https://", ignoreCase = true)) {
            "更新包下载地址仅允许使用 HTTPS 协议"
        }
        return resolvedUrl
    }
}

@Serializable
data class AppUpdateApkInfo(
    val url: String,
    val size: Long = 0L,
    val sha256: String = ""
)
