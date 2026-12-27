package io.starsign.app.data.dorm

import androidx.datastore.core.DataStore
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.logging.DiagnosticLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 寝室纯 HTTP 无感自动同步协调器（应用级单例）：
 * 1. 节流静默拉取（配合服务端 `?ifEpoch=` 304 零正文短路）：
 *    - App 回到前台（节流 30 秒）；
 *    - 进入/切回寝室页（节流 5 秒）；
 *    - 打开代签选人组件前（非阻塞异步触发，节流 30 秒）；
 * 2. 本地凭据变更静默自动上报：
 *    - 监听主账号密码、已选人脸与虚拟设备信息变化，仅在 `ACTIVE && !isAccountMismatch` 时防抖 1.5 秒加密上传；
 * 3. 所有后台异常仅写入脱敏 `DormDiagnosticLog`，不弹打扰性 Toast，并严格向上传播 `CancellationException`。
 */
internal interface DormSyncGateway {
    val isServerConfigured: Boolean
    suspend fun syncIfChanged(): DormRefreshOutcome
    suspend fun uploadSelfAccountIfDirty(): Boolean
    suspend fun uploadSelfStatsIfDirty(): DormRefreshOutcome? = null
}

internal class DormAutoSyncCoordinator(
    private val dataStore: DataStore<ChaoxingSignFakerDataStore>,
    private val repository: DormSyncGateway,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val pullMutex = Mutex()
    private val uploadMutex = Mutex()
    private val statsUploadMutex = Mutex()
    private val isObserverStarted = AtomicBoolean(false)
    private val pendingNoticeRef = AtomicReference<String?>(null)

    @Volatile
    private var hasCompletedPull: Boolean = false

    @Volatile
    private var lastPullAtMs: Long = 0L

    private val _syncEvents = MutableSharedFlow<DormRefreshOutcome>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val syncEvents: SharedFlow<DormRefreshOutcome> = _syncEvents.asSharedFlow()

    /** 取出在寝室页尚未创建/不在前台时由后台拉取暂存的一次性通知，防止 recentNotice/退群提示丢失。 */
    fun consumePendingNotice(): String? = pendingNoticeRef.getAndSet(null)

    /** 启动应用级本地凭据变更监听（幂等，多次调用仅启动一次）。 */
    fun ensureStarted() {
        if (!isObserverStarted.compareAndSet(false, true)) return
        scope.launch {
            dataStore.data
                .map(::extractSelfAutoUploadWatchKey)
                .distinctUntilChanged()
                .collectLatest { watchKey ->
                    if (watchKey == null) return@collectLatest
                    delay(UPLOAD_DEBOUNCE_MS)
                    uploadMutex.withLock {
                        if (!repository.isServerConfigured) return@withLock
                        runCatching {
                            val didUpload = repository.uploadSelfAccountIfDirty()
                            if (didUpload) {
                                DormDiagnosticLog.logSync(
                                    message = "检测到本地凭据变更，已完成静默自动上报",
                                    dormId = watchKey.dormId
                                )
                            }
                        }.onFailure { throwable ->
                            if (throwable is CancellationException) throw throwable
                            DormDiagnosticLog.logActionFailure("静默上报本人寝室凭据失败", throwable)
                        }
                    }
                }
        }
        scope.launch {
            dataStore.data
                .map(::extractSelfStatsAutoUploadWatchKey)
                .distinctUntilChanged()
                .collectLatest { statsKey ->
                    if (statsKey == null) return@collectLatest
                    delay(STATS_UPLOAD_DEBOUNCE_MS)
                    statsUploadMutex.withLock {
                        if (!repository.isServerConfigured) return@withLock
                        runCatching {
                            val outcome = repository.uploadSelfStatsIfDirty()
                            if (outcome != null) {
                                DormDiagnosticLog.logSync(
                                    message = "检测到本地签到统计变更，已完成静默上报",
                                    level = DiagnosticLevel.DEBUG,
                                    dormId = statsKey.dormId
                                )
                                _syncEvents.tryEmit(outcome)
                            }
                        }.onFailure { throwable ->
                            if (throwable is CancellationException) throw throwable
                            DormDiagnosticLog.logActionFailure("静默上报本人签到统计失败", throwable)
                        }
                    }
                }
        }
    }

    fun onAppForeground() {
        ensureStarted()
        triggerPull(reason = "app_foreground", minIntervalMs = FOREGROUND_THROTTLE_MS)
    }

    fun onDormScreenVisible() {
        ensureStarted()
        triggerPull(reason = "dorm_screen_visible", minIntervalMs = DORM_SCREEN_THROTTLE_MS)
    }

    fun onOtherUserSelectorOpened() {
        ensureStarted()
        triggerPull(reason = "other_user_selector", minIntervalMs = SELECTOR_THROTTLE_MS)
    }

    /** 记录由用户显式刷新完成的时间，避免紧接着的生命周期回调重复触发拉取。 */
    fun markPullCompletedNow() {
        lastPullAtMs = clockMs()
        hasCompletedPull = true
    }

    fun triggerPull(
        reason: String,
        minIntervalMs: Long = FOREGROUND_THROTTLE_MS,
        isForce: Boolean = false
    ) {
        if (!repository.isServerConfigured) return
        if (!isForce && isWithinThrottleWindow(minIntervalMs)) return
        scope.launch {
            pullMutex.withLock {
                if (!isForce && isWithinThrottleWindow(minIntervalMs)) return@withLock

                val snapshot = runCatching { dataStore.data.first() }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull() ?: return@withLock
                val dorm = snapshot.dormState
                val isEligibleStatus = dorm.membershipStatus == DormRules.STATUS_ACTIVE ||
                    dorm.membershipStatus == DormRules.STATUS_PENDING
                if (!isEligibleStatus || snapshot.loginSession.phoneNumber.isBlank()) {
                    return@withLock
                }

                lastPullAtMs = clockMs()
                hasCompletedPull = true
                runCatching {
                    repository.syncIfChanged()
                }.onSuccess { outcome ->
                    if (!outcome.isNotModified) {
                        DormDiagnosticLog.logSync(
                            message = "后台静默同步检测到状态变化 ($reason)",
                            level = DiagnosticLevel.DEBUG,
                            dormId = outcome.remoteState?.dorm?.dormId.orEmpty()
                        )
                    }
                    // 若此时寝室 ViewModel 尚未订阅 syncEvents，暂存一次性通知，避免被踢/拒审提示永久丢失
                    val notice = outcome.noticeMessage?.takeIf { it.isNotBlank() }
                    if (notice != null && _syncEvents.subscriptionCount.value == 0) {
                        pendingNoticeRef.set(notice)
                    }
                    _syncEvents.tryEmit(outcome)
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    DormDiagnosticLog.logActionFailure("后台静默同步失败 ($reason)", throwable)
                }
            }
        }
    }

    private fun isWithinThrottleWindow(minIntervalMs: Long): Boolean {
        if (!hasCompletedPull) return false
        val elapsed = clockMs() - lastPullAtMs
        return elapsed in 0L until minIntervalMs
    }

    companion object {
        const val FOREGROUND_THROTTLE_MS = 30_000L
        const val DORM_SCREEN_THROTTLE_MS = 5_000L
        const val SELECTOR_THROTTLE_MS = 30_000L
        const val UPLOAD_DEBOUNCE_MS = 1_500L
        const val STATS_UPLOAD_DEBOUNCE_MS = 2_000L
    }
}

internal data class SelfStatsAutoUploadWatchKey(
    val dormId: String,
    val otherUserSign: Int,
    val photoSign: Int,
    val locationSign: Int,
    val qrcodeSign: Int,
    val clickSign: Int,
    val gestureSign: Int,
    val passwordSign: Int
)

/** 从 DataStore 快照提取需要触发签到统计静默上报的变更键；非 ACTIVE 或账号错配时返回 null。 */
internal fun extractSelfStatsAutoUploadWatchKey(snapshot: ChaoxingSignFakerDataStore): SelfStatsAutoUploadWatchKey? {
    val dorm = snapshot.dormState
    val login = snapshot.loginSession
    if (dorm.membershipStatus != DormRules.STATUS_ACTIVE ||
        dorm.dormId.isBlank() ||
        dorm.memberId.isBlank() ||
        dorm.authSecret.isBlank()
    ) {
        return null
    }
    if (isMainAccountMismatched(dorm.ownerPhoneNumber, login.phoneNumber)) {
        return null
    }
    val analysis = snapshot.analysis
    return SelfStatsAutoUploadWatchKey(
        dormId = dorm.dormId,
        otherUserSign = analysis.otherUserSign,
        photoSign = analysis.photoSign,
        locationSign = analysis.locationSign,
        qrcodeSign = analysis.qrcodeSign,
        clickSign = analysis.clickSign,
        gestureSign = analysis.gestureSign,
        passwordSign = analysis.passwordSign
    )
}

internal data class SelfAutoUploadWatchKey(
    val dormId: String,
    val phoneNumber: String,
    val password: String,
    val displayName: String,
    val isAttachFacePhotos: Boolean,
    val isFacePreferenceInitialized: Boolean,
    val selectedFaceObjectIds: List<String>,
    val availableFaceObjectIds: List<String>,
    val deviceCode: String,
    val uniqueId: String
)

/** 从 DataStore 快照提取需要触发静默上报的变更键；非 ACTIVE 或账号错配时返回 null。 */
internal fun extractSelfAutoUploadWatchKey(snapshot: ChaoxingSignFakerDataStore): SelfAutoUploadWatchKey? {
    val dorm = snapshot.dormState
    val login = snapshot.loginSession
    if (dorm.membershipStatus != DormRules.STATUS_ACTIVE ||
        dorm.dormId.isBlank() ||
        dorm.roomKeyB64.isBlank() ||
        login.phoneNumber.isBlank() ||
        login.password.isBlank()
    ) {
        return null
    }
    if (isMainAccountMismatched(dorm.ownerPhoneNumber, login.phoneNumber)) {
        return null
    }
    val phone = login.phoneNumber.trim()
    val availableFaces = snapshot.faceRecognitionConfiguresMap[phone]
        ?.imagesList
        .orEmpty()
        .map { it.objectId }
    return SelfAutoUploadWatchKey(
        dormId = dorm.dormId,
        phoneNumber = phone,
        password = login.password,
        displayName = login.name,
        isAttachFacePhotos = dorm.isAttachFacePhotos,
        isFacePreferenceInitialized = dorm.isFacePreferenceInitialized,
        selectedFaceObjectIds = dorm.selectedFaceObjectIdsList,
        availableFaceObjectIds = availableFaces,
        deviceCode = login.deviceCode,
        uniqueId = login.uniqueId
    )
}
