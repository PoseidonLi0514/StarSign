package io.starsign.app.logging

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import io.starsign.app.BuildConfig

data class DiagnosticExitReasonRecord(
    val timestamp: Long,
    val reason: Int,
    val reasonName: String,
    val status: Int,
    val importance: Int,
    val description: String,
    val processName: String
)

/**
 * 采集真实 Android 设备与模拟器/云手机运行环境，用于跨版本和模拟器问题定位。
 */
object DiagnosticDeviceInfo {
    private val emulatorKeywords = listOf(
        "generic",
        "unknown",
        "emulator",
        "sdk_gphone",
        "google_sdk",
        "goldfish",
        "ranchu",
        "vbox",
        "genymotion",
        "bluestacks",
        "nox",
        "ttvm",
        "mumu",
        "redfinger",
        "vmos",
        "ldplayer",
        "cloudphone",
        "qemu"
    )

    fun buildDeviceProfile(
        installId: String,
        deviceAlias: String,
        rawAccountName: String?
    ): DiagnosticDeviceProfile {
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val signals = detectEmulatorSignals(abis)
        val fallbackName = DiagnosticLogSanitizer.maskDisplayName(rawAccountName)
        val displayLabel = DiagnosticLogSanitizer.resolveDeviceDisplayLabel(
            deviceAlias = deviceAlias,
            rawAccountName = rawAccountName,
            model = Build.MODEL.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT
        )
        return DiagnosticDeviceProfile(
            installId = installId,
            deviceAlias = deviceAlias.trim(),
            fallbackAccountName = fallbackName,
            displayLabel = displayLabel,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            model = Build.MODEL.orEmpty(),
            device = Build.DEVICE.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            board = Build.BOARD.orEmpty(),
            product = Build.PRODUCT.orEmpty(),
            fingerprint = Build.FINGERPRINT.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = abis,
            isLikelyEmulator = signals.isNotEmpty(),
            emulatorSignals = signals,
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            buildType = BuildConfig.BUILD_TYPE
        )
    }

    fun collectMemorySnapshot(context: Context): DiagnosticMemorySnapshot {
        val runtime = Runtime.getRuntime()
        val jvmUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
        val jvmMaxMb = runtime.maxMemory() / (1024L * 1024L)
        val am = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()
        val memInfo = ActivityManager.MemoryInfo()
        val isMemInfoLoaded = runCatching {
            am?.getMemoryInfo(memInfo)
            am != null
        }.getOrDefault(false)
        return DiagnosticMemorySnapshot(
            jvmUsedMb = jvmUsedMb,
            jvmMaxMb = jvmMaxMb,
            availRamMb = if (isMemInfoLoaded) memInfo.availMem / (1024L * 1024L) else 0L,
            totalRamMb = if (isMemInfoLoaded) memInfo.totalMem / (1024L * 1024L) else 0L,
            isLowMemory = if (isMemInfoLoaded) memInfo.lowMemory else false
        )
    }

    /**
     * Android 11+ 读取系统历史进程退出记录（可捕获 ANR、Native 崩溃、LMK 杀进程），低版本安全返回空列表。
     */
    fun collectAbnormalProcessExits(
        context: Context,
        maxCount: Int = 5
    ): List<DiagnosticExitReasonRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return emptyList()
            am.getHistoricalProcessExitReasons(context.packageName, 0, maxCount)
                .filter { info ->
                    val isMainProcess = info.processName == context.packageName
                    info.reason == ApplicationExitInfo.REASON_CRASH ||
                        info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        info.reason == ApplicationExitInfo.REASON_ANR ||
                        (isMainProcess && (
                            info.reason == ApplicationExitInfo.REASON_LOW_MEMORY ||
                                info.reason == ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE
                            ))
                }
                .map { info ->
                    DiagnosticExitReasonRecord(
                        timestamp = info.timestamp,
                        reason = info.reason,
                        reasonName = mapExitReasonName(info.reason),
                        status = info.status,
                        importance = info.importance,
                        description = DiagnosticLogSanitizer.sanitizeText(info.description, 512),
                        processName = info.processName
                    )
                }
        }.getOrDefault(emptyList())
    }

    private fun detectEmulatorSignals(abis: List<String>): List<String> {
        val signals = mutableListOf<String>()
        val fields = mapOf(
            "fingerprint" to Build.FINGERPRINT.orEmpty(),
            "model" to Build.MODEL.orEmpty(),
            "hardware" to Build.HARDWARE.orEmpty(),
            "product" to Build.PRODUCT.orEmpty(),
            "brand" to Build.BRAND.orEmpty(),
            "manufacturer" to Build.MANUFACTURER.orEmpty(),
            "board" to Build.BOARD.orEmpty(),
            "device" to Build.DEVICE.orEmpty()
        )
        for ((field, value) in fields) {
            val lower = value.lowercase()
            val matched = emulatorKeywords.firstOrNull { lower.contains(it) }
            if (matched != null) {
                signals += "$field:$matched"
            }
        }
        if (abis.any { it.contains("x86", ignoreCase = true) }) {
            signals += "abi:x86"
        }
        val qemuProp = readSystemProperty("ro.kernel.qemu")
        if (qemuProp == "1") {
            signals += "prop:ro.kernel.qemu=1"
        }
        return signals.distinct()
    }

    private fun readSystemProperty(key: String): String = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getMethod("get", String::class.java, String::class.java)
        method.invoke(null, key, "") as? String ?: ""
    }.getOrDefault("")

    private fun mapExitReasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        else -> "REASON_$reason"
    }
}
