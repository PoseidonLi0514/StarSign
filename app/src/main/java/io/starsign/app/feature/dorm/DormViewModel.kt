package io.starsign.app.feature.dorm

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.data.dorm.DormApiException
import io.starsign.app.data.dorm.DormDiagnosticLog
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormPendingJoinRequestDto
import io.starsign.app.data.dorm.DormPendingKickProposalDto
import io.starsign.app.data.dorm.DormRefreshOutcome
import io.starsign.app.data.dorm.DormRepository
import io.starsign.app.data.dorm.DormRepositoryProvider
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.getThisOrCauseNetworkExceptionMessage
import io.starsign.app.utilities.logUnexpectedError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

private data class DormAccountAndFaceProjection(
    val loginPhone: String,
    val loginPassword: String,
    val facePhotos: List<ChaoxingFaceRecognitionImage>,
    val isInitialized: Boolean,
    val isAttachFacePhotos: Boolean,
    val selectedFaceIds: List<String>
)

/**
 * 寝室页面状态与业务调度 ViewModel：
 * - 绑定 DormGraphDestination 作用域，切换或重按底部 Tab 均不销毁状态、不闪现落地页、不中断退寝清理；
 * - 用户写操作使用 actionMutex 串行化，后台轮询独立调度且不阻塞用户点击，配合 pollGeneration 丢弃过期轮询响应；
 * - 使用缓冲 Channel 派发一次性脱敏提示事件，避免切 Tab / 旋转丢事件与异常文案泄露 IP/端口；
 * - 维护服务端单调时钟偏移锚点，抵御本机时间偏差。
 */
internal class DormViewModel(
    private val appContext: Context,
    private val repository: DormRepository
) : ViewModel() {

    private val actionMutex = Mutex()
    private val facePreferenceMutex = Mutex()
    private val pollGeneration = AtomicLong(0L)

    @Volatile
    private var activePollJob: Job? = null

    private val _uiState = MutableStateFlow(
        DormUiState(
            serverConfigStatus = repository.serverConfigStatus,
            isServerConfigured = repository.isServerConfigured,
            isLoading = repository.isServerConfigured
        )
    )
    val uiState: StateFlow<DormUiState> = _uiState.asStateFlow()

    private val _events = Channel<DormUiEvent>(capacity = Channel.BUFFERED)
    val events: Flow<DormUiEvent> = _events.receiveAsFlow()

    init {
        observeAccountAndFacePreferences()
        loadInitialState()
    }

    private fun observeAccountAndFacePreferences() {
        viewModelScope.launch {
            var lastObservedPhone: String? = null
            var lastObservedPassword: String? = null
            var lastObservedFaceIds: List<String>? = null

            appContext.chaoxingDataStore.data
                .map { ds ->
                    val phone = ds.loginSession.phoneNumber
                    val faces = ds.faceRecognitionConfiguresMap[phone]
                        ?.imagesList
                        .orEmpty()
                        .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
                    DormAccountAndFaceProjection(
                        loginPhone = phone,
                        loginPassword = ds.loginSession.password,
                        facePhotos = faces,
                        isInitialized = ds.dormState.isFacePreferenceInitialized,
                        isAttachFacePhotos = ds.dormState.isAttachFacePhotos,
                        selectedFaceIds = ds.dormState.selectedFaceObjectIdsList
                    )
                }
                .distinctUntilChanged()
                .collect { projection ->
                    val availableIds = projection.facePhotos.map { it.objectId }.toSet()
                    val (resolvedAttach, resolvedSelected) = if (projection.isInitialized) {
                        val validSelected = projection.selectedFaceIds.filter { it in availableIds }
                        (projection.isAttachFacePhotos && validSelected.isNotEmpty()) to validSelected.toSet()
                    } else {
                        projection.facePhotos.isNotEmpty() to availableIds
                    }
                    _uiState.update { state ->
                        state.copy(
                            facePhotos = projection.facePhotos,
                            isAttachFacePhotos = resolvedAttach,
                            selectedFaceIds = resolvedSelected
                        )
                    }

                    val currentFaceIds = projection.facePhotos.map { it.objectId }
                    val isPhoneChanged = lastObservedPhone != null && lastObservedPhone != projection.loginPhone
                    val isAccountCredentialOrFaceChanged = lastObservedPhone != null && (
                        lastObservedPassword != projection.loginPassword ||
                            lastObservedFaceIds != currentFaceIds
                        )
                    lastObservedPhone = projection.loginPhone
                    lastObservedPassword = projection.loginPassword
                    lastObservedFaceIds = currentFaceIds

                    if (isPhoneChanged && repository.isServerConfigured) {
                        // 登出或切换主账号后自动刷新，避免恢复后台栈时显示旧账号的失配/脏标状态
                        refreshQuietlyOnAccountChange()
                    } else if (isAccountCredentialOrFaceChanged &&
                        _uiState.value.remoteState?.status == DormRules.STATUS_ACTIVE
                    ) {
                        runCatching { repository.computeLocalProfileDirty() }
                            .onSuccess { isDirty ->
                                _uiState.update { it.copy(isLocalProfileDirty = isDirty) }
                            }
                            .onFailure { err ->
                                if (err is CancellationException) throw err
                            }
                    }
                }
        }
    }

    private fun refreshQuietlyOnAccountChange() {
        viewModelScope.launch {
            runCatching { repository.ensureLocalIdentity() }
                .onFailure { err -> if (err is CancellationException) throw err }
            if (!actionMutex.tryLock()) return@launch
            cancelInFlightPollAndAdvanceGeneration()
            try {
                runCatching { repository.refreshAndSync() }
                    .onSuccess { outcome -> applyOutcomeLocked(outcome) }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        syncServerConfigStatus()
                    }
            } finally {
                actionMutex.unlock()
            }
        }
    }

    private fun loadInitialState() {
        viewModelScope.launch {
            val identityResult = runCatching { repository.ensureLocalIdentity() }
            identityResult.exceptionOrNull()?.let { throwable ->
                if (throwable is CancellationException) throw throwable
                throwable.logUnexpectedError()
            }
            identityResult.getOrNull()?.let { identity ->
                _uiState.update { it.copy(myMemberId = identity.memberId) }
            }

            if (!repository.isServerConfigured) {
                DormDiagnosticLog.logConfigIssue(
                    repository.serverConfigStatus,
                    "进入寝室页时服务端未就绪"
                )
                _uiState.update {
                    it.copy(
                        serverConfigStatus = repository.serverConfigStatus,
                        isServerConfigured = false,
                        isLoading = false
                    )
                }
                return@launch
            }

            actionMutex.withLock {
                cancelInFlightPollAndAdvanceGeneration()
                _uiState.update { it.copy(isLoading = true, lastErrorMessage = null) }
                try {
                    runCatching { repository.refreshAndSync() }
                        .onSuccess { outcome -> applyOutcomeLocked(outcome) }
                        .onFailure { err ->
                            if (err is CancellationException) throw err
                            DormDiagnosticLog.logActionFailure("初始化寝室状态失败", err)
                            if (err !is ChaoxingPredictableException && err.getThisOrCauseNetworkExceptionMessage() == null) {
                                err.logUnexpectedError()
                            }
                            _uiState.update {
                                it.copy(
                                    serverConfigStatus = repository.serverConfigStatus,
                                    isServerConfigured = repository.isServerConfigured,
                                    isLoading = false,
                                    lastErrorMessage = err.toDormDisplayMessage("连接寝室同步服务失败")
                                )
                            }
                        }
                } finally {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    /**
     * 供前台生命周期轮询调用，返回本次轮询是否成功（用于指数退避计算）：
     * - 不再占用 actionMutex，彻底消除轮询网络阻塞期间吞掉用户按钮点击的问题；
     * - 实际拉取跑在 viewModelScope 上，任何用户写操作会立即递增 pollGeneration 并取消在途轮询。
     */
    suspend fun pollOnce(): Boolean {
        if (!repository.isServerConfigured) {
            syncServerConfigStatus()
            return false
        }
        val state = _uiState.value
        if (state.dialog != null || state.isActionBusy || state.isLoading || actionMutex.isLocked) {
            return true
        }
        val existingPoll = activePollJob
        if (existingPoll != null && existingPoll.isActive) {
            return true
        }

        val startGen = pollGeneration.get()
        val deferred = viewModelScope.async {
            val result = runCatching { repository.refreshAndSync() }
            val failure = result.exceptionOrNull()
            if (failure != null) {
                if (failure is CancellationException) throw failure
                syncServerConfigStatus()
                return@async false
            }
            val outcome = result.getOrNull() ?: return@async false
            if (pollGeneration.get() == startGen && !actionMutex.isLocked && _uiState.value.dialog == null) {
                applyOutcomeLocked(outcome)
            }
            true
        }
        activePollJob = deferred
        return try {
            runCatching { deferred.await() }.fold(
                onSuccess = { it },
                onFailure = { throwable ->
                    if (throwable is CancellationException) {
                        // 若是用户写操作取消了 deferred，返回 true 不触发退避；若是调用方退出生命周期则继续传播取消
                        if (pollGeneration.get() != startGen) true else throw throwable
                    } else {
                        false
                    }
                }
            )
        } finally {
            if (activePollJob === deferred) {
                activePollJob = null
            }
        }
    }

    private fun cancelInFlightPollAndAdvanceGeneration() {
        pollGeneration.incrementAndGet()
        activePollJob?.cancel()
        activePollJob = null
    }

    private fun syncServerConfigStatus() {
        _uiState.update {
            it.copy(
                serverConfigStatus = repository.serverConfigStatus,
                isServerConfigured = repository.isServerConfigured
            )
        }
    }

    private fun reportActionFailure(err: Throwable, prefixTitle: String) {
        DormDiagnosticLog.logActionFailure(prefixTitle, err)
        if (err !is ChaoxingPredictableException && err.getThisOrCauseNetworkExceptionMessage() == null) {
            err.logUnexpectedError()
        }
        _events.trySend(DormUiEvent.ShowSnackbar(err.toDormDisplayMessage(prefixTitle), isError = true))
    }

    fun openDialog(dialog: DormDialogState) {
        _uiState.update { it.copy(dialog = dialog) }
    }

    fun dismissDialog() {
        _uiState.update { it.copy(dialog = null) }
    }

    fun emitSnackbar(message: String, isError: Boolean = false) {
        _events.trySend(DormUiEvent.ShowSnackbar(message, isError))
    }

    fun onAttachFaceChange(isChecked: Boolean) {
        if (_uiState.value.isAccountMismatch) return
        val allIds = _uiState.value.facePhotos.map { it.objectId }
        val (nextAttach, nextSelected) = resolveNextFaceSelection(
            isCurrentAttach = _uiState.value.isAttachFacePhotos,
            currentSelectedIds = _uiState.value.selectedFaceIds,
            allFaceIds = allIds,
            isMasterAttachTarget = isChecked
        )
        persistFacePreference(nextAttach, nextSelected)
    }

    fun onToggleFaceId(faceId: String) {
        if (_uiState.value.isAccountMismatch) return
        val allIds = _uiState.value.facePhotos.map { it.objectId }
        val (nextAttach, nextSelected) = resolveNextFaceSelection(
            isCurrentAttach = _uiState.value.isAttachFacePhotos,
            currentSelectedIds = _uiState.value.selectedFaceIds,
            allFaceIds = allIds,
            toggledFaceId = faceId
        )
        persistFacePreference(nextAttach, nextSelected)
    }

    private fun persistFacePreference(isAttach: Boolean, selected: List<String>) {
        val previousAttach = _uiState.value.isAttachFacePhotos
        val previousSelected = _uiState.value.selectedFaceIds
        _uiState.update {
            it.copy(
                isAttachFacePhotos = isAttach,
                selectedFaceIds = selected.toSet()
            )
        }
        viewModelScope.launch {
            facePreferenceMutex.withLock {
                runCatching {
                    repository.updateFacePreference(isAttach, selected)
                    val isDirty = repository.computeLocalProfileDirty()
                    _uiState.update { it.copy(isLocalProfileDirty = isDirty) }
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    throwable.logUnexpectedError()
                    _uiState.update {
                        it.copy(
                            isAttachFacePhotos = previousAttach,
                            selectedFaceIds = previousSelected
                        )
                    }
                    _events.trySend(DormUiEvent.ShowSnackbar("保存人脸共享偏好失败，请重试", isError = true))
                }
            }
        }
    }

    fun refreshManual(successToast: String? = "已完成寝室状态与账号池同步", errorTitle: String = "刷新寝室同步失败") {
        launchSerializedAction(errorTitle = errorTitle, successToastProvider = { successToast }) {
            repository.refreshAndSync()
        }
    }

    fun createLobby(dormName: String, maxMembers: Int, ttlMinutes: Int) {
        launchSerializedAction(
            errorTitle = "创建建寝大厅失败",
            shouldDismissDialogOnSuccess = true
        ) {
            repository.createLobby(dormName, maxMembers, ttlMinutes)
        }
    }

    fun joinLobby(code: String) {
        launchSerializedAction(
            errorTitle = "进入建寝大厅失败",
            shouldDismissDialogOnSuccess = true
        ) {
            repository.joinLobby(code)
        }
    }

    fun kickLobbyMember(dormId: String, member: DormMemberDto) {
        launchSerializedAction(
            errorTitle = "移除成员失败",
            successToastProvider = { "已将 ${member.displayName} 移出大厅" }
        ) {
            repository.kickLobbyMember(dormId, member.memberId)
        }
    }

    fun leaveOrCancelLobby(dormId: String, isOwner: Boolean) {
        launchSerializedAction(
            errorTitle = if (isOwner) "取消建寝失败" else "退出大厅失败",
            // 若与房主封口并发返回 ACTIVE，不再误弹“已退出大厅”
            successToastProvider = { outcome ->
                if (outcome.remoteState.status == DormRules.STATUS_NONE) {
                    if (isOwner) "已取消本次建寝大厅" else "已退出面对面建寝大厅"
                } else {
                    null
                }
            },
            shouldDismissDialogOnSuccess = true
        ) {
            repository.leaveOrCancelLobby(dormId)
        }
    }

    fun sealLobby(dormId: String, expectedMembers: List<DormMemberDto>) {
        val state = _uiState.value
        launchSerializedAction(
            errorTitle = "确认建寝失败",
            successToastProvider = { "建寝成功，已启用端到端加密账号池" }
        ) {
            repository.sealLobby(
                dormId = dormId,
                expectedMembers = expectedMembers,
                isAttachFacePhotos = state.isAttachFacePhotos,
                selectedFaceObjectIds = state.selectedFaceIds.toList()
            )
        }
    }

    fun previewInviteFromParsed(dormId: String, inviteToken: String) {
        if (!actionMutex.tryLock()) return
        cancelInFlightPollAndAdvanceGeneration()
        _uiState.update { it.copy(isActionBusy = true, lastErrorMessage = null) }
        viewModelScope.launch {
            try {
                runCatching { repository.previewInvite(dormId, inviteToken) }
                    .onSuccess { preview ->
                        _uiState.update {
                            it.copy(
                                isActionBusy = false,
                                dialog = DormDialogState.PreviewInvite(dormId, inviteToken, preview)
                            )
                        }
                    }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        syncServerConfigStatus()
                        reportActionFailure(err, "解析寝室邀请失败")
                    }
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
                actionMutex.unlock()
            }
        }
    }

    fun applyInvite(dormId: String, inviteToken: String) {
        val state = _uiState.value
        launchSerializedAction(
            errorTitle = "提交入寝申请失败",
            successToastProvider = { "已提交入寝申请，请提醒室友打开寝室页同意" },
            shouldDismissDialogOnSuccess = true
        ) {
            repository.applyInvite(
                dormId = dormId,
                inviteToken = inviteToken,
                isAttachFacePhotos = state.isAttachFacePhotos,
                selectedFaceObjectIds = state.selectedFaceIds.toList()
            )
        }
    }

    fun cancelJoinRequest(requestId: String) {
        launchSerializedAction(
            errorTitle = "撤回申请失败",
            successToastProvider = { "已撤回入寝申请" }
        ) {
            repository.cancelJoinRequest(requestId)
        }
    }

    fun createInvite(dormId: String, ttlMinutes: Int) {
        if (!actionMutex.tryLock()) return
        cancelInFlightPollAndAdvanceGeneration()
        _uiState.update { it.copy(isActionBusy = true, lastErrorMessage = null) }
        viewModelScope.launch {
            try {
                runCatching { repository.createInvite(dormId, ttlMinutes) }
                    .onSuccess { invite ->
                        // 乐观回填当前有效邀请并立即解锁弹窗按钮，不让二维码分享/复制卡在整轮室友同步上
                        _uiState.update { current ->
                            val patchedRemote = current.remoteState?.let { remote ->
                                val patchedDorm = remote.dorm?.takeIf { it.dormId == dormId }?.copy(
                                    activeInvite = invite
                                )
                                if (patchedDorm != null) remote.copy(dorm = patchedDorm) else remote
                            }
                            current.copy(
                                remoteState = patchedRemote,
                                dialog = DormDialogState.ShowInviteQr(invite)
                            )
                        }
                    }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        syncServerConfigStatus()
                        reportActionFailure(err, "生成邀请二维码失败")
                        refreshOnConflictIfNeededLocked(err)
                    }
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
                actionMutex.unlock()
            }
        }
    }

    fun revokeInvites(dormId: String, shouldDismissDialog: Boolean = false) {
        launchSerializedAction(
            errorTitle = "关闭邀请码失败",
            successToastProvider = { "已作废当前临时邀请二维码" },
            shouldDismissDialogOnSuccess = shouldDismissDialog
        ) {
            repository.revokeInvites(dormId)
        }
    }

    fun voteJoinRequest(
        dormId: String,
        request: DormPendingJoinRequestDto,
        isApprove: Boolean,
        shouldDismissDialog: Boolean = false
    ) {
        launchSerializedAction(
            errorTitle = if (isApprove) "提交同意失败" else "拦截申请失败",
            successToastProvider = {
                if (isApprove) "已同意 ${request.displayName} 加入寝室" else "已拦截 ${request.displayName} 的入寝申请"
            },
            shouldDismissDialogOnSuccess = shouldDismissDialog
        ) {
            repository.voteJoinRequest(dormId, request, isApprove)
        }
    }

    fun voteKickProposal(dormId: String, proposal: DormPendingKickProposalDto, isApprove: Boolean) {
        launchSerializedAction(
            errorTitle = "提交移出投票失败",
            successToastProvider = { if (isApprove) "已投赞成移出票" else "已投反对票" }
        ) {
            repository.voteKickProposal(dormId, proposal.proposalId, isApprove)
        }
    }

    fun syncMyUpdatedAccount() {
        val state = _uiState.value
        launchSerializedAction(
            errorTitle = "同步我的最新信息失败",
            successToastProvider = { "已将你的最新账号信息加密同步给寝室" }
        ) {
            repository.syncMyUpdatedAccount(
                isAttachFacePhotos = state.isAttachFacePhotos,
                selectedFaceObjectIds = state.selectedFaceIds.toList()
            )
        }
    }

    fun toggleLock(dormId: String, isTargetLocked: Boolean) {
        launchSerializedAction(
            errorTitle = "修改锁定状态失败",
            successToastProvider = { if (isTargetLocked) "寝室已锁定" else "寝室已解锁招新" }
        ) {
            repository.updateDormSettings(dormId, isLocked = isTargetLocked)
        }
    }

    fun updateMaxMembers(dormId: String, newMax: Int) {
        launchSerializedAction(
            errorTitle = "修改人数上限失败",
            successToastProvider = { "已调整寝室人数上限为 $newMax 人" },
            shouldDismissDialogOnSuccess = true
        ) {
            repository.updateDormSettings(dormId, maxMembers = newMax)
        }
    }

    fun createKickProposal(dormId: String, targetMemberId: String, reason: String) {
        launchSerializedAction(
            errorTitle = "发起移出投票失败",
            successToastProvider = { "已发起移出投票，等待超过半数室友表决" },
            shouldDismissDialogOnSuccess = true
        ) {
            repository.createKickProposal(dormId, targetMemberId, reason)
        }
    }

    fun leaveDorm(dormId: String) {
        if (!actionMutex.tryLock()) return
        cancelInFlightPollAndAdvanceGeneration()
        _uiState.update { it.copy(isActionBusy = true, lastErrorMessage = null) }
        viewModelScope.launch {
            try {
                runCatching { repository.leaveDorm(dormId) }
                    .onSuccess { (outcome, removedCount) ->
                        _uiState.update {
                            it.copy(dialog = DormDialogState.PostLeaveSecurityTip(removedCount))
                        }
                        applyOutcomeLocked(outcome)
                    }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        syncServerConfigStatus()
                        reportActionFailure(err, "退出寝室失败")
                        refreshOnConflictIfNeededLocked(err)
                    }
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
                actionMutex.unlock()
            }
        }
    }

    private fun launchSerializedAction(
        errorTitle: String,
        successToastProvider: ((DormRefreshOutcome) -> String?)? = null,
        shouldDismissDialogOnSuccess: Boolean = false,
        action: suspend () -> DormRefreshOutcome
    ) {
        if (!actionMutex.tryLock()) return
        cancelInFlightPollAndAdvanceGeneration()
        _uiState.update { it.copy(isActionBusy = true, lastErrorMessage = null) }
        viewModelScope.launch {
            try {
                runCatching { action() }
                    .onSuccess { outcome ->
                        if (shouldDismissDialogOnSuccess) {
                            _uiState.update { it.copy(dialog = null) }
                        }
                        applyOutcomeLocked(outcome, successToastProvider?.invoke(outcome))
                    }
                    .onFailure { failure ->
                        if (failure is CancellationException) throw failure
                        reportActionFailure(failure, errorTitle)
                        _uiState.update {
                            it.copy(
                                serverConfigStatus = repository.serverConfigStatus,
                                isServerConfigured = repository.isServerConfigured,
                                lastErrorMessage = failure.toDormDisplayMessage(errorTitle)
                            )
                        }
                        refreshOnConflictIfNeededLocked(failure)
                    }
            } finally {
                _uiState.update { it.copy(isActionBusy = false, isLoading = false) }
                actionMutex.unlock()
            }
        }
    }

    private suspend fun refreshOnConflictIfNeededLocked(failure: Throwable) {
        val isConflict = failure is DormApiException && failure.errorCode in DormRules.CONFLICT_AUTO_REFRESH_ERRORS
        if (!isConflict) return
        runCatching { repository.refreshAndSync() }
            .onSuccess { outcome -> applyOutcomeLocked(outcome) }
            .onFailure { err ->
                if (err is CancellationException) throw err
            }
    }

    private fun applyOutcomeLocked(outcome: DormRefreshOutcome, fallbackToast: String? = null) {
        val serverTimeAnchor = outcome.remoteState.serverTimeMs
            .takeIf { it > 0L }
            ?.let { serverMs ->
                DormServerTimeAnchor(
                    serverTimeMs = serverMs,
                    elapsedRealtimeMs = SystemClock.elapsedRealtime()
                )
            }
        _uiState.update { current ->
            val reconciledDialog = current.dialog?.takeIf { it.isValidFor(outcome.remoteState) }
            current.copy(
                serverConfigStatus = repository.serverConfigStatus,
                isServerConfigured = repository.isServerConfigured,
                isLoading = false,
                myMemberId = outcome.myMemberId.ifBlank { current.myMemberId },
                remoteState = outcome.remoteState,
                hasRoomKey = outcome.hasRoomKey,
                needsKeyRotation = outcome.needsKeyRotation,
                syncReport = outcome.syncReport,
                isLocalProfileDirty = outcome.isLocalProfileDirty,
                isAccountMismatch = outcome.isAccountMismatch,
                memberSyncStatuses = outcome.memberSyncStatuses,
                lastErrorMessage = null,
                dialog = reconciledDialog,
                serverTimeAnchor = serverTimeAnchor ?: current.serverTimeAnchor
            )
        }
        val banner = resolveDormNoticeBanner(outcome, fallbackToast)
        if (!banner.isNullOrBlank()) {
            _events.trySend(DormUiEvent.ShowSnackbar(banner))
        }
    }

    companion object {
        fun factory(appContext: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return DormViewModel(
                        appContext = appContext.applicationContext,
                        repository = DormRepositoryProvider.get(appContext.applicationContext)
                    ) as T
                }
            }
    }
}
