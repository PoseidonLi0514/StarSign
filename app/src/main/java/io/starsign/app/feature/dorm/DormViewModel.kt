package io.starsign.app.feature.dorm

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.data.dorm.DormApiException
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

private data class DormFacePreferenceProjection(
    val facePhotos: List<ChaoxingFaceRecognitionImage>,
    val isInitialized: Boolean,
    val isAttachFacePhotos: Boolean,
    val selectedFaceIds: List<String>
)

/**
 * 寝室页面状态与业务调度 ViewModel：
 * - 绑定导航返回栈作用域，切换底部 Tab 不销毁状态、不闪现落地页、不中断退寝清理；
 * - 使用 Mutex 串行化全部写操作与轮询，并配合轮询代际版本号丢弃过期轮询响应；
 * - 维护服务端单调时钟偏移锚点，抵御本机时间偏差。
 */
internal class DormViewModel(
    private val appContext: Context,
    private val repository: DormRepository
) : ViewModel() {

    private val actionMutex = Mutex()
    private val pollGeneration = AtomicLong(0L)

    private val _uiState = MutableStateFlow(
        DormUiState(
            serverConfigStatus = repository.serverConfigStatus,
            isServerConfigured = repository.isServerConfigured
        )
    )
    val uiState: StateFlow<DormUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<DormUiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<DormUiEvent> = _events.asSharedFlow()

    init {
        observeFacePreferences()
        loadInitialState()
    }

    private fun observeFacePreferences() {
        viewModelScope.launch {
            appContext.chaoxingDataStore.data
                .map { ds ->
                    val phone = ds.loginSession.phoneNumber
                    val faces = ds.faceRecognitionConfiguresMap[phone]
                        ?.imagesList
                        .orEmpty()
                        .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
                    DormFacePreferenceProjection(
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
                _uiState.update {
                    it.copy(
                        serverConfigStatus = repository.serverConfigStatus,
                        isServerConfigured = false
                    )
                }
                return@launch
            }

            actionMutex.withLock {
                pollGeneration.incrementAndGet()
                _uiState.update { it.copy(isLoading = true, lastErrorMessage = null) }
                try {
                    runCatching { repository.refreshAndSync() }
                        .onSuccess { outcome -> applyOutcomeLocked(outcome) }
                        .onFailure { err ->
                            if (err is CancellationException) throw err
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

    /** 供前台生命周期轮询调用，返回本次轮询是否成功（用于指数退避计算）。 */
    suspend fun pollOnce(): Boolean {
        if (!repository.isServerConfigured) return false
        if (_uiState.value.dialog != null) return true
        if (!actionMutex.tryLock()) return true
        val startGen = pollGeneration.get()
        return try {
            if (_uiState.value.dialog != null) return true
            val result = runCatching { repository.refreshAndSync() }
            result.exceptionOrNull()?.let { throwable ->
                if (throwable is CancellationException) throw throwable
                return false
            }
            val outcome = result.getOrNull() ?: return false
            if (pollGeneration.get() == startGen) {
                applyOutcomeLocked(outcome)
            }
            true
        } finally {
            actionMutex.unlock()
        }
    }

    fun openDialog(dialog: DormDialogState) {
        _uiState.update { it.copy(dialog = dialog) }
    }

    fun dismissDialog() {
        _uiState.update { it.copy(dialog = null) }
    }

    fun emitSnackbar(message: String, isError: Boolean = false) {
        _events.tryEmit(DormUiEvent.ShowSnackbar(message, isError))
    }

    fun onAttachFaceChange(isChecked: Boolean) {
        if (_uiState.value.isAccountMismatch) return
        val allIds = _uiState.value.facePhotos.map { it.objectId }
        val (nextAttach, nextSelected) = resolveNextFaceSelection(
            isCurrentAttach = _uiState.value.isAttachFacePhotos,
            currentSelectedIds = _uiState.value.selectedFaceIds,
            allFaceIds = allIds,
            masterAttachTarget = isChecked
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
        _uiState.update {
            it.copy(
                isAttachFacePhotos = isAttach,
                selectedFaceIds = selected.toSet()
            )
        }
        viewModelScope.launch {
            runCatching {
                repository.updateFacePreference(isAttach, selected)
                val isDirty = repository.computeLocalProfileDirty()
                _uiState.update { it.copy(isLocalProfileDirty = isDirty) }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }
        }
    }

    fun refreshManual(successToast: String? = "已完成寝室状态与账号池同步", errorTitle: String = "刷新寝室同步失败") {
        launchSerializedAction(errorTitle = errorTitle, successToast = successToast) {
            repository.refreshAndSync()
        }
    }

    fun createLobby(dormName: String, maxMembers: Int, ttlMinutes: Int) {
        launchSerializedAction(
            errorTitle = "创建建寝大厅失败",
            dismissDialogOnSuccess = true
        ) {
            repository.createLobby(dormName, maxMembers, ttlMinutes)
        }
    }

    fun joinLobby(code: String) {
        launchSerializedAction(
            errorTitle = "进入建寝大厅失败",
            dismissDialogOnSuccess = true
        ) {
            repository.joinLobby(code)
        }
    }

    fun kickLobbyMember(dormId: String, member: DormMemberDto) {
        launchSerializedAction(
            errorTitle = "移除成员失败",
            successToast = "已将 ${member.displayName} 移出大厅"
        ) {
            repository.kickLobbyMember(dormId, member.memberId)
        }
    }

    fun leaveOrCancelLobby(dormId: String, isOwner: Boolean) {
        launchSerializedAction(
            errorTitle = if (isOwner) "取消建寝失败" else "退出大厅失败",
            successToast = if (isOwner) "已取消本次建寝大厅" else "已退出面对面建寝大厅",
            dismissDialogOnSuccess = true
        ) {
            repository.leaveOrCancelLobby(dormId)
        }
    }

    fun sealLobby(dormId: String, expectedMembers: List<DormMemberDto>) {
        val state = _uiState.value
        launchSerializedAction(
            errorTitle = "确认建寝失败",
            successToast = "建寝成功，已启用端到端加密账号池"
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
        pollGeneration.incrementAndGet()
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
                        _events.tryEmit(DormUiEvent.ReportError(err, "解析寝室邀请失败"))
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
            successToast = "已提交入寝申请，请提醒室友打开寝室页同意",
            dismissDialogOnSuccess = true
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
            successToast = "已撤回入寝申请"
        ) {
            repository.cancelJoinRequest(requestId)
        }
    }

    fun createInvite(dormId: String, ttlMinutes: Int) {
        if (!actionMutex.tryLock()) return
        pollGeneration.incrementAndGet()
        _uiState.update { it.copy(isActionBusy = true, lastErrorMessage = null) }
        viewModelScope.launch {
            try {
                runCatching { repository.createInvite(dormId, ttlMinutes) }
                    .onSuccess { invite ->
                        _uiState.update {
                            it.copy(dialog = DormDialogState.ShowInviteQr(invite))
                        }
                        runCatching { repository.refreshAndSync() }
                            .onSuccess { outcome -> applyOutcomeLocked(outcome) }
                            .onFailure { err ->
                                if (err is CancellationException) throw err
                            }
                    }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        _events.tryEmit(DormUiEvent.ReportError(err, "生成邀请二维码失败"))
                        refreshOnConflictIfNeededLocked(err)
                    }
            } finally {
                _uiState.update { it.copy(isActionBusy = false) }
                actionMutex.unlock()
            }
        }
    }

    fun revokeInvites(dormId: String, dismissDialog: Boolean = false) {
        launchSerializedAction(
            errorTitle = "关闭邀请码失败",
            successToast = "已作废当前临时邀请二维码",
            dismissDialogOnSuccess = dismissDialog
        ) {
            repository.revokeInvites(dormId)
        }
    }

    fun voteJoinRequest(
        dormId: String,
        request: DormPendingJoinRequestDto,
        isApprove: Boolean,
        dismissDialog: Boolean = false
    ) {
        launchSerializedAction(
            errorTitle = if (isApprove) "提交同意失败" else "拦截申请失败",
            successToast = if (isApprove) "已同意 ${request.displayName} 加入寝室" else "已拦截 ${request.displayName} 的入寝申请",
            dismissDialogOnSuccess = dismissDialog
        ) {
            repository.voteJoinRequest(dormId, request, isApprove)
        }
    }

    fun voteKickProposal(dormId: String, proposal: DormPendingKickProposalDto, isApprove: Boolean) {
        launchSerializedAction(
            errorTitle = "提交移出投票失败",
            successToast = if (isApprove) "已投赞成移出票" else "已投反对票"
        ) {
            repository.voteKickProposal(dormId, proposal.proposalId, isApprove)
        }
    }

    fun syncMyUpdatedAccount() {
        val state = _uiState.value
        launchSerializedAction(
            errorTitle = "同步我的最新信息失败",
            successToast = "已将你的最新账号信息加密同步给寝室"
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
            successToast = if (isTargetLocked) "寝室已锁定" else "寝室已解锁招新"
        ) {
            repository.updateDormSettings(dormId, isLocked = isTargetLocked)
        }
    }

    fun updateMaxMembers(dormId: String, newMax: Int) {
        launchSerializedAction(
            errorTitle = "修改人数上限失败",
            successToast = "已调整寝室人数上限为 $newMax 人",
            dismissDialogOnSuccess = true
        ) {
            repository.updateDormSettings(dormId, maxMembers = newMax)
        }
    }

    fun createKickProposal(dormId: String, targetMemberId: String, reason: String) {
        launchSerializedAction(
            errorTitle = "发起移出投票失败",
            successToast = "已发起移出投票，等待超过半数室友表决",
            dismissDialogOnSuccess = true
        ) {
            repository.createKickProposal(dormId, targetMemberId, reason)
        }
    }

    fun leaveDorm(dormId: String) {
        if (!actionMutex.tryLock()) return
        pollGeneration.incrementAndGet()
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
                        _events.tryEmit(DormUiEvent.ReportError(err, "退出寝室失败"))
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
        successToast: String? = null,
        dismissDialogOnSuccess: Boolean = false,
        action: suspend () -> DormRefreshOutcome
    ) {
        if (!actionMutex.tryLock()) return
        pollGeneration.incrementAndGet()
        _uiState.update { it.copy(isActionBusy = true, lastErrorMessage = null) }
        viewModelScope.launch {
            try {
                runCatching { action() }
                    .onSuccess { outcome ->
                        if (dismissDialogOnSuccess) {
                            _uiState.update { it.copy(dialog = null) }
                        }
                        applyOutcomeLocked(outcome, successToast)
                    }
                    .onFailure { failure ->
                        if (failure is CancellationException) throw failure
                        _events.tryEmit(DormUiEvent.ReportError(failure, errorTitle))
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
        val isConflict = failure is DormApiException && (
            failure.errorCode in DormRules.CONFLICT_AUTO_REFRESH_ERRORS ||
                failure.errorCode == "KEY_ROTATION_REQUIRED"
            )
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
                serverTimeAnchor = serverTimeAnchor ?: current.serverTimeAnchor
            )
        }
        val banner = resolveDormNoticeBanner(outcome, fallbackToast)
        if (!banner.isNullOrBlank()) {
            _events.tryEmit(DormUiEvent.ShowSnackbar(banner))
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
