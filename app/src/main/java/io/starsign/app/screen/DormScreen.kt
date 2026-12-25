package io.starsign.app.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.components.QRCodeScanComponent
import io.starsign.app.data.dorm.DormApiException
import io.starsign.app.data.dorm.DormRefreshOutcome
import io.starsign.app.data.dorm.DormRepository
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.feature.dorm.ConfirmKickProposalDialog
import io.starsign.app.feature.dorm.ConfirmLeaveDormDialog
import io.starsign.app.feature.dorm.CreateDormLobbyDialog
import io.starsign.app.feature.dorm.CreateInviteOptionsDialog
import io.starsign.app.feature.dorm.DormDashboardSection
import io.starsign.app.feature.dorm.DormDialogState
import io.starsign.app.feature.dorm.DormLandingSection
import io.starsign.app.feature.dorm.DormLobbySection
import io.starsign.app.feature.dorm.DormPendingSection
import io.starsign.app.feature.dorm.DormUiState
import io.starsign.app.feature.dorm.EditMaxMembersDialog
import io.starsign.app.feature.dorm.JoinLobbyByCodeDialog
import io.starsign.app.feature.dorm.PasteDormInviteDialog
import io.starsign.app.feature.dorm.PostLeaveSecurityTipDialog
import io.starsign.app.feature.dorm.PreviewDormInviteDialog
import io.starsign.app.feature.dorm.ShowDormInviteQrDialog
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.snackbarReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
object DormGraphDestination

@Serializable
object DormDestination

@Composable
fun DormScreen() {
    val context = LocalContext.current
    val snackbarHost = LocalSnackbarHostState.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val repository = remember(context.applicationContext) {
        DormRepository(context.applicationContext, context.applicationContext.chaoxingDataStore)
    }

    var uiState by remember {
        mutableStateOf(DormUiState(isServerConfigured = repository.isServerConfigured))
    }

    val facePhotos = remember { mutableStateListOf<ChaoxingFaceRecognitionImage>() }
    val selectedFaceIds = remember { mutableStateListOf<String>() }
    var isAttachFacePhotos by remember { mutableStateOf(true) }

    val dormStateSnapshot by remember(context.applicationContext) {
        context.applicationContext.chaoxingDataStore.data
            .map { it.dormState }
            .distinctUntilChanged()
    }.collectAsState(initial = null)

    // 同步本机人脸照片列表与寝室人脸共享偏好
    LaunchedEffect(Unit) {
        context.applicationContext.chaoxingDataStore.data
            .map { ds ->
                val phone = ds.loginSession.phoneNumber
                val faces = ds.faceRecognitionConfiguresMap[phone]
                    ?.imagesList
                    .orEmpty()
                    .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
                Triple(faces, ds.dormState.isFacePreferenceInitialized, ds.dormState)
            }
            .distinctUntilChanged()
            .collect { (faces, isInit, dormPref) ->
                facePhotos.clear()
                facePhotos.addAll(faces)
                val availableIds = faces.map { it.objectId }.toSet()
                if (isInit) {
                    isAttachFacePhotos = dormPref.isAttachFacePhotos
                    selectedFaceIds.clear()
                    selectedFaceIds.addAll(dormPref.selectedFaceObjectIdsList.filter { it in availableIds })
                } else {
                    isAttachFacePhotos = true
                    selectedFaceIds.clear()
                    selectedFaceIds.addAll(faces.map { it.objectId })
                }
            }
    }

    fun applyOutcome(outcome: DormRefreshOutcome, toastMessage: String? = null) {
        val syncReport = outcome.syncReport
        uiState = uiState.copy(
            isLoading = false,
            isActionBusy = false,
            remoteState = outcome.remoteState,
            syncReport = syncReport,
            isLocalProfileDirty = outcome.isLocalProfileDirty,
            isAccountMismatch = outcome.isAccountMismatch,
            memberSyncStatuses = outcome.memberSyncStatuses,
            lastErrorMessage = null
        )
        val bannerText = toastMessage
            ?: outcome.noticeMessage
            ?: syncReport?.takeIf { it.newlyImportedCount > 0 || it.removedCount > 0 }?.let { r ->
                buildString {
                    if (r.newlyImportedCount > 0) append("新增同步 ${r.newlyImportedCount} 位室友")
                    if (r.removedCount > 0) {
                        if (isNotEmpty()) append("，")
                        append("清理 ${r.removedCount} 位已离寝室友")
                    }
                }
            }
        if (!bannerText.isNullOrBlank()) {
            snackbarHost.displaySnackbar(bannerText, coroutineScope)
        }
    }

    fun runDormAction(
        errorTitle: String,
        successToast: String? = null,
        dismissDialogOnSuccess: Boolean = false,
        onErrorExtra: (suspend (Throwable) -> Unit)? = null,
        action: suspend () -> DormRefreshOutcome
    ) {
        if (uiState.isActionBusy) return
        uiState = uiState.copy(isActionBusy = true, lastErrorMessage = null)
        coroutineScope.launch {
            try {
                runCatching { action() }
                    .onSuccess { outcome ->
                        if (dismissDialogOnSuccess) {
                            uiState = uiState.copy(dialog = null)
                        }
                        applyOutcome(outcome, successToast)
                    }
                    .onFailure { failure ->
                        if (failure is CancellationException) throw failure
                        failure.snackbarReport(snackbarHost, coroutineScope, errorTitle, hapticFeedback)
                        uiState = uiState.copy(
                            isLoading = false,
                            isActionBusy = false,
                            lastErrorMessage = failure.message ?: errorTitle
                        )
                        onErrorExtra?.invoke(failure)
                    }
            } finally {
                uiState = uiState.copy(isActionBusy = false, isLoading = false)
            }
        }
    }

    // 进入寝室页时初始化本机 E2EE 身份并自动拉取最新状态
    LaunchedEffect(Unit) {
        val identity = runCatching { repository.ensureLocalIdentity() }.getOrNull()
        if (identity != null) {
            uiState = uiState.copy(myMemberId = identity.memberId)
        }
        if (repository.isServerConfigured) {
            uiState = uiState.copy(isLoading = true)
            runCatching { repository.refreshAndSync() }
                .onSuccess { applyOutcome(it) }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    uiState = uiState.copy(
                        isLoading = false,
                        lastErrorMessage = err.message ?: "连接寝室同步服务失败"
                    )
                }
        }
    }

    // 处于面对面大厅或等待过半审批时，轻频轮询状态以实时呈现进房/审批进度
    val currentStatus = uiState.remoteState?.status
    LaunchedEffect(currentStatus, repository.isServerConfigured) {
        if (!repository.isServerConfigured) return@LaunchedEffect
        val pollIntervalMs = when (currentStatus) {
            "LOBBY" -> 2500L
            "PENDING" -> 5000L
            else -> return@LaunchedEffect
        }
        while (true) {
            delay(pollIntervalMs)
            if (!uiState.isActionBusy && uiState.dialog == null) {
                runCatching { repository.refreshAndSync() }
                    .onSuccess { applyOutcome(it) }
                    .onFailure { if (it is CancellationException) throw it }
            }
        }
    }

    // 仅在需要倒计时显示时运行 1 秒心跳时钟
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val needsTicker = currentStatus == "LOBBY" ||
        uiState.remoteState?.dorm?.activeInvite != null ||
        uiState.dialog is DormDialogState.ShowInviteQr
    LaunchedEffect(needsTicker) {
        if (!needsTicker) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    fun handleRawInviteInput(rawText: String) {
        val parsed = DormRules.parseInviteInput(rawText)
        if (parsed == null) {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
            snackbarHost.displaySnackbar("未识别到有效的 StarSign 寝室邀请链接", coroutineScope)
            return
        }
        if (uiState.isActionBusy) return
        uiState = uiState.copy(isActionBusy = true)
        coroutineScope.launch {
            try {
                runCatching {
                    repository.previewInvite(parsed.dormId, parsed.inviteToken)
                }.onSuccess { preview ->
                    uiState = uiState.copy(
                        isActionBusy = false,
                        dialog = DormDialogState.PreviewInvite(parsed.dormId, parsed.inviteToken, preview)
                    )
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    err.snackbarReport(snackbarHost, coroutineScope, "解析寝室邀请失败", hapticFeedback)
                }
            } finally {
                uiState = uiState.copy(isActionBusy = false)
            }
        }
    }

    fun persistFacePreferenceAndDirtyCheck(attach: Boolean, selected: List<String>) {
        isAttachFacePhotos = attach
        selectedFaceIds.clear()
        selectedFaceIds.addAll(selected)
        coroutineScope.launch {
            runCatching {
                repository.updateFacePreference(attach, selected)
                val dirty = repository.computeLocalProfileDirty()
                uiState = uiState.copy(isLocalProfileDirty = dirty)
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    val isScanningInvite = uiState.dialog == DormDialogState.ScanInviteQr
    val isScanPause = remember { mutableStateOf(false) }
    val isScanLoading = remember { mutableStateOf(false) }
    BackHandler(isScanningInvite) {
        isScanPause.value = false
        isScanLoading.value = false
        uiState = uiState.copy(dialog = null)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Text(
                text = "寝室",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            if (uiState.isLoading || uiState.isActionBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
            }

            val remote = uiState.remoteState
            when {
                remote?.status == "LOBBY" && remote.dorm != null -> {
                    DormLobbySection(
                        dorm = remote.dorm,
                        myMemberId = uiState.myMemberId,
                        nowMs = nowMs,
                        isBusy = uiState.isActionBusy,
                        facePhotos = facePhotos.toList(),
                        selectedFaceIds = selectedFaceIds.toSet(),
                        isAttachFacePhotos = isAttachFacePhotos,
                        faceImageModel = { ChaoxingFaceHelper.getFaceImageFile(context, it) },
                        onAttachFaceChange = { checked ->
                            val next = if (checked) facePhotos.map { it.objectId } else emptyList()
                            persistFacePreferenceAndDirtyCheck(checked, next)
                        },
                        onToggleFaceId = { id ->
                            val next = selectedFaceIds.toMutableList().apply {
                                if (!remove(id)) add(id)
                            }
                            persistFacePreferenceAndDirtyCheck(isAttachFacePhotos, next)
                        },
                        onKickMember = { member ->
                            runDormAction("移除成员失败", "已将 ${member.displayName} 移出大厅") {
                                repository.kickLobbyMember(remote.dorm.dormId, member.memberId)
                            }
                        },
                        onSealLobby = {
                            runDormAction(
                                errorTitle = "确认建寝失败",
                                successToast = "建寝成功，已启用端到端加密账号池",
                                onErrorExtra = { err ->
                                    // 防 TOCTOU：名单刚变化时立即刷新最新名单让发起人核对
                                    if (err is DormApiException && err.errorCode == "LOBBY_MEMBERS_CHANGED") {
                                        runCatching { repository.refreshAndSync() }.onSuccess { applyOutcome(it) }
                                    }
                                }
                            ) {
                                repository.sealLobby(
                                    dormId = remote.dorm.dormId,
                                    expectedMembers = remote.dorm.members,
                                    isAttachFacePhotos = isAttachFacePhotos,
                                    selectedFaceObjectIds = selectedFaceIds.toList()
                                )
                            }
                        },
                        onLeaveOrCancelLobby = {
                            runDormAction("退出大厅失败", "已退出面对面建寝大厅") {
                                repository.leaveOrCancelLobby(remote.dorm.dormId)
                            }
                        },
                        onManualRefresh = {
                            runDormAction("刷新名单失败") { repository.refreshAndSync() }
                        }
                    )
                }

                remote?.status == "PENDING" && remote.pendingRequest != null -> {
                    DormPendingSection(
                        request = remote.pendingRequest,
                        isBusy = uiState.isActionBusy,
                        onRefresh = {
                            runDormAction("刷新审批进度失败") { repository.refreshAndSync() }
                        },
                        onCancelRequest = {
                            runDormAction("撤回申请失败", "已撤回入寝申请") {
                                repository.cancelJoinRequest(remote.pendingRequest.requestId)
                            }
                        }
                    )
                }

                remote?.status == "ACTIVE" && remote.dorm != null -> {
                    DormDashboardSection(
                        dorm = remote.dorm,
                        myMemberId = uiState.myMemberId,
                        nowMs = nowMs,
                        isBusy = uiState.isActionBusy,
                        isLocalProfileDirty = uiState.isLocalProfileDirty,
                        isAccountMismatch = uiState.isAccountMismatch,
                        memberSyncStatuses = uiState.memberSyncStatuses,
                        syncReport = uiState.syncReport,
                        facePhotos = facePhotos.toList(),
                        selectedFaceIds = selectedFaceIds.toSet(),
                        isAttachFacePhotos = isAttachFacePhotos,
                        faceImageModel = { ChaoxingFaceHelper.getFaceImageFile(context, it) },
                        onAttachFaceChange = { checked ->
                            val next = if (checked) facePhotos.map { it.objectId } else emptyList()
                            persistFacePreferenceAndDirtyCheck(checked, next)
                        },
                        onToggleFaceId = { id ->
                            val next = selectedFaceIds.toMutableList().apply {
                                if (!remove(id)) add(id)
                            }
                            persistFacePreferenceAndDirtyCheck(isAttachFacePhotos, next)
                        },
                        onRefreshSync = {
                            runDormAction("刷新寝室同步失败", "已完成寝室状态与账号池同步") {
                                repository.refreshAndSync()
                            }
                        },
                        onSyncMyUpdatedAccount = {
                            runDormAction(
                                errorTitle = "同步我的最新信息失败",
                                successToast = "已将你的最新账号信息加密同步给寝室",
                                onErrorExtra = { err ->
                                    if (err is DormApiException && err.errorCode == "STALE_KEY_VERSION") {
                                        runCatching { repository.refreshAndSync() }.onSuccess { applyOutcome(it) }
                                    }
                                }
                            ) {
                                repository.syncMyUpdatedAccount(
                                    isAttachFacePhotos = isAttachFacePhotos,
                                    selectedFaceObjectIds = selectedFaceIds.toList()
                                )
                            }
                        },
                        onVoteJoinRequest = { req, isApprove ->
                            runDormAction(
                                errorTitle = if (isApprove) "提交同意失败" else "拦截申请失败",
                                successToast = if (isApprove) "已同意 ${req.displayName} 加入寝室" else "已拦截 ${req.displayName} 的入寝申请",
                                onErrorExtra = { err ->
                                    if (err is DormApiException && (
                                        err.errorCode == "KEY_ROTATION_REQUIRED" ||
                                            err.errorCode == "STALE_KEY_VERSION"
                                        )
                                    ) {
                                        runCatching { repository.refreshAndSync() }.onSuccess { applyOutcome(it) }
                                    }
                                }
                            ) {
                                repository.voteJoinRequest(remote.dorm.dormId, req, isApprove)
                            }
                        },
                        onVoteKickProposal = { prop, isApprove ->
                            runDormAction(
                                errorTitle = "提交移出投票失败",
                                successToast = if (isApprove) "已投赞成移出票" else "已投反对票"
                            ) {
                                repository.voteKickProposal(remote.dorm.dormId, prop.proposalId, isApprove)
                            }
                        },
                        onOpenCreateInvite = {
                            uiState = uiState.copy(dialog = DormDialogState.CreateInviteOptions(remote.dorm.dormId))
                        },
                        onShowActiveInvite = { invite ->
                            uiState = uiState.copy(dialog = DormDialogState.ShowInviteQr(invite))
                        },
                        onRevokeInvite = {
                            runDormAction("关闭邀请码失败", "已作废当前临时邀请二维码") {
                                repository.revokeInvites(remote.dorm.dormId)
                            }
                        },
                        onToggleLock = { targetLock ->
                            runDormAction(
                                errorTitle = "修改锁定状态失败",
                                successToast = if (targetLock) "寝室已锁定" else "寝室已解锁招新"
                            ) {
                                repository.updateDormSettings(remote.dorm.dormId, isLocked = targetLock)
                            }
                        },
                        onEditMaxMembers = {
                            uiState = uiState.copy(
                                dialog = DormDialogState.EditMaxMembers(
                                    dormId = remote.dorm.dormId,
                                    currentCount = remote.dorm.members.size,
                                    currentMax = remote.dorm.maxMembers
                                )
                            )
                        },
                        onProposeKick = { member ->
                            uiState = uiState.copy(
                                dialog = DormDialogState.ConfirmKickProposal(remote.dorm.dormId, member)
                            )
                        },
                        onLeaveDorm = {
                            uiState = uiState.copy(
                                dialog = DormDialogState.ConfirmLeaveDorm(remote.dorm.dormId, remote.dorm.dormName)
                            )
                        }
                    )
                }

                else -> {
                    DormLandingSection(
                        isServerConfigured = uiState.isServerConfigured,
                        isBusy = uiState.isActionBusy || uiState.isLoading,
                        errorMessage = uiState.lastErrorMessage,
                        onCreateLobby = { uiState = uiState.copy(dialog = DormDialogState.CreateLobby) },
                        onJoinByCode = { uiState = uiState.copy(dialog = DormDialogState.JoinLobbyByCode) },
                        onScanInvite = {
                            isScanPause.value = false
                            isScanLoading.value = false
                            uiState = uiState.copy(dialog = DormDialogState.ScanInviteQr)
                        },
                        onPasteInvite = { uiState = uiState.copy(dialog = DormDialogState.PasteInviteLink) },
                        onRetryRefresh = {
                            runDormAction("连接寝室服务失败") { repository.refreshAndSync() }
                        }
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }

        // 全屏扫码遮罩（复用现有 QRCodeScanComponent）
        if (isScanningInvite) {
            Box(modifier = Modifier.fillMaxSize().zIndex(10f)) {
                QRCodeScanComponent(
                    isPause = isScanPause,
                    isLoading = isScanLoading,
                    onClose = {
                        isScanPause.value = false
                        isScanLoading.value = false
                        uiState = uiState.copy(dialog = null)
                    },
                    onScanResult = { barcode ->
                        val raw = barcode.rawValue.orEmpty()
                        if (raw.isBlank()) return@QRCodeScanComponent
                        isScanPause.value = true
                        uiState = uiState.copy(dialog = null)
                        handleRawInviteInput(raw)
                    }
                ) {
                    Text(
                        text = "请扫描室友手机上的 StarSign 寝室临时邀请二维码",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 56.dp, start = 20.dp, end = 20.dp)
                    )
                }
            }
        }
    }

    // 各类交互弹窗
    when (val dialog = uiState.dialog) {
        DormDialogState.CreateLobby -> CreateDormLobbyDialog(
            isBusy = uiState.isActionBusy,
            onDismiss = { uiState = uiState.copy(dialog = null) },
            onConfirm = { name, maxMembers, ttl ->
                runDormAction("创建建寝大厅失败", dismissDialogOnSuccess = true) {
                    repository.createLobby(name, maxMembers, ttl)
                }
            }
        )

        DormDialogState.JoinLobbyByCode -> JoinLobbyByCodeDialog(
            isBusy = uiState.isActionBusy,
            onDismiss = { uiState = uiState.copy(dialog = null) },
            onConfirm = { code ->
                runDormAction("进入建寝大厅失败", dismissDialogOnSuccess = true) {
                    repository.joinLobby(code)
                }
            }
        )

        DormDialogState.PasteInviteLink -> PasteDormInviteDialog(
            isBusy = uiState.isActionBusy,
            onDismiss = { uiState = uiState.copy(dialog = null) },
            onSubmitRawText = { raw ->
                uiState = uiState.copy(dialog = null)
                handleRawInviteInput(raw)
            }
        )

        is DormDialogState.PreviewInvite -> PreviewDormInviteDialog(
            preview = dialog.preview,
            isBusy = uiState.isActionBusy,
            facePhotos = facePhotos.toList(),
            selectedFaceIds = selectedFaceIds.toSet(),
            isAttachFacePhotos = isAttachFacePhotos,
            faceImageModel = { ChaoxingFaceHelper.getFaceImageFile(context, it) },
            onAttachFaceChange = { checked ->
                val next = if (checked) facePhotos.map { it.objectId } else emptyList()
                persistFacePreferenceAndDirtyCheck(checked, next)
            },
            onToggleFaceId = { id ->
                val next = selectedFaceIds.toMutableList().apply {
                    if (!remove(id)) add(id)
                }
                persistFacePreferenceAndDirtyCheck(isAttachFacePhotos, next)
            },
            onDismiss = { uiState = uiState.copy(dialog = null) },
            onConfirmApply = {
                runDormAction(
                    errorTitle = "提交入寝申请失败",
                    successToast = "已提交入寝申请，请提醒室友打开寝室页同意",
                    dismissDialogOnSuccess = true
                ) {
                    repository.applyInvite(
                        dormId = dialog.dormId,
                        inviteToken = dialog.inviteToken,
                        isAttachFacePhotos = isAttachFacePhotos,
                        selectedFaceObjectIds = selectedFaceIds.toList()
                    )
                }
            }
        )

        is DormDialogState.CreateInviteOptions -> CreateInviteOptionsDialog(
            isBusy = uiState.isActionBusy,
            onDismiss = { uiState = uiState.copy(dialog = null) },
            onConfirm = { ttlMinutes ->
                if (uiState.isActionBusy) return@CreateInviteOptionsDialog
                uiState = uiState.copy(isActionBusy = true)
                coroutineScope.launch {
                    try {
                        runCatching { repository.createInvite(dialog.dormId, ttlMinutes) }
                            .onSuccess { invite ->
                                uiState = uiState.copy(
                                    isActionBusy = false,
                                    dialog = DormDialogState.ShowInviteQr(invite)
                                )
                                runCatching { repository.refreshAndSync() }.onSuccess { applyOutcome(it) }
                            }
                            .onFailure { err ->
                                if (err is CancellationException) throw err
                                err.snackbarReport(snackbarHost, coroutineScope, "生成邀请二维码失败", hapticFeedback)
                            }
                    } finally {
                        uiState = uiState.copy(isActionBusy = false)
                    }
                }
            }
        )

        is DormDialogState.ShowInviteQr -> ShowDormInviteQrDialog(
            invite = dialog.invite,
            dormName = uiState.remoteState?.dorm?.dormName ?: dormStateSnapshot?.dormName.orEmpty(),
            nowMs = nowMs,
            isBusy = uiState.isActionBusy,
            onCopied = { msg -> snackbarHost.displaySnackbar(msg, coroutineScope) },
            onRevoke = {
                val dormId = uiState.remoteState?.dorm?.dormId.orEmpty()
                if (dormId.isNotBlank()) {
                    runDormAction("作废邀请码失败", "已作废当前邀请二维码", dismissDialogOnSuccess = true) {
                        repository.revokeInvites(dormId)
                    }
                }
            },
            onDismiss = { uiState = uiState.copy(dialog = null) }
        )

        is DormDialogState.EditMaxMembers -> EditMaxMembersDialog(
            currentCount = dialog.currentCount,
            currentMax = dialog.currentMax,
            isBusy = uiState.isActionBusy,
            onDismiss = { uiState = uiState.copy(dialog = null) },
            onConfirm = { newMax ->
                runDormAction("修改人数上限失败", "已调整寝室人数上限为 $newMax 人", dismissDialogOnSuccess = true) {
                    repository.updateDormSettings(dialog.dormId, maxMembers = newMax)
                }
            }
        )

        is DormDialogState.ConfirmKickProposal -> ConfirmKickProposalDialog(
            member = dialog.member,
            isBusy = uiState.isActionBusy,
            onDismiss = { uiState = uiState.copy(dialog = null) },
            onConfirm = { reason ->
                runDormAction("发起移出投票失败", "已发起移出投票，等待超过半数室友表决", dismissDialogOnSuccess = true) {
                    repository.createKickProposal(dialog.dormId, dialog.member.memberId, reason)
                }
            }
        )

        is DormDialogState.ConfirmLeaveDorm -> ConfirmLeaveDormDialog(
            dormName = dialog.dormName,
            isBusy = uiState.isActionBusy,
            onDismiss = { uiState = uiState.copy(dialog = null) },
            onConfirmLeave = {
                if (uiState.isActionBusy) return@ConfirmLeaveDormDialog
                uiState = uiState.copy(isActionBusy = true)
                coroutineScope.launch {
                    try {
                        runCatching { repository.leaveDorm(dialog.dormId) }
                            .onSuccess { (outcome, removedCount) ->
                                uiState = uiState.copy(
                                    dialog = DormDialogState.PostLeaveSecurityTip(removedCount)
                                )
                                applyOutcome(outcome)
                            }
                            .onFailure { err ->
                                if (err is CancellationException) throw err
                                err.snackbarReport(snackbarHost, coroutineScope, "退出寝室失败", hapticFeedback)
                            }
                    } finally {
                        uiState = uiState.copy(isActionBusy = false)
                    }
                }
            }
        )

        is DormDialogState.PostLeaveSecurityTip -> PostLeaveSecurityTipDialog(
            removedCount = dialog.removedCount,
            onDismiss = { uiState = uiState.copy(dialog = null) }
        )

        DormDialogState.ScanInviteQr, null -> Unit
    }
}
