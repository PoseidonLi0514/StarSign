package io.starsign.app.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.components.QRCodeScanComponent
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.feature.dorm.ConfirmCancelLobbyDialog
import io.starsign.app.feature.dorm.ConfirmKickProposalDialog
import io.starsign.app.feature.dorm.ConfirmLeaveDormDialog
import io.starsign.app.feature.dorm.ConfirmRejectJoinRequestDialog
import io.starsign.app.feature.dorm.CreateDormLobbyDialog
import io.starsign.app.feature.dorm.CreateInviteOptionsDialog
import io.starsign.app.feature.dorm.DormDashboardSection
import io.starsign.app.feature.dorm.DormDialogState
import io.starsign.app.feature.dorm.DormLandingSection
import io.starsign.app.feature.dorm.DormLobbySection
import io.starsign.app.feature.dorm.DormPendingSection
import io.starsign.app.feature.dorm.DormUiEvent
import io.starsign.app.feature.dorm.DormUiState
import io.starsign.app.feature.dorm.DormViewModel
import io.starsign.app.feature.dorm.EditMaxMembersDialog
import io.starsign.app.feature.dorm.JoinLobbyByCodeDialog
import io.starsign.app.feature.dorm.PasteDormInviteDialog
import io.starsign.app.feature.dorm.PostLeaveSecurityTipDialog
import io.starsign.app.feature.dorm.PreviewDormInviteDialog
import io.starsign.app.feature.dorm.ShowDormInviteQrDialog
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.displaySnackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
object DormGraphDestination

@Serializable
object DormDestination

@Composable
fun DormScreen(
    viewModelStoreOwner: ViewModelStoreOwner? = LocalViewModelStoreOwner.current
) {
    val context = LocalContext.current
    val snackbarHost = LocalSnackbarHostState.current
    val hapticFeedback = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val resolvedOwner = viewModelStoreOwner ?: LocalViewModelStoreOwner.current
    val coroutineScope = rememberCoroutineScope()

    val viewModel = remember(resolvedOwner, context.applicationContext) {
        val factory = DormViewModel.factory(context.applicationContext)
        if (resolvedOwner != null) {
            ViewModelProvider(resolvedOwner, factory)[DormViewModel::class.java]
        } else {
            factory.create(DormViewModel::class.java)
        }
    }

    val uiState by viewModel.uiState.collectAsState()

    // 统一消费 ViewModel 发出的已脱敏一次性 Snackbar 提示事件
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is DormUiEvent.ShowSnackbar -> {
                    if (event.isError) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                    }
                    snackbarHost.displaySnackbar(event.message, coroutineScope)
                }
            }
        }
    }

    // 仅在前台可见（STARTED）且处于面对面大厅或等待过半审批时运行轻频退避轮询
    val currentStatus = uiState.remoteState?.status
    LaunchedEffect(lifecycleOwner, currentStatus, uiState.isServerConfigured) {
        if (!uiState.isServerConfigured) return@LaunchedEffect
        val baseIntervalMs = when (currentStatus) {
            DormRules.STATUS_LOBBY -> 2500L
            DormRules.STATUS_PENDING -> 5000L
            else -> return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var consecutiveFailures = 0
            while (true) {
                val waitMs = (baseIntervalMs * (1L shl consecutiveFailures.coerceAtMost(3)))
                    .coerceAtMost(30_000L)
                delay(waitMs)
                val isSuccess = viewModel.pollOnce()
                consecutiveFailures = if (isSuccess) 0 else (consecutiveFailures + 1).coerceAtMost(4)
            }
        }
    }

    val isScanningInvite = uiState.dialog == DormDialogState.ScanInviteQr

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

            DormMainContent(
                uiState = uiState,
                viewModel = viewModel,
                faceImageModel = { ChaoxingFaceHelper.getFaceImageFile(context, it) }
            )

            Spacer(Modifier.height(24.dp))
        }

        if (isScanningInvite) {
            DormInviteScanOverlay(
                onDismiss = { viewModel.dismissDialog() },
                onInvalidQr = {
                    viewModel.emitSnackbar("未识别到有效的 StarSign 寝室邀请二维码，请对准后重试", isError = true)
                },
                onValidInvite = { parsed ->
                    viewModel.dismissDialog()
                    viewModel.previewInviteFromParsed(parsed.dormId, parsed.inviteToken)
                }
            )
        }
    }

    DormDialogsHost(
        uiState = uiState,
        viewModel = viewModel,
        faceImageModel = { ChaoxingFaceHelper.getFaceImageFile(context, it) }
    )
}

@Composable
private fun DormMainContent(
    uiState: DormUiState,
    viewModel: DormViewModel,
    faceImageModel: (String) -> Any?
) {
    val remote = uiState.remoteState
    when {
        remote?.status == DormRules.STATUS_LOBBY && remote.dorm != null -> {
            DormLobbySection(
                dorm = remote.dorm,
                myMemberId = uiState.myMemberId,
                serverTimeAnchor = uiState.serverTimeAnchor,
                isBusy = uiState.isActionBusy,
                facePhotos = uiState.facePhotos,
                selectedFaceIds = uiState.selectedFaceIds,
                isAttachFacePhotos = uiState.isAttachFacePhotos,
                faceImageModel = faceImageModel,
                onAttachFaceChange = viewModel::onAttachFaceChange,
                onToggleFaceId = viewModel::onToggleFaceId,
                onKickMember = { member -> viewModel.kickLobbyMember(remote.dorm.dormId, member) },
                onSealLobby = { viewModel.sealLobby(remote.dorm.dormId, remote.dorm.members) },
                onRequestLeaveOrCancelLobby = { isOwner ->
                    viewModel.openDialog(
                        DormDialogState.ConfirmCancelLobby(
                            dormId = remote.dorm.dormId,
                            dormName = remote.dorm.dormName,
                            isOwner = isOwner
                        )
                    )
                },
                onManualRefresh = {
                    viewModel.refreshManual(successToast = null, errorTitle = "刷新名单失败")
                }
            )
        }

        remote?.status == DormRules.STATUS_PENDING && remote.pendingRequest != null -> {
            DormPendingSection(
                request = remote.pendingRequest,
                isBusy = uiState.isActionBusy,
                onRefresh = {
                    viewModel.refreshManual(successToast = null, errorTitle = "刷新审批进度失败")
                },
                onCancelRequest = {
                    viewModel.cancelJoinRequest(remote.pendingRequest.requestId)
                }
            )
        }

        remote?.status == DormRules.STATUS_ACTIVE && remote.dorm != null -> {
            DormDashboardSection(
                dorm = remote.dorm,
                myMemberId = uiState.myMemberId,
                hasRoomKey = uiState.hasRoomKey,
                needsKeyRotation = uiState.needsKeyRotation,
                serverTimeAnchor = uiState.serverTimeAnchor,
                isBusy = uiState.isActionBusy,
                isLocalProfileDirty = uiState.isLocalProfileDirty,
                isAccountMismatch = uiState.isAccountMismatch,
                memberSyncStatuses = uiState.memberSyncStatuses,
                syncReport = uiState.syncReport,
                facePhotos = uiState.facePhotos,
                selectedFaceIds = uiState.selectedFaceIds,
                isAttachFacePhotos = uiState.isAttachFacePhotos,
                faceImageModel = faceImageModel,
                onAttachFaceChange = viewModel::onAttachFaceChange,
                onToggleFaceId = viewModel::onToggleFaceId,
                onRefreshSync = { viewModel.refreshManual() },
                onSyncMyUpdatedAccount = viewModel::syncMyUpdatedAccount,
                onApproveJoinRequest = { req ->
                    viewModel.voteJoinRequest(remote.dorm.dormId, req, isApprove = true)
                },
                onRequestRejectJoinRequest = { req ->
                    viewModel.openDialog(DormDialogState.ConfirmRejectJoinRequest(remote.dorm.dormId, req))
                },
                onVoteKickProposal = { prop, isApprove ->
                    viewModel.voteKickProposal(remote.dorm.dormId, prop, isApprove)
                },
                onOpenCreateInvite = {
                    viewModel.openDialog(DormDialogState.CreateInviteOptions(remote.dorm.dormId))
                },
                onShowActiveInvite = { invite ->
                    viewModel.openDialog(DormDialogState.ShowInviteQr(invite))
                },
                onRevokeInvite = { viewModel.revokeInvites(remote.dorm.dormId) },
                onToggleLock = { targetLock -> viewModel.toggleLock(remote.dorm.dormId, targetLock) },
                onEditMaxMembers = {
                    viewModel.openDialog(
                        DormDialogState.EditMaxMembers(
                            dormId = remote.dorm.dormId,
                            currentCount = remote.dorm.members.size,
                            currentMax = remote.dorm.maxMembers
                        )
                    )
                },
                onProposeKick = { member ->
                    viewModel.openDialog(DormDialogState.ConfirmKickProposal(remote.dorm.dormId, member))
                },
                onLeaveDorm = {
                    viewModel.openDialog(DormDialogState.ConfirmLeaveDorm(remote.dorm.dormId, remote.dorm.dormName))
                }
            )
        }

        remote == null && uiState.isLoading && uiState.lastErrorMessage == null && uiState.isServerConfigured -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "正在同步寝室状态与端到端账号池...",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        else -> {
            DormLandingSection(
                serverConfigStatus = uiState.serverConfigStatus,
                isBusy = uiState.isActionBusy || uiState.isLoading,
                errorMessage = uiState.lastErrorMessage,
                onCreateLobby = { viewModel.openDialog(DormDialogState.CreateLobby) },
                onJoinByCode = { viewModel.openDialog(DormDialogState.JoinLobbyByCode) },
                onScanInvite = { viewModel.openDialog(DormDialogState.ScanInviteQr) },
                onPasteInvite = { viewModel.openDialog(DormDialogState.PasteInviteLink) },
                onRetryRefresh = {
                    viewModel.refreshManual(successToast = null, errorTitle = "连接寝室服务失败")
                }
            )
        }
    }
}

@Composable
private fun DormInviteScanOverlay(
    onDismiss: () -> Unit,
    onInvalidQr: () -> Unit,
    onValidInvite: (DormRules.ParsedDormInvite) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val isScanPaused = remember { mutableStateOf(false) }
    val isScanLoading = remember { mutableStateOf(false) }
    var resumeJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            resumeJob?.cancel()
            resumeJob = null
        }
    }

    fun closeScanner() {
        resumeJob?.cancel()
        resumeJob = null
        isScanPaused.value = false
        isScanLoading.value = false
        onDismiss()
    }

    BackHandler { closeScanner() }

    Box(modifier = Modifier.fillMaxSize().zIndex(10f)) {
        QRCodeScanComponent(
            isPause = isScanPaused,
            isLoading = isScanLoading,
            onClose = { closeScanner() },
            onScanResult = { barcode ->
                if (isScanPaused.value) return@QRCodeScanComponent
                val raw = barcode.rawValue.orEmpty()
                if (raw.isBlank()) return@QRCodeScanComponent
                val parsed = DormRules.parseInviteInput(raw)
                if (parsed == null) {
                    // 扫到无关二维码时暂停片刻并提示，同时取消旧延迟任务防止相册/镜头并发竞态
                    isScanPaused.value = true
                    onInvalidQr()
                    resumeJob?.cancel()
                    resumeJob = coroutineScope.launch {
                        delay(1500L)
                        isScanPaused.value = false
                    }
                } else {
                    resumeJob?.cancel()
                    resumeJob = null
                    isScanPaused.value = true
                    onValidInvite(parsed)
                }
            }
        ) {
            Text(
                text = "请扫描室友手机上的 StarSign 寝室临时邀请二维码",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 84.dp, start = 20.dp, end = 20.dp)
                    .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun DormDialogsHost(
    uiState: DormUiState,
    viewModel: DormViewModel,
    faceImageModel: (String) -> Any?
) {
    when (val dialog = uiState.dialog) {
        DormDialogState.CreateLobby -> CreateDormLobbyDialog(
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onConfirm = viewModel::createLobby
        )

        DormDialogState.JoinLobbyByCode -> JoinLobbyByCodeDialog(
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onConfirm = viewModel::joinLobby
        )

        DormDialogState.PasteInviteLink -> PasteDormInviteDialog(
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onSubmitParsedInvite = { parsed ->
                // 保持粘贴弹窗打开直到邀请预览请求成功切换至 PreviewInvite，失败时保留草稿
                viewModel.previewInviteFromParsed(parsed.dormId, parsed.inviteToken)
            }
        )

        is DormDialogState.PreviewInvite -> PreviewDormInviteDialog(
            preview = dialog.preview,
            isBusy = uiState.isActionBusy,
            facePhotos = uiState.facePhotos,
            selectedFaceIds = uiState.selectedFaceIds,
            isAttachFacePhotos = uiState.isAttachFacePhotos,
            faceImageModel = faceImageModel,
            onAttachFaceChange = viewModel::onAttachFaceChange,
            onToggleFaceId = viewModel::onToggleFaceId,
            onDismiss = viewModel::dismissDialog,
            onConfirmApply = { viewModel.applyInvite(dialog.dormId, dialog.inviteToken) }
        )

        is DormDialogState.CreateInviteOptions -> CreateInviteOptionsDialog(
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onConfirm = { ttlMinutes -> viewModel.createInvite(dialog.dormId, ttlMinutes) }
        )

        is DormDialogState.ShowInviteQr -> ShowDormInviteQrDialog(
            invite = dialog.invite,
            dormName = uiState.remoteState?.dorm?.dormName.orEmpty(),
            serverTimeAnchor = uiState.serverTimeAnchor,
            isBusy = uiState.isActionBusy,
            onFeedback = { msg -> viewModel.emitSnackbar(msg) },
            onRevoke = {
                val dormId = uiState.remoteState?.dorm?.dormId.orEmpty()
                if (dormId.isNotBlank()) {
                    viewModel.revokeInvites(dormId, shouldDismissDialog = true)
                }
            },
            onDismiss = viewModel::dismissDialog
        )

        is DormDialogState.ConfirmRejectJoinRequest -> ConfirmRejectJoinRequestDialog(
            request = dialog.request,
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onConfirmReject = {
                viewModel.voteJoinRequest(
                    dormId = dialog.dormId,
                    request = dialog.request,
                    isApprove = false,
                    shouldDismissDialog = true
                )
            }
        )

        is DormDialogState.ConfirmCancelLobby -> ConfirmCancelLobbyDialog(
            dormName = dialog.dormName,
            isOwner = dialog.isOwner,
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onConfirm = { viewModel.leaveOrCancelLobby(dialog.dormId, dialog.isOwner) }
        )

        is DormDialogState.EditMaxMembers -> EditMaxMembersDialog(
            currentCount = dialog.currentCount,
            currentMax = dialog.currentMax,
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onConfirm = { newMax -> viewModel.updateMaxMembers(dialog.dormId, newMax) }
        )

        is DormDialogState.ConfirmKickProposal -> ConfirmKickProposalDialog(
            member = dialog.member,
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onConfirm = { reason ->
                viewModel.createKickProposal(dialog.dormId, dialog.member.memberId, reason)
            }
        )

        is DormDialogState.ConfirmLeaveDorm -> ConfirmLeaveDormDialog(
            dormName = dialog.dormName,
            isBusy = uiState.isActionBusy,
            onDismiss = viewModel::dismissDialog,
            onConfirmLeave = { viewModel.leaveDorm(dialog.dormId) }
        )

        is DormDialogState.PostLeaveSecurityTip -> PostLeaveSecurityTipDialog(
            removedCount = dialog.removedCount,
            onDismiss = viewModel::dismissDialog
        )

        DormDialogState.ScanInviteQr, null -> Unit
    }
}
