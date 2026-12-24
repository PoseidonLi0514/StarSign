package io.starsign.app.logging

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * 诊断日志一级归类，与服务端目录结构严格一一对应。
 */
enum class DiagnosticCategory(val wireName: String) {
    CRASH("crash"),
    ERROR("error"),
    SIGN("sign"),
    FETCH("fetch"),
    HTTP("http"),
    LIFECYCLE("lifecycle"),
    ROUTE_UA("route_ua")
}

enum class DiagnosticLevel(val wireName: String) {
    DEBUG("DEBUG"),
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
    FATAL("FATAL")
}

/**
 * 真实运行设备画像（与超星虚拟设备码完全独立，用于区分多安卓版本与 iOS 安卓模拟器）。
 */
@Serializable
data class DiagnosticDeviceProfile(
    val installId: String,
    val deviceAlias: String = "",
    val fallbackAccountName: String = "",
    val displayLabel: String = "",
    val manufacturer: String = "",
    val brand: String = "",
    val model: String = "",
    val device: String = "",
    val hardware: String = "",
    val board: String = "",
    val product: String = "",
    val fingerprint: String = "",
    val androidRelease: String = "",
    val sdkInt: Int = 0,
    val supportedAbis: List<String> = emptyList(),
    val isLikelyEmulator: Boolean = false,
    val emulatorSignals: List<String> = emptyList(),
    val appVersion: String = "",
    val appVersionCode: Int = 0,
    val buildType: String = ""
)

@Serializable
data class DiagnosticMemorySnapshot(
    val jvmUsedMb: Long = 0L,
    val jvmMaxMb: Long = 0L,
    val availRamMb: Long = 0L,
    val totalRamMb: Long = 0L,
    val isLowMemory: Boolean = false
)

@Serializable
data class DiagnosticLogEvent(
    val ts: Long,
    val time: String,
    val level: String,
    val category: String,
    val subCategory: String,
    val sessionId: String,
    val traceId: String = "",
    val account: String = "",
    val message: String,
    val data: Map<String, JsonElement> = emptyMap()
)

@Serializable
data class DiagnosticBatchPayload(
    val batchId: String,
    val device: DiagnosticDeviceProfile,
    val events: List<DiagnosticLogEvent>
)

@Serializable
data class DiagnosticCrashPayload(
    val crashId: String,
    val ts: Long,
    val time: String,
    val sessionId: String,
    val device: DiagnosticDeviceProfile,
    val crashType: String,
    val threadName: String,
    val account: String = "",
    val exceptionSummary: String,
    val stacktrace: String,
    val memoryInfo: DiagnosticMemorySnapshot,
    val breadcrumbs: List<String> = emptyList()
)

@Serializable
data class DiagnosticSnapshotPayload(
    val snapshotId: String,
    val snapshotType: String,
    val ts: Long,
    val device: DiagnosticDeviceProfile,
    val content: String
)

data class DiagnosticQueueStats(
    val pendingBatchFiles: Int = 0,
    val pendingCrashFiles: Int = 0,
    val activeBufferedLines: Int = 0,
    val totalPendingBytes: Long = 0L,
    val lastUploadSuccessTs: Long = 0L,
    val lastUploadError: String? = null
)

data class DiagnosticUploadSummary(
    val isConfigured: Boolean,
    val isEnabled: Boolean,
    val uploadedBatches: Int,
    val uploadedCrashes: Int,
    val uploadedSnapshots: Int,
    val failedCount: Int,
    val lastError: String? = null
)
