package io.starsign.app.logging

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import io.starsign.app.data.settings.SettingsRepository
import io.starsign.app.utilities.chaoxingDataStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 全局诊断日志中心：
 * 采用“本地 JSONL 分片优先落盘 + 混合触发异步批量上传”策略：
 * 1. 未捕获崩溃同步直写 crashes/，下次启动优先上传
 * 2. 签到完成、非预期异常、切后台防抖触发即时上传
 * 3. 前台每 60 秒或分片封口时自动兜底上传，不依赖系统后台保活
 * 4. 设置页可手动一键上传（附带路由/UA 诊断快照）
 */
object DiagnosticLogger {
    private const val TAG = "DiagnosticLogger"
    private const val DEBOUNCE_FLUSH_MS = 2500L
    private const val FOREGROUND_POLL_MS = 60_000L
    private const val MAX_SNAPSHOT_BYTES = 256 * 1024

    private val timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
        .withZone(ZoneId.systemDefault())
    private val backoffScheduleMs = longArrayOf(30_000L, 120_000L, 300_000L)

    private val isInitialized = AtomicBoolean(false)
    private val traceCounter = AtomicLong(0L)
    private val writerDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "starsign-diag-writer").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writerScope = CoroutineScope(SupervisorJob() + writerDispatcher)
    private val uploadMutex = Mutex()

    private val sessionId: String = "s_${UUID.randomUUID().toString().replace("-", "").take(12)}"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var store: DiagnosticLogStore? = null

    private val uploader = DiagnosticLogUploader()

    @Volatile
    private var installId: String = "pending"

    @Volatile
    private var deviceAlias: String = ""

    @Volatile
    private var isUploadEnabled: Boolean = true

    @Volatile
    private var currentRawAccountName: String? = null

    @Volatile
    private var currentAccountSummary: String = ""

    @Volatile
    private var consecutiveFailures: Int = 0

    @Volatile
    private var nextAllowedUploadAtMs: Long = 0L

    @Volatile
    private var lastUploadSuccessTs: Long = 0L

    @Volatile
    private var lastUploadError: String? = null

    @Volatile
    private var debounceFlushJob: Job? = null

    @Volatile
    private var foregroundPollJob: Job? = null

    private val _queueStats = MutableStateFlow(DiagnosticQueueStats())
    val queueStats: StateFlow<DiagnosticQueueStats> = _queueStats.asStateFlow()

    val isUploadEndpointConfigured: Boolean
        get() = uploader.isConfigured

    fun init(context: Context) {
        if (!isInitialized.compareAndSet(false, true)) return
        val applicationContext = context.applicationContext
        appContext = applicationContext
        val localStore = DiagnosticLogStore(applicationContext.filesDir)
        store = localStore
        installUncaughtExceptionHandler(applicationContext, localStore)

        ioScope.launch {
            val settingsRepo = SettingsRepository(applicationContext.chaoxingDataStore)
            val resolvedId = runCatching {
                settingsRepo.ensureDiagnosticInstallId {
                    UUID.randomUUID().toString().replace("-", "").take(16)
                }
            }.onFailure {
                if (it is CancellationException) throw it
            }.getOrElse { UUID.randomUUID().toString().replace("-", "").take(16) }
            installId = resolvedId

            runCatching {
                val snapshot = settingsRepo.readSnapshot()
                isUploadEnabled = !snapshot.preferences.isDisableDiagnosticLogUpload
                deviceAlias = snapshot.preferences.diagnosticDeviceAlias
                if (snapshot.hasLoginSession()) {
                    val session = snapshot.loginSession
                    updateAccountContext(
                        rawName = session.name,
                        phoneNumber = session.phoneNumber,
                        puid = if (session.hasPuid()) session.puid else null
                    )
                }
            }.onFailure {
                if (it is CancellationException) throw it
            }

            logDeviceEnvironmentSnapshot(applicationContext)
            collectAndEnqueueHistoricalExitReasons(applicationContext, localStore)
            refreshQueueStats()
            triggerUploadAsync(isBypassBackoff = true)
        }
    }

    fun updatePreferences(isEnabled: Boolean, alias: String) {
        isUploadEnabled = isEnabled
        deviceAlias = alias.trim()
        refreshQueueStats()
        if (isEnabled) {
            scheduleDebouncedFlush()
        }
    }

    fun updateAccountContext(rawName: String?, phoneNumber: String?, puid: Int?) {
        if (!rawName.isNullOrBlank()) {
            currentRawAccountName = rawName.trim()
        }
        val summary = DiagnosticLogSanitizer.formatAccountSummary(
            role = "self",
            rawName = rawName ?: currentRawAccountName,
            phoneNumber = phoneNumber,
            puid = puid
        )
        if (summary != "self") {
            currentAccountSummary = summary
        }
    }

    fun clearAccountContext() {
        currentRawAccountName = null
        currentAccountSummary = ""
    }

    fun currentDeviceDisplayLabel(): String =
        DiagnosticLogSanitizer.resolveDeviceDisplayLabel(
            deviceAlias = deviceAlias,
            rawAccountName = currentRawAccountName,
            model = Build.MODEL.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT
        )

    fun currentFallbackAccountDisplayName(): String =
        DiagnosticLogSanitizer.maskDisplayName(currentRawAccountName)

    fun newTraceId(prefix: String = "tr"): String {
        val seq = traceCounter.incrementAndGet()
        return "${prefix}_${sessionId.takeLast(6)}_$seq"
    }

    fun onAppForeground() {
        logLifecycle(
            subCategory = "lifecycle.foreground",
            message = "应用进入前台"
        )
        startForegroundPolling()
        triggerUploadAsync(isBypassBackoff = false)
    }

    fun onAppBackground() {
        logLifecycle(
            subCategory = "lifecycle.background",
            message = "应用切入后台"
        )
        foregroundPollJob?.cancel()
        foregroundPollJob = null
        ioScope.launch {
            sealAndUploadLocked(
                isManual = false,
                isBypassBackoff = true,
                isIncludeSnapshots = false
            )
        }
    }

    fun logSign(
        subCategory: String,
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        traceId: String = "",
        account: String = "",
        fields: Map<String, Any?> = emptyMap()
    ) {
        enqueueEvent(
            category = DiagnosticCategory.SIGN,
            subCategory = subCategory,
            level = level,
            traceId = traceId,
            account = account.ifBlank { currentAccountSummary },
            message = message,
            fields = fields
        )
    }

    fun onSignFlowCompleted() {
        scheduleDebouncedFlush()
    }

    fun logFetch(
        subCategory: String,
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        traceId: String = "",
        account: String = "",
        fields: Map<String, Any?> = emptyMap()
    ) {
        enqueueEvent(
            category = DiagnosticCategory.FETCH,
            subCategory = subCategory,
            level = level,
            traceId = traceId,
            account = account.ifBlank { currentAccountSummary },
            message = message,
            fields = fields
        )
        if (level == DiagnosticLevel.ERROR || level == DiagnosticLevel.WARN) {
            scheduleDebouncedFlush()
        }
    }

    fun logHttp(
        subCategory: String,
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.DEBUG,
        traceId: String = "",
        account: String = "",
        fields: Map<String, Any?> = emptyMap()
    ) {
        enqueueEvent(
            category = DiagnosticCategory.HTTP,
            subCategory = subCategory,
            level = level,
            traceId = traceId,
            account = account.ifBlank { currentAccountSummary },
            message = message,
            fields = fields
        )
        if (level == DiagnosticLevel.ERROR) {
            scheduleDebouncedFlush()
        }
    }

    fun logError(
        subCategory: String,
        message: String,
        throwable: Throwable? = null,
        traceId: String = "",
        account: String = "",
        fields: Map<String, Any?> = emptyMap()
    ) {
        val merged = LinkedHashMap<String, Any?>(fields.size + 3)
        merged.putAll(fields)
        if (throwable != null) {
            merged["exceptionType"] = throwable.javaClass.name
            merged["exceptionMessage"] = DiagnosticLogSanitizer.sanitizeText(throwable.message, 600)
            merged["stacktrace"] = DiagnosticLogSanitizer.sanitizeText(formatStacktrace(throwable), 3000)
        }
        enqueueEvent(
            category = DiagnosticCategory.ERROR,
            subCategory = subCategory,
            level = DiagnosticLevel.ERROR,
            traceId = traceId,
            account = account.ifBlank { currentAccountSummary },
            message = message,
            fields = merged
        )
        scheduleDebouncedFlush()
    }

    fun logLifecycle(
        subCategory: String,
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        fields: Map<String, Any?> = emptyMap()
    ) {
        enqueueEvent(
            category = DiagnosticCategory.LIFECYCLE,
            subCategory = subCategory,
            level = level,
            traceId = "",
            account = currentAccountSummary,
            message = message,
            fields = fields
        )
    }

    /**
     * 记录本机 OAID 采集与设备码来源的脱敏状态（仅上报状态/通道/长度，绝不上报 OAID 或 deviceCode 原文）。
     */
    fun logOaidStatus(
        oaidStatus: String,
        isOaidAvailable: Boolean,
        provider: String,
        oaidLength: Int,
        deviceCodeSource: String,
        isUpgraded: Boolean,
        errorSummary: String? = null,
        isManualRefresh: Boolean = false
    ) {
        val level = when {
            oaidStatus == "error" || deviceCodeSource == "oaid_collided_fallback" -> DiagnosticLevel.WARN
            else -> DiagnosticLevel.INFO
        }
        val fields = buildMap<String, Any?> {
            put("oaidStatus", oaidStatus)
            put("oaidAvailable", isOaidAvailable)
            put("oaidProvider", provider)
            put("oaidLength", oaidLength)
            put("deviceCodeSource", deviceCodeSource)
            put("isDeviceCodeUpgraded", isUpgraded)
            put("isManualRefresh", isManualRefresh)
            if (!errorSummary.isNullOrBlank()) {
                put("errorSummary", errorSummary)
            }
        }
        logLifecycle(
            subCategory = "lifecycle.oaid",
            message = "本机 OAID 检测完成 (status=$oaidStatus, provider=$provider, len=$oaidLength, source=$deviceCodeSource)",
            level = level,
            fields = fields
        )
    }

    /**
     * 设置页“立即上传诊断日志”手动入口：封口当前所有日志并可选附带路由与 UA 调试日志快照。
     */
    suspend fun flushNow(isIncludeDebugSnapshots: Boolean = true): DiagnosticUploadSummary =
        sealAndUploadLocked(
            isManual = true,
            isBypassBackoff = true,
            isIncludeSnapshots = isIncludeDebugSnapshots
        )

    fun refreshQueueStats() {
        val localStore = store ?: return
        _queueStats.value = localStore.computeStats(lastUploadSuccessTs, lastUploadError)
    }

    private fun enqueueEvent(
        category: DiagnosticCategory,
        subCategory: String,
        level: DiagnosticLevel,
        traceId: String,
        account: String,
        message: String,
        fields: Map<String, Any?>
    ) {
        val localStore = store ?: return
        val ts = System.currentTimeMillis()
        val event = DiagnosticLogEvent(
            ts = ts,
            time = formatTimestamp(ts),
            level = level.wireName,
            category = category.wireName,
            subCategory = subCategory,
            sessionId = sessionId,
            traceId = traceId,
            account = account,
            message = DiagnosticLogSanitizer.sanitizeText(message, 1000),
            data = fields.toSanitizedJsonMap()
        )
        localStore.recordBreadcrumb(event)
        writerScope.launch {
            val isSealed = localStore.appendEvent(event)
            refreshQueueStats()
            if (isSealed) {
                triggerUploadAsync(isBypassBackoff = false)
            }
        }
    }

    private fun installUncaughtExceptionHandler(context: Context, localStore: DiagnosticLogStore) {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val ts = System.currentTimeMillis()
                val crashId = "c_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val profile = buildCurrentDeviceProfile()
                val payload = DiagnosticCrashPayload(
                    crashId = crashId,
                    ts = ts,
                    time = formatTimestamp(ts),
                    sessionId = sessionId,
                    device = profile,
                    crashType = "uncaught_exception",
                    threadName = thread.name,
                    account = currentAccountSummary,
                    exceptionSummary = DiagnosticLogSanitizer.sanitizeText(
                        "${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}",
                        400
                    ),
                    stacktrace = DiagnosticLogSanitizer.sanitizeText(formatStacktrace(throwable), 16_000),
                    memoryInfo = DiagnosticDeviceInfo.collectMemorySnapshot(context),
                    breadcrumbs = localStore.snapshotBreadcrumbs()
                )
                localStore.writeCrashSync(payload)
            }.onFailure { err ->
                Log.e(TAG, "Failed to persist crash report", err)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun logDeviceEnvironmentSnapshot(context: Context) {
        val profile = buildCurrentDeviceProfile()
        val mem = DiagnosticDeviceInfo.collectMemorySnapshot(context)
        logLifecycle(
            subCategory = "lifecycle.env",
            message = "设备环境初始化完成 (${profile.displayLabel}, Android ${profile.androidRelease}/API ${profile.sdkInt}, emulator=${profile.isLikelyEmulator})",
            fields = mapOf(
                "manufacturer" to profile.manufacturer,
                "brand" to profile.brand,
                "model" to profile.model,
                "hardware" to profile.hardware,
                "board" to profile.board,
                "abis" to profile.supportedAbis.joinToString(","),
                "sdkInt" to profile.sdkInt,
                "androidRelease" to profile.androidRelease,
                "isLikelyEmulator" to profile.isLikelyEmulator,
                "emulatorSignals" to profile.emulatorSignals.joinToString(","),
                "appVersion" to "${profile.appVersion}(${profile.appVersionCode})",
                "jvmUsedMb" to mem.jvmUsedMb,
                "jvmMaxMb" to mem.jvmMaxMb,
                "availRamMb" to mem.availRamMb,
                "totalRamMb" to mem.totalRamMb,
                "isLowMemory" to mem.isLowMemory,
                "isUploadConfigured" to uploader.isConfigured,
                "isUploadEnabled" to isUploadEnabled
            )
        )
    }

    private fun collectAndEnqueueHistoricalExitReasons(
        context: Context,
        localStore: DiagnosticLogStore
    ) {
        val lastReportedTs = localStore.readLastReportedExitTimestamp()
        val abnormalExits = DiagnosticDeviceInfo.collectAbnormalProcessExits(context)
            .filter { it.timestamp > lastReportedTs }
            .sortedBy { it.timestamp }
        if (abnormalExits.isEmpty()) return
        val profile = buildCurrentDeviceProfile()
        val mem = DiagnosticDeviceInfo.collectMemorySnapshot(context)
        for (exit in abnormalExits) {
            val crashId = "exit_${exit.timestamp}_${exit.reason}"
            val payload = DiagnosticCrashPayload(
                crashId = crashId,
                ts = exit.timestamp,
                time = formatTimestamp(exit.timestamp),
                sessionId = sessionId,
                device = profile,
                crashType = "process_exit_${exit.reasonName.lowercase()}",
                threadName = exit.processName,
                account = currentAccountSummary,
                exceptionSummary = "SystemExit(${exit.reasonName}, status=${exit.status}): ${exit.description}",
                stacktrace = "HistoricalProcessExitInfo: reason=${exit.reasonName}(${exit.reason}), " +
                    "status=${exit.status}, importance=${exit.importance}, process=${exit.processName}\n" +
                    "description=${exit.description}",
                memoryInfo = mem,
                breadcrumbs = emptyList()
            )
            localStore.writeCrashSync(payload)
        }
        localStore.saveLastReportedExitTimestamp(abnormalExits.maxOf { it.timestamp })
    }

    private fun startForegroundPolling() {
        if (foregroundPollJob?.isActive == true) return
        foregroundPollJob = ioScope.launch {
            while (isActive) {
                delay(FOREGROUND_POLL_MS)
                sealAndUploadLocked(
                    isManual = false,
                    isBypassBackoff = false,
                    isIncludeSnapshots = false
                )
            }
        }
    }

    private fun scheduleDebouncedFlush() {
        debounceFlushJob?.cancel()
        debounceFlushJob = ioScope.launch {
            delay(DEBOUNCE_FLUSH_MS)
            sealAndUploadLocked(
                isManual = false,
                isBypassBackoff = false,
                isIncludeSnapshots = false
            )
        }
    }

    private fun triggerUploadAsync(isBypassBackoff: Boolean) {
        ioScope.launch {
            sealAndUploadLocked(
                isManual = false,
                isBypassBackoff = isBypassBackoff,
                isIncludeSnapshots = false
            )
        }
    }

    private suspend fun sealAndUploadLocked(
        isManual: Boolean,
        isBypassBackoff: Boolean,
        isIncludeSnapshots: Boolean
    ): DiagnosticUploadSummary = uploadMutex.withLock {
        val localStore = store ?: return@withLock DiagnosticUploadSummary(
            isConfigured = uploader.isConfigured,
            isEnabled = isUploadEnabled,
            uploadedBatches = 0,
            uploadedCrashes = 0,
            uploadedSnapshots = 0,
            failedCount = 0,
            lastError = "日志系统尚未初始化"
        )
        if (!uploader.isConfigured) {
            return@withLock DiagnosticUploadSummary(
                isConfigured = false,
                isEnabled = isUploadEnabled,
                uploadedBatches = 0,
                uploadedCrashes = 0,
                uploadedSnapshots = 0,
                failedCount = 0,
                lastError = "未配置日志上传地址"
            )
        }
        // 等待冷启动异步读取 DataStore 拿到稳定 installId 后再发起首次上传，避免产生 [pending] 幽灵设备条目
        if (installId == "pending") {
            return@withLock DiagnosticUploadSummary(
                isConfigured = true,
                isEnabled = isUploadEnabled,
                uploadedBatches = 0,
                uploadedCrashes = 0,
                uploadedSnapshots = 0,
                failedCount = 0
            )
        }
        // 自动上传链路严格尊重“自动上传诊断日志”开关，仅手动点击“立即上传”时允许忽略该开关
        if (!isUploadEnabled && !isManual) {
            return@withLock DiagnosticUploadSummary(
                isConfigured = true,
                isEnabled = false,
                uploadedBatches = 0,
                uploadedCrashes = 0,
                uploadedSnapshots = 0,
                failedCount = 0
            )
        }
        val now = System.currentTimeMillis()
        if (!isManual && !isBypassBackoff && now < nextAllowedUploadAtMs) {
            return@withLock DiagnosticUploadSummary(
                isConfigured = true,
                isEnabled = isUploadEnabled,
                uploadedBatches = 0,
                uploadedCrashes = 0,
                uploadedSnapshots = 0,
                failedCount = 0,
                lastError = lastUploadError
            )
        }

        // 先等写线程排空并封口当前活动日志
        withContext(writerDispatcher) {
            localStore.sealActiveIfNotEmpty()
        }

        val currentProfile = buildCurrentDeviceProfile()
        var uploadedCrashes = 0
        var uploadedBatches = 0
        var uploadedSnapshots = 0
        var failedCount = 0
        var latestFailure: String? = null

        // 1. 优先上传崩溃报告
        for (crashFile in localStore.listPendingCrashFiles()) {
            val payload = localStore.readCrashPayload(crashFile)
            if (payload == null) {
                localStore.deleteFile(crashFile)
                continue
            }
            // 用最新设备备注名刷新崩溃头信息（若崩溃时未加载完备注名）
            val enriched = payload.copy(
                device = payload.device.copy(
                    installId = if (payload.device.installId == "pending") currentProfile.installId else payload.device.installId,
                    deviceAlias = payload.device.deviceAlias.ifBlank { currentProfile.deviceAlias },
                    fallbackAccountName = payload.device.fallbackAccountName.ifBlank { currentProfile.fallbackAccountName },
                    displayLabel = DiagnosticLogSanitizer.resolveDeviceDisplayLabel(
                        deviceAlias = payload.device.deviceAlias.ifBlank { currentProfile.deviceAlias },
                        rawAccountName = null,
                        model = payload.device.model,
                        sdkInt = payload.device.sdkInt
                    ).let {
                        if (payload.device.deviceAlias.isBlank() && currentProfile.deviceAlias.isBlank() && currentProfile.fallbackAccountName.isNotBlank()) {
                            currentProfile.fallbackAccountName
                        } else {
                            it
                        }
                    }
                )
            )
            val result = uploader.uploadCrash(enriched)
            if (result.isSuccess) {
                localStore.deleteFile(crashFile)
                uploadedCrashes += 1
            } else {
                failedCount += 1
                latestFailure = formatUploadError(result.exceptionOrNull(), "崩溃上传失败")
                break
            }
        }

        // 2. 上传常规日志分片
        if (failedCount == 0) {
            for (batchFile in localStore.listPendingBatchFiles()) {
                val events = localStore.readBatchEvents(batchFile)
                if (events.isEmpty()) {
                    localStore.deleteFile(batchFile)
                    continue
                }
                val batchId = batchFile.nameWithoutExtension
                val batchPayload = DiagnosticBatchPayload(
                    batchId = batchId,
                    device = currentProfile,
                    events = events
                )
                val result = uploader.uploadBatch(batchPayload)
                if (result.isSuccess) {
                    localStore.deleteFile(batchFile)
                    uploadedBatches += 1
                } else {
                    failedCount += 1
                    latestFailure = formatUploadError(result.exceptionOrNull(), "日志批次上传失败")
                    break
                }
            }
        }

        // 3. 手动上传时附带路由与 UA 调试日志尾部快照
        if (failedCount == 0 && isIncludeSnapshots) {
            val ctx = appContext
            if (ctx != null) {
                val snapshotTargets = listOf(
                    "sign_route" to File(ctx.filesDir, "sign_route_debug.log"),
                    "ua_header" to File(ctx.filesDir, "ua_header_debug.log")
                )
                for ((snapType, file) in snapshotTargets) {
                    if (!file.exists() || file.length() <= 0L) continue
                    val tailText = readFileTailSanitized(file, MAX_SNAPSHOT_BYTES)
                    if (tailText.isBlank()) continue
                    val snapPayload = DiagnosticSnapshotPayload(
                        snapshotId = UUID.randomUUID().toString().replace("-", "").take(12),
                        snapshotType = snapType,
                        ts = System.currentTimeMillis(),
                        device = currentProfile,
                        content = tailText
                    )
                    val result = uploader.uploadSnapshot(snapPayload)
                    if (result.isSuccess) {
                        uploadedSnapshots += 1
                    } else {
                        failedCount += 1
                        latestFailure = formatUploadError(result.exceptionOrNull(), "快照上传失败")
                        break
                    }
                }
            }
        }

        if (failedCount == 0) {
            consecutiveFailures = 0
            nextAllowedUploadAtMs = 0L
            if (uploadedBatches > 0 || uploadedCrashes > 0 || uploadedSnapshots > 0) {
                lastUploadSuccessTs = System.currentTimeMillis()
                lastUploadError = null
            }
        } else {
            consecutiveFailures += 1
            val backoffIndex = (consecutiveFailures - 1).coerceIn(0, backoffScheduleMs.lastIndex)
            nextAllowedUploadAtMs = System.currentTimeMillis() + backoffScheduleMs[backoffIndex]
            lastUploadError = latestFailure
            Log.w(TAG, "Diagnostic upload failed ($consecutiveFailures): $latestFailure")
        }

        refreshQueueStats()
        DiagnosticUploadSummary(
            isConfigured = true,
            isEnabled = isUploadEnabled,
            uploadedBatches = uploadedBatches,
            uploadedCrashes = uploadedCrashes,
            uploadedSnapshots = uploadedSnapshots,
            failedCount = failedCount,
            lastError = latestFailure
        )
    }

    private fun buildCurrentDeviceProfile(): DiagnosticDeviceProfile =
        DiagnosticDeviceInfo.buildDeviceProfile(
            installId = installId,
            deviceAlias = deviceAlias,
            rawAccountName = currentRawAccountName
        )

    private fun readFileTailSanitized(file: File, maxBytes: Int): String = runCatching {
        val rawBytes = file.readBytes()
        val slice = if (rawBytes.size <= maxBytes) {
            rawBytes
        } else {
            rawBytes.copyOfRange(rawBytes.size - maxBytes, rawBytes.size)
        }
        DiagnosticLogSanitizer.sanitizeText(String(slice, Charsets.UTF_8), maxBytes)
    }.getOrDefault("")

    private fun formatTimestamp(tsMs: Long): String = timeFormatter.format(Instant.ofEpochMilli(tsMs))

    private fun formatUploadError(throwable: Throwable?, fallback: String): String {
        if (throwable == null) return fallback
        val message = throwable.message?.trim().orEmpty()
        val isTrustAnchorFailure = message.contains("Trust anchor", ignoreCase = true) ||
            generateSequence(throwable) { it.cause }.any {
                it.javaClass.name == "java.security.cert.CertPathValidatorException"
            }
        if (isTrustAnchorFailure) {
            return "证书校验失败（可能被抓包/VPN中间人拦截）：${message.ifBlank { throwable.javaClass.simpleName }}"
        }
        return message.ifBlank { throwable.javaClass.simpleName }
    }

    private fun formatStacktrace(throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    private fun Map<String, Any?>.toSanitizedJsonMap(): Map<String, JsonElement> {
        if (isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, JsonElement>(size)
        for ((key, value) in this) {
            result[key] = when (value) {
                null -> JsonNull
                is Boolean -> JsonPrimitive(value)
                is Number -> JsonPrimitive(value)
                is JsonElement -> value
                else -> JsonPrimitive(DiagnosticLogSanitizer.sanitizeText(value.toString(), 2048))
            }
        }
        return result
    }
}
