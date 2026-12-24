package org.aquamarine5.brainspark.chaoxingsignfaker.utilities

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingClientConfig
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingDeviceInfoHelper
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class UaHeaderLogExportResult(
    val displayPath: String,
    val lineCount: Int,
    val byteCount: Long
)

object UaHeaderDebugLogger {
    private const val TAG = "UaHeaderDebug"
    private const val LOG_FILE_NAME = "ua_header_debug.log"
    private const val EXPORT_SUB_DIR = "StarSign"
    private const val MAX_MEMORY_LINES = 2000
    private const val MAX_LOG_FILE_BYTES = 2 * 1024 * 1024L
    private const val TRIM_KEEP_BYTES = 1024 * 1024

    private val timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val exportNameFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val lock = Any()
    private val memoryLines = ArrayDeque<String>(MAX_MEMORY_LINES)

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        val targetFile = File(context.applicationContext.filesDir, LOG_FILE_NAME)
        synchronized(lock) {
            if (logFile == null) {
                logFile = targetFile
                if (memoryLines.isNotEmpty()) {
                    val snapshot = memoryLines.joinToString("\n") + "\n"
                    runCatching {
                        targetFile.appendText(snapshot, Charsets.UTF_8)
                        trimFileIfNeeded(targetFile)
                    }
                }
            }
        }
    }

    fun log(category: String, message: String) {
        val timestamp = LocalDateTime.now().format(timeFormatter)
        val threadName = Thread.currentThread().name
        val line = "$timestamp [$threadName] [$category] $message"
        Log.d(TAG, line)
        synchronized(lock) {
            if (memoryLines.size >= MAX_MEMORY_LINES) {
                memoryLines.removeFirst()
            }
            memoryLines.addLast(line)
            val file = logFile
            if (file != null) {
                runCatching {
                    file.appendText(line + "\n", Charsets.UTF_8)
                    trimFileIfNeeded(file)
                }
            }
        }
    }

    fun logProfileLoaded(
        ownerLabel: String,
        source: String,
        uniqueId: String,
        deviceModel: String,
        virtualDeviceProfile: ChaoxingDeviceInfoHelper.VirtualDeviceProfile?,
        nativeUa: String,
        webViewUa: String
    ) {
        val clientInfo = ChaoxingClientConfig.current
        val mode = if (virtualDeviceProfile != null) "virtual" else "local"
        val brand = virtualDeviceProfile?.brand ?: Build.BRAND.orEmpty()
        val model = virtualDeviceProfile?.model ?: deviceModel
        val osVer = virtualDeviceProfile?.osVer ?: Build.VERSION.RELEASE.orEmpty()
        val buildId = virtualDeviceProfile?.buildId ?: Build.ID.orEmpty()
        val board = virtualDeviceProfile?.board ?: Build.BOARD.orEmpty()
        val hardware = virtualDeviceProfile?.hardware ?: Build.HARDWARE.orEmpty()
        val resolution = virtualDeviceProfile?.resolution ?: "local"
        val dpi = virtualDeviceProfile?.dpi ?: "local"
        val chromeVer = virtualDeviceProfile?.webViewChromeVersion ?: "local"
        val fingerprint = virtualDeviceProfile?.fingerprint ?: Build.FINGERPRINT.orEmpty()
        log(
            "PROFILE_LOAD",
            "source=$source owner=$ownerLabel mode=$mode preset=${clientInfo.identity}(${clientInfo.packageName},isCustom=${clientInfo.isCustom}) " +
                "brand=$brand model=$model osVer=$osVer buildId=$buildId board=$board hardware=$hardware " +
                "resolution=$resolution dpi=$dpi chromeVer=$chromeVer uniqueId=$uniqueId fingerprint=$fingerprint " +
                "| nativeUa=$nativeUa | webViewUa=$webViewUa"
        )
    }

    fun logRequestHeaders(
        ownerLabel: String,
        headerProfile: String,
        isUaReplaced: Boolean,
        request: Request
    ) {
        val refererSummary = request.header("Referer")?.let { raw ->
            raw.toHttpUrlOrNull()?.let { "${it.host}${it.encodedPath}" } ?: raw.take(80)
        } ?: "<none>"
        log(
            "REQ_HEADERS",
            "owner=$ownerLabel method=${request.method} url=${request.url.host}${request.url.encodedPath} " +
                "headerProfile=$headerProfile isUaReplaced=$isUaReplaced " +
                "xRequestedWith=${request.header("X-Requested-With") ?: "<none>"} " +
                "origin=${request.header("Origin") ?: "<none>"} " +
                "acceptLanguage=${request.header("Accept-Language") ?: "<none>"} " +
                "referer=$refererSummary " +
                "ua=${request.header("User-Agent") ?: "<none>"}"
        )
    }

    fun logDeviceInfoBuilt(
        isVirtual: Boolean,
        brand: String,
        model: String,
        osVer: String,
        board: String,
        hardware: String,
        resolution: String,
        dpi: String,
        appName: String,
        appVer: String,
        versionCode: String,
        androidId: String,
        deviceUniqueId: String
    ) {
        log(
            "DEVICE_INFO_BUILD",
            "isVirtual=$isVirtual brand=$brand model=$model osVer=$osVer board=$board hardware=$hardware " +
                "resolution=$resolution dpi=$dpi appName=$appName appVer=$appVer versionCode=$versionCode " +
                "androidIdPrefix=${androidId.take(6)} deviceUniqueIdPrefix=${deviceUniqueId.take(8)}"
        )
    }

    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        init(context)
        synchronized(lock) {
            memoryLines.clear()
            val file = logFile
            if (file != null && file.exists()) {
                runCatching { file.writeText("", Charsets.UTF_8) }
            }
        }
    }

    suspend fun exportToDownloads(context: Context): UaHeaderLogExportResult =
        withContext(Dispatchers.IO) {
            init(context)
            val snapshotSection = buildStoredAccountsSnapshot(context)
            val content = readAllLogText()
            val runtimeLineCount =
                if (content.isBlank()) 0 else content.lineSequence().count { it.isNotEmpty() }
            val clientInfo = ChaoxingClientConfig.current
            val header = buildString {
                appendLine("# StarSign UA & WebView Header Routing Debug Log")
                appendLine("# ExportedAt: ${LocalDateTime.now().format(timeFormatter)}")
                appendLine("# HostDevice: Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.BRAND} ${Build.MODEL} Build/${Build.ID}")
                appendLine("# ClientPreset: identity=${clientInfo.identity}, displayName=${clientInfo.displayName}, packageName=${clientInfo.packageName}, isCustom=${clientInfo.isCustom}, appVersion=${clientInfo.appVersionName}, versionCode=${clientInfo.clientVersionCode}")
                appendLine("# RuntimeLogLines: $runtimeLineCount")
                appendLine()
                append(snapshotSection)
                appendLine("# --- Runtime Logs ---")
            }
            val payload = (header + content).toByteArray(Charsets.UTF_8)
            val fileName = "ua_header_debug_${LocalDateTime.now().format(exportNameFormatter)}.log"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$EXPORT_SUB_DIR"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                checkPredictable(uri != null) { "无法在 Download 目录创建 UA 日志文件" }
                val writeResult = runCatching {
                    val outputStream = resolver.openOutputStream(uri)
                    checkPredictable(outputStream != null) { "无法打开 UA 日志输出流" }
                    outputStream.use { stream ->
                        stream.write(payload)
                        stream.flush()
                    }
                    val finishValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(uri, finishValues, null, null)
                }
                writeResult.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    runCatching { resolver.delete(uri, null, null) }
                    throw throwable
                }
                return@withContext UaHeaderLogExportResult(
                    displayPath = "Download/$EXPORT_SUB_DIR/$fileName",
                    lineCount = runtimeLineCount,
                    byteCount = payload.size.toLong()
                )
            }

            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            val exportDir = File(baseDir, EXPORT_SUB_DIR).apply { mkdirs() }
            val exportFile = File(exportDir, fileName)
            exportFile.writeBytes(payload)
            UaHeaderLogExportResult(
                displayPath = exportFile.absolutePath,
                lineCount = runtimeLineCount,
                byteCount = payload.size.toLong()
            )
        }

    private suspend fun buildStoredAccountsSnapshot(context: Context): String {
        val dataStore = runCatching { context.chaoxingDataStore.data.first() }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            return "# --- Stored Accounts Snapshot Failed: ${throwable.javaClass.simpleName}: ${throwable.message} ---\n\n"
        }
        val clientInfo = ChaoxingClientConfig.current
        return buildString {
            appendLine("# --- Stored Accounts Snapshot (self + ${dataStore.otherUsersList.size} otherUsers) ---")
            val loginSession = dataStore.loginSession
            if (loginSession.phoneNumber.isNotEmpty()) {
                val localProfile = ChaoxingDeviceInfoHelper.resolveLocalVirtualDeviceProfile(
                    loginSession.phoneNumber,
                    loginSession.uniqueId
                )
                val localModel = localProfile?.model ?: ChaoxingDeviceInfoHelper.localDeviceModel()
                val nativeUa = clientInfo.resolveUserAgent(
                    loginSession.uniqueId,
                    localModel,
                    localProfile
                )
                val webViewUa = clientInfo.resolveWebViewUserAgent(
                    loginSession.uniqueId,
                    localModel,
                    localProfile
                )
                appendLine(
                    "[SNAPSHOT] owner=self(${SignRouteDebugLogger.maskPhoneNumber(loginSession.phoneNumber)}) " +
                        "mode=${if (localProfile != null) "local_virtual_fallback" else "local"} " +
                        "brand=${localProfile?.brand ?: Build.BRAND} model=$localModel " +
                        "osVer=${localProfile?.osVer ?: Build.VERSION.RELEASE} buildId=${localProfile?.buildId ?: Build.ID} " +
                        "uniqueId=${loginSession.uniqueId} | nativeUa=$nativeUa | webViewUa=$webViewUa"
                )
            }
            dataStore.otherUsersList.forEach { session ->
                val storedModel = session.deviceModel
                val isValidStoredModel = ChaoxingDeviceInfoHelper.isValidDeviceModel(storedModel)
                val profile = ChaoxingDeviceInfoHelper.createVirtualDeviceProfile(
                    session.phoneNumber,
                    session.uniqueId,
                    storedModel
                )
                val nativeUa = clientInfo.resolveUserAgent(
                    session.uniqueId,
                    profile.model,
                    profile
                )
                val webViewUa = clientInfo.resolveWebViewUserAgent(
                    session.uniqueId,
                    profile.model,
                    profile
                )
                appendLine(
                    "[SNAPSHOT] owner=other(${SignRouteDebugLogger.maskPhoneNumber(session.phoneNumber)}) " +
                        "mode=virtual storedModel=$storedModel isValidStoredModel=$isValidStoredModel " +
                        "brand=${profile.brand} model=${profile.model} osVer=${profile.osVer} buildId=${profile.buildId} " +
                        "board=${profile.board} hardware=${profile.hardware} resolution=${profile.resolution} dpi=${profile.dpi} " +
                        "chromeVer=${profile.webViewChromeVersion} uniqueId=${session.uniqueId} " +
                        "| nativeUa=$nativeUa | webViewUa=$webViewUa"
                )
            }
            appendLine()
        }
    }

    private fun readAllLogText(): String = synchronized(lock) {
        val file = logFile
        if (file != null && file.exists()) {
            val fileText = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            if (!fileText.isNullOrEmpty()) {
                return@synchronized fileText
            }
        }
        if (memoryLines.isEmpty()) "" else memoryLines.joinToString("\n") + "\n"
    }

    private fun trimFileIfNeeded(file: File) {
        if (file.length() <= MAX_LOG_FILE_BYTES) return
        val bytes = file.readBytes()
        if (bytes.size <= TRIM_KEEP_BYTES) return
        val start = bytes.size - TRIM_KEEP_BYTES
        var lineStart = start
        while (lineStart < bytes.size && bytes[lineStart] != '\n'.code.toByte()) {
            lineStart++
        }
        val offset = if (lineStart + 1 < bytes.size) lineStart + 1 else start
        file.writeBytes(bytes.copyOfRange(offset, bytes.size))
    }
}
