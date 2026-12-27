package io.starsign.app.feature.dorm

import android.content.Context
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.data.dorm.DormAutoSyncCoordinator
import io.starsign.app.data.dorm.DormDiagnosticLog
import io.starsign.app.data.dorm.DormRefreshOutcome
import io.starsign.app.data.dorm.DormRepository
import io.starsign.app.data.dorm.DormRepositoryProvider
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormSuperLink
import io.starsign.app.data.dorm.filterCandidateLocalOtherUsers
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.chaoxingDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * 寝室同步 v2 页面 ViewModel：
 * - 统一调度建寝预导入、SuperLink 邀请/加入、成员推荐导入审批、群主治理与静默自动同步；
 * - 监听应用级 `DormAutoSyncCoordinator.syncEvents`，页面进入/回前台自动刷新无重复请求。
 */
internal class DormViewModel(
    private val dataStore: DataStore<ChaoxingSignFakerDataStore>,
    private val repository: DormRepository,
    private val autoSyncCoordinator: DormAutoSyncCoordinator
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DormUiState(
            isLoading = repository.isServerConfigured,
            serverConfigStatus = repository.serverConfigStatus
        )
    )
    val uiState: StateFlow<DormUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<DormUiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<DormUiEvent> = _events.asSharedFlow()

    private val actionMutex = Mutex()
    private var dismissedClipboardKey: String? = null

    init {
        autoSyncCoordinator.ensureStarted()
        observeLocalDataStore()
        observeAutoSyncEvents()
        refresh(forceFull = true, isInitial = true)
    }

    private fun observeLocalDataStore() {
        viewModelScope.launch {
            dataStore.data.collect { snapshot ->
                val loginPhone = snapshot.loginSession.phoneNumber
                val faces = if (loginPhone.isBlank()) {
                    emptyList()
                } else {
                    snapshot.faceRecognitionConfiguresMap[loginPhone]
                        ?.imagesList
                        .orEmpty()
                        .mapIndexed { idx, img ->
                            val suffix = img.objectId.takeLast(4).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                            DormSelfFaceOption(objectId = img.objectId, label = "人脸 ${idx + 1}$suffix")
                        }
                }
                val dormState = snapshot.dormState
                val roomKey = if (dormState.roomKeyB64.isNotBlank()) {
                    runCatching { io.starsign.app.data.dorm.DormCrypto.decodeRoomKey(dormState.roomKeyB64) }.getOrNull()
                } else {
                    null
                }
                val existingHashes = _uiState.value.remoteState?.accounts
                    .orEmpty()
                    .mapTo(HashSet()) { it.phoneHash.lowercase() }
                val candidates = filterCandidateLocalOtherUsers(
                    snapshot = snapshot,
                    dormId = dormState.dormId,
                    roomKey = roomKey,
                    existingPhoneHashes = existingHashes
                )
                _uiState.update { prev ->
                    prev.copy(
                        localDormState = dormState,
                        hasRoomKey = dormState.roomKeyB64.isNotBlank(),
                        availableSelfFaces = faces,
                        candidateLocalUsers = candidates
                    )
                }
            }
        }
    }

    private fun observeAutoSyncEvents() {
        viewModelScope.launch {
            autoSyncCoordinator.syncEvents.collect { outcome ->
                applyRefreshOutcome(outcome, isSilent = true)
            }
        }
    }

    fun onScreenVisible() {
        if (!repository.isServerConfigured) return
        val currentRemote = _uiState.value.remoteState
        if (currentRemote == null) {
            refresh(forceFull = true, isInitial = true)
        } else {
            autoSyncCoordinator.onDormScreenVisible()
        }
    }

    fun refresh(forceFull: Boolean = true, isInitial: Boolean = false) {
        if (!repository.isServerConfigured) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    serverConfigStatus = repository.serverConfigStatus
                )
            }
            return
        }
        viewModelScope.launch {
            if (!actionMutex.tryLock()) return@launch
            try {
                _uiState.update {
                    it.copy(
                        isLoading = isInitial || it.remoteState == null,
                        isActionBusy = !isInitial && it.remoteState != null,
                        errorMessage = null
                    )
                }
                runCatching {
                    val outcome = repository.refreshAndSync(forceFull = forceFull)
                    autoSyncCoordinator.markPullCompletedNow()
                    applyRefreshOutcome(outcome, isSilent = isInitial)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    DormDiagnosticLog.logActionFailure("刷新寝室状态失败", err)
                    val msg = formatErrorMessage(err, "获取寝室状态失败")
                    _uiState.update {
                        it.copy(isLoading = false, isActionBusy = false, errorMessage = msg)
                    }
                    if (!isInitial) {
                        emitSnackbar(msg, isError = true)
                    }
                }
            } finally {
                actionMutex.unlock()
            }
        }
    }

    /** PENDING 状态下由 DormScreen 生命周期轻频轮询。 */
    suspend fun pollOnce(): Boolean {
        if (!repository.isServerConfigured) return false
        if (!actionMutex.tryLock()) return true
        return try {
            runCatching {
                val outcome = repository.refreshAndSync(forceFull = true)
                autoSyncCoordinator.markPullCompletedNow()
                applyRefreshOutcome(outcome, isSilent = true)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                DormDiagnosticLog.logActionFailure("寝室状态轮询失败", err)
            }.isSuccess
        } finally {
            actionMutex.unlock()
        }
    }

    /** 消费系统 Deep Link / SuperLink 传入的邀请链接。 */
    fun handleIncomingInviteUrl(rawInviteUrl: String) {
        val parsed = DormSuperLink.parseInviteInput(rawInviteUrl)
        if (parsed == null) {
            emitSnackbar("邀请链接格式无效或缺少加密密钥片段", isError = true)
            return
        }
        val currentStatus = _uiState.value.remoteState?.status ?: _uiState.value.localDormState.membershipStatus
        if (currentStatus == DormRules.STATUS_ACTIVE) {
            emitSnackbar("你已在寝室中；如需加入新寝室，请先退出当前寝室", isError = true)
            return
        }
        if (currentStatus == DormRules.STATUS_PENDING) {
            emitSnackbar("你已有待审批的入寝申请，请先等待结果或取消原申请", isError = true)
            return
        }
        previewInvite(parsed)
    }

    fun inspectClipboardText(rawClipboard: String?) {
        val status = _uiState.value.remoteState?.status ?: _uiState.value.localDormState.membershipStatus
        if (status != DormRules.STATUS_NONE && status.isNotBlank()) {
            _uiState.update { it.copy(clipboardInvite = null) }
            return
        }
        val parsed = rawClipboard?.let(DormSuperLink::parseInviteInput)
        if (parsed == null) {
            _uiState.update { it.copy(clipboardInvite = null) }
            return
        }
        val key = "${parsed.dormId}:${parsed.inviteCode}"
        if (key == dismissedClipboardKey) return
        val hint = if (rawClipboard.contains("https://", ignoreCase = true)) {
            "检测到剪贴板中的寝室 SuperLink 邀请"
        } else {
            "检测到剪贴板中的 StarSign 寝室邀请链接"
        }
        _uiState.update {
            it.copy(clipboardInvite = DormClipboardInviteBanner(parsed = parsed, sourceHint = hint))
        }
    }

    fun dismissClipboardInvite() {
        val current = _uiState.value.clipboardInvite ?: return
        dismissedClipboardKey = "${current.parsed.dormId}:${current.parsed.inviteCode}"
        _uiState.update { it.copy(clipboardInvite = null) }
    }

    fun openDialog(dialog: DormDialogState) {
        _uiState.update { it.copy(dialog = dialog) }
    }

    fun dismissDialog() {
        _uiState.update { it.copy(dialog = null) }
    }

    fun openCreateDormDialog() {
        viewModelScope.launch {
            val candidates = runCatching {
                repository.listCandidateOtherUsersForDorm(existingAccounts = emptyList(), dormIdOverride = "")
            }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    candidateLocalUsers = candidates,
                    dialog = DormDialogState.CreateDorm
                )
            }
        }
    }

    fun openLocalRoommatePicker(dormId: String, mode: LocalRoommatePickerMode) {
        viewModelScope.launch {
            val existing = _uiState.value.remoteState?.accounts.orEmpty()
            val candidates = runCatching {
                repository.listCandidateOtherUsersForDorm(existingAccounts = existing, dormIdOverride = dormId)
            }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    candidateLocalUsers = candidates,
                    dialog = DormDialogState.SelectLocalRoommates(dormId = dormId, mode = mode)
                )
            }
        }
    }

    fun createDorm(dormName: String, maxMembers: Int, preImportPhones: List<String>) {
        launchSerializedAction("创建寝室") {
            val outcome = repository.createDormWithPreImports(
                dormName = dormName,
                maxMembers = maxMembers,
                preImportPhones = preImportPhones
            )
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            val preTip = if (preImportPhones.isNotEmpty()) "，已预导入 ${preImportPhones.size} 位室友" else ""
            emitSnackbar("寝室已创建$preTip，可立即生成邀请链接分享给室友")
        }
    }

    fun preImportLocalRoommates(dormId: String, phones: List<String>) {
        launchSerializedAction("预导入本地室友") {
            val res = repository.preImportOtherUsers(dormId, phones)
            dismissDialog()
            applyRefreshOutcome(res.outcome, isSilent = true)
            val msg = buildString {
                append("预导入完成：新增 ${res.primaryCount} 位")
                if (res.updatedCount > 0) append("，刷新 ${res.updatedCount} 位")
                if (res.skippedCount > 0) append("，跳过 ${res.skippedCount} 位")
            }
            emitSnackbar(msg)
        }
    }

    fun nominateLocalRoommates(dormId: String, phones: List<String>) {
        launchSerializedAction("提交推荐室友") {
            val res = repository.nominateOtherUsers(dormId, phones)
            dismissDialog()
            applyRefreshOutcome(res.outcome, isSilent = true)
            val msg = if (res.primaryCount > 0) {
                "已提交 ${res.primaryCount} 位室友给群主审批"
            } else {
                "所选室友已在寝室账号池或待审批列表中"
            }
            emitSnackbar(msg)
        }
    }

    fun decideNomination(dormId: String, accountId: String, isApprove: Boolean) {
        launchSerializedAction(if (isApprove) "同意推荐导入" else "拒绝推荐导入") {
            val outcome = repository.decideNomination(dormId, accountId, isApprove)
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            emitSnackbar(if (isApprove) "已同意导入，成员将自动同步该室友账号" else "已拒绝该推荐导入申请")
        }
    }

    fun deleteUnclaimedAccount(dormId: String, accountId: String) {
        launchSerializedAction("移除托管账号") {
            val outcome = repository.deleteUnclaimedAccount(dormId, accountId)
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            emitSnackbar("已从寝室账号池移除该托管账号")
        }
    }

    fun createInvite(dormId: String, ttlMinutes: Int, maxUses: Int?, requiresApproval: Boolean) {
        launchSerializedAction("生成邀请链接") {
            val created = repository.createInvite(
                dormId = dormId,
                ttlMinutes = ttlMinutes,
                maxUses = maxUses,
                requiresApproval = requiresApproval
            )
            applyRefreshOutcome(created.outcome, isSilent = true)
            _uiState.update { it.copy(dialog = DormDialogState.ShowInviteQr(created)) }
        }
    }

    fun revokeInvite(dormId: String, inviteId: String, shouldDismissDialog: Boolean = false) {
        launchSerializedAction("作废邀请链接") {
            val outcome = repository.revokeInvite(dormId, inviteId)
            if (shouldDismissDialog) dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            emitSnackbar("当前邀请链接已作废")
        }
    }

    fun previewInvite(parsed: DormSuperLink.ParsedDormInvite) {
        launchSerializedAction("校验邀请链接") {
            val preview = repository.previewInvite(parsed)
            _uiState.update {
                it.copy(
                    clipboardInvite = null,
                    dialog = DormDialogState.PreviewInvite(parsed = parsed, preview = preview)
                )
            }
        }
    }

    fun joinByInvite(parsed: DormSuperLink.ParsedDormInvite) {
        launchSerializedAction("加入寝室") {
            val outcome = repository.joinByInvite(parsed)
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            val status = outcome.remoteState?.status
            val msg = when (status) {
                DormRules.STATUS_ACTIVE -> {
                    val synced = outcome.syncReport?.syncedCount ?: 0
                    if (synced > 0) "已加入寝室并自动同步 $synced 位室友账号" else "已成功加入寝室"
                }

                DormRules.STATUS_PENDING -> "已提交入寝申请（加密账号已一并提交），等待群主同意即可自动连通"
                else -> "操作已完成"
            }
            emitSnackbar(msg)
        }
    }

    fun decideJoinRequest(dormId: String, requestId: String, isApprove: Boolean) {
        launchSerializedAction(if (isApprove) "同意入寝申请" else "拒绝入寝申请") {
            val outcome = repository.decideJoinRequest(dormId, requestId, isApprove)
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            emitSnackbar(if (isApprove) "已同意入寝，对方无需重新上线即可自动连通" else "已拒绝该入寝申请")
        }
    }

    fun cancelJoinRequest(requestId: String) {
        launchSerializedAction("取消入寝申请") {
            val outcome = repository.cancelJoinRequest(requestId)
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            emitSnackbar("已取消入寝申请")
        }
    }

    fun updateSettings(dormId: String, dormName: String? = null, maxMembers: Int? = null, isLocked: Boolean? = null) {
        launchSerializedAction("更新寝室设置") {
            val outcome = repository.updateSettings(dormId, dormName, maxMembers, isLocked)
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            emitSnackbar("寝室设置已更新")
        }
    }

    fun transferOwner(dormId: String, targetMemberId: String) {
        launchSerializedAction("转让群主") {
            val outcome = repository.transferOwner(dormId, targetMemberId)
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            emitSnackbar("已转让群主身份")
        }
    }

    fun kickMember(dormId: String, targetMemberId: String) {
        launchSerializedAction("移出成员") {
            val outcome = repository.kickMember(dormId, targetMemberId)
            dismissDialog()
            applyRefreshOutcome(outcome, isSilent = true)
            emitSnackbar("已将该成员移出寝室并吊销访问权限")
        }
    }

    fun leaveDorm(dormId: String) {
        launchSerializedAction("退出寝室") {
            val res = repository.leaveDorm(dormId)
            dismissDialog()
            applyRefreshOutcome(res.outcome, isSilent = true)
            val tip = if (res.removedDormAccountsCount > 0) {
                "已退出寝室，清理 ${res.removedDormAccountsCount} 个寝室导入账号（原手动账号已保留）"
            } else {
                "已退出寝室（原手动添加的室友账号已完整保留）"
            }
            emitSnackbar(tip)
        }
    }

    fun dissolveDorm(dormId: String) {
        launchSerializedAction("解散寝室") {
            val res = repository.dissolveDorm(dormId)
            dismissDialog()
            applyRefreshOutcome(res.outcome, isSilent = true)
            val tip = if (res.removedDormAccountsCount > 0) {
                "寝室已解散，已清理 ${res.removedDormAccountsCount} 个寝室导入账号（原手动账号已保留）"
            } else {
                "寝室已解散（原手动添加的室友账号已完整保留）"
            }
            emitSnackbar(tip)
        }
    }

    fun executeConfirmAction(action: DormPendingConfirmAction) {
        when (action) {
            is DormPendingConfirmAction.KickMember -> kickMember(action.dormId, action.memberId)
            is DormPendingConfirmAction.DeleteUnclaimedAccount -> deleteUnclaimedAccount(action.dormId, action.accountId)
            is DormPendingConfirmAction.RejectJoinRequest -> decideJoinRequest(action.dormId, action.requestId, false)
            is DormPendingConfirmAction.RejectNomination -> decideNomination(action.dormId, action.accountId, false)
            is DormPendingConfirmAction.LeaveDorm -> leaveDorm(action.dormId)
            is DormPendingConfirmAction.DissolveDorm -> dissolveDorm(action.dormId)
            is DormPendingConfirmAction.CancelPendingRequest -> cancelJoinRequest(action.requestId)
        }
    }

    fun updateFacePreference(isAttachFacePhotos: Boolean, selectedFaceObjectIds: List<String>) {
        viewModelScope.launch {
            runCatching {
                repository.updateFacePreference(
                    isAttachFacePhotos = isAttachFacePhotos,
                    selectedFaceObjectIds = selectedFaceObjectIds.take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
                )
            }.onSuccess {
                emitSnackbar("人脸共享偏好已保存，将自动加密同步至寝室")
            }.onFailure { err ->
                if (err is CancellationException) throw err
                DormDiagnosticLog.logActionFailure("保存人脸同步偏好失败", err)
                emitSnackbar(formatErrorMessage(err, "保存人脸同步偏好失败"), isError = true)
            }
        }
    }

    fun notifyInvalidScanQr() {
        emitSnackbar("未识别到有效的 StarSign 寝室邀请链接", isError = true)
    }

    private fun launchSerializedAction(actionName: String, block: suspend () -> Unit) {
        if (!repository.isServerConfigured) {
            emitSnackbar("寝室同步服务未配置", isError = true)
            return
        }
        viewModelScope.launch {
            if (!actionMutex.tryLock()) return@launch
            try {
                _uiState.update { it.copy(isActionBusy = true, errorMessage = null) }
                runCatching {
                    block()
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    DormDiagnosticLog.logActionFailure("${actionName}失败", err)
                    emitSnackbar(formatErrorMessage(err, "${actionName}失败"), isError = true)
                }
            } finally {
                _uiState.update { it.copy(isActionBusy = false, isLoading = false) }
                actionMutex.unlock()
            }
        }
    }

    private fun applyRefreshOutcome(outcome: DormRefreshOutcome, isSilent: Boolean) {
        if (outcome.isNotModified) {
            _uiState.update { prev ->
                prev.copy(
                    isLoading = false,
                    isActionBusy = false,
                    isAccountMismatch = outcome.isAccountMismatch
                )
            }
            return
        }
        val remote = outcome.remoteState
        val anchor = remote?.serverTimeMs?.takeIf { it > 0L }?.let { ts ->
            DormServerClockAnchor(serverTimeMs = ts, elapsedRealtimeMs = SystemClock.elapsedRealtime())
        }
        _uiState.update { prev ->
            prev.copy(
                isLoading = false,
                isActionBusy = false,
                errorMessage = null,
                myMemberId = outcome.myMemberId.ifBlank { prev.myMemberId },
                hasRoomKey = outcome.hasRoomKey,
                isAccountMismatch = outcome.isAccountMismatch,
                remoteState = remote ?: prev.remoteState,
                serverClockAnchor = anchor ?: prev.serverClockAnchor,
                accountSyncStatuses = outcome.accountSyncStatuses,
                lastSyncReport = outcome.syncReport ?: prev.lastSyncReport,
                clipboardInvite = if (remote?.status == DormRules.STATUS_NONE) prev.clipboardInvite else null
            )
        }
        outcome.noticeMessage?.takeIf { it.isNotBlank() }?.let { msg ->
            emitSnackbar(msg)
        }
        if (!isSilent && outcome.syncReport != null) {
            val report = outcome.syncReport
            val msg = buildString {
                append("同步完成")
                if (report.newlyImportedCount > 0) append("，新增 ${report.newlyImportedCount} 位")
                if (report.removedCount > 0) append("，清理 ${report.removedCount} 位")
                if (report.failedAccounts.isNotEmpty()) append("，${report.failedAccounts.size} 位同步异常")
            }
            emitSnackbar(msg, isError = report.failedAccounts.isNotEmpty())
        }
    }

    private fun emitSnackbar(message: String, isError: Boolean = false) {
        _events.tryEmit(DormUiEvent.ShowSnackbar(message = message, isError = isError))
    }

    private fun formatErrorMessage(err: Throwable, fallback: String): String =
        when (err) {
            is ChaoxingPredictableException -> err.message?.takeIf { it.isNotBlank() } ?: fallback
            else -> DormDiagnosticLog.sanitizeDormErrorReason(err).ifBlank { fallback }
        }

    companion object {
        fun factory(applicationContext: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val repo = DormRepositoryProvider.get(applicationContext)
                    val coordinator = DormRepositoryProvider.getAutoSyncCoordinator(applicationContext)
                    return DormViewModel(
                        dataStore = applicationContext.chaoxingDataStore,
                        repository = repo,
                        autoSyncCoordinator = coordinator
                    ) as T
                }
            }
    }
}
