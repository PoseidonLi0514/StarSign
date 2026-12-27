package io.starsign.app.screen

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.starsign.app.components.QRCodeScanComponent
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormSuperLink
import io.starsign.app.feature.dorm.CreateDormDialog
import io.starsign.app.feature.dorm.CreateInviteOptionsDialog
import io.starsign.app.feature.dorm.DormDashboardSection
import io.starsign.app.feature.dorm.DormDialogState
import io.starsign.app.feature.dorm.DormGenericConfirmDialog
import io.starsign.app.feature.dorm.DormLandingSection
import io.starsign.app.feature.dorm.DormPendingConfirmAction
import io.starsign.app.feature.dorm.DormPendingSection
import io.starsign.app.feature.dorm.DormUiEvent
import io.starsign.app.feature.dorm.DormUiState
import io.starsign.app.feature.dorm.DormViewModel
import io.starsign.app.feature.dorm.EditDormSettingsDialog
import io.starsign.app.feature.dorm.LocalRoommatePickerMode
import io.starsign.app.feature.dorm.PasteDormInviteDialog
import io.starsign.app.feature.dorm.PreviewDormInviteDialog
import io.starsign.app.feature.dorm.SelectLocalRoommatesDialog
import io.starsign.app.feature.dorm.ShowDormInviteQrDialog
import io.starsign.app.feature.dorm.TransferOwnerDialog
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
    viewModelStoreOwner: ViewModelStoreOwner? = LocalViewModelStoreOwner.current,
    pendingInviteUrl: String? = null,
    onPendingInviteConsumed: () -> Unit = {}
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
    val latestOnPendingInviteConsumed by rememberUpdatedState(onPendingInviteConsumed)
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused

    // 1) 消费系统深链 / SuperLink 传入的邀请链接（ViewModel 内部支持首刷排队与未配置提示，不再静默丢弃）
    LaunchedEffect(pendingInviteUrl) {
        val raw = pendingInviteUrl ?: return@LaunchedEffect
        latestOnPendingInviteConsumed()
        viewModel.handleIncomingInviteUrl(raw)
    }

    // 2) 消费一次性 Snackbar 提示事件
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

    // 3) 页面可见（ON_START）时触发 5 秒节流静默同步
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                viewModel.onScreenVisible()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // 4) 仅在未入寝（STATUS_NONE）且窗口获得焦点时检测剪贴板，避免 Android 12+ 已入寝用户粘贴弹窗骚扰及 Android 10+ 无焦点读空
    val currentStatus = uiState.remoteState?.status
    LaunchedEffect(isWindowFocused, uiState.isServerConfigured, currentStatus) {
        if (isWindowFocused && uiState.isServerConfigured && currentStatus == DormRules.STATUS_NONE) {
            val clipText = readPrimaryClipboardTextOrNull(context)
            viewModel.inspectClipboardText(clipText)
        }
    }

    // 5) 仅在等待群主审批（PENDING）且页面处于 STARTED 时运行 5 秒轻频退避轮询
    LaunchedEffect(lifecycleOwner, viewModel, currentStatus, uiState.isServerConfigured) {
        if (!uiState.isServerConfigured || currentStatus != DormRules.STATUS_PENDING) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var consecutiveFailures = 0
            while (true) {
                val waitMs = (5000L * (1L shl consecutiveFailures.coerceAtMost(3))).coerceAtMost(30_000L)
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
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                )
            }

            val activeRemote = uiState.remoteState
            val activeDorm = activeRemote?.dorm
            val pendingReq = activeRemote?.pendingRequest
            val isLocalJoinedOrPending = uiState.localDormState.membershipStatus == DormRules.STATUS_ACTIVE ||
                uiState.localDormState.membershipStatus == DormRules.STATUS_PENDING

            when {
                uiState.isLoading && activeRemote == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                activeRemote == null && uiState.errorMessage != null && isLocalJoinedOrPending -> {
                    val dormLabel = uiState.localDormState.dormName.ifBlank { "你的寝室" }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "暂时无法连接寝室服务",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "本地仍保留「$dormLabel」及已同步账号，不影响本地代签。失败原因：${uiState.errorMessage}",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Button(
                                onClick = { viewModel.refresh(isForceFull = true, isInitial = true) },
                                enabled = !uiState.isActionBusy
                            ) {
                                Text("重新连接")
                            }
                        }
                    }
                }

                activeRemote?.status == DormRules.STATUS_ACTIVE && activeDorm != null -> {
                    val remote = activeRemote
                    val dorm = activeDorm
                    DormDashboardSection(
                        uiState = uiState,
                        remoteState = remote,
                        onRefresh = { viewModel.refresh(isForceFull = true) },
                        onEditSettings = {
                            viewModel.openDialog(
                                DormDialogState.EditDormSettings(
                                    dormId = dorm.dormId,
                                    currentName = dorm.dormName,
                                    currentMaxMembers = dorm.maxMembers,
                                    minAllowedMembers = maxOf(dorm.memberCount, dorm.activeAccountCount, DormRules.MIN_MAX_MEMBERS)
                                )
                            )
                        },
                        onToggleLock = { isLocked ->
                            viewModel.updateSettings(dormId = dorm.dormId, isLocked = isLocked)
                        },
                        onOpenCreateInvite = {
                            viewModel.openDialog(
                                DormDialogState.CreateInvite(
                                    dormId = dorm.dormId,
                                    defaultMaxUses = dorm.maxMembers
                                )
                            )
                        },
                        onRevokeInvite = { inviteId ->
                            viewModel.revokeInvite(dorm.dormId, inviteId)
                        },
                        onApproveJoinRequest = { reqId ->
                            viewModel.decideJoinRequest(dorm.dormId, reqId, isApprove = true)
                        },
                        onRejectJoinRequest = { reqId, name ->
                            viewModel.openDialog(
                                DormDialogState.ConfirmAction(
                                    title = "拒绝入寝申请",
                                    message = "确定要拒绝「$name」加入本寝室吗？对方提交的临时密文将被立即清空。",
                                    confirmText = "确认拒绝",
                                    isDestructive = true,
                                    action = DormPendingConfirmAction.RejectJoinRequest(dorm.dormId, reqId)
                                )
                            )
                        },
                        onApproveNomination = { accId ->
                            viewModel.decideNomination(dorm.dormId, accId, isApprove = true)
                        },
                        onRejectNomination = { accId, name ->
                            viewModel.openDialog(
                                DormDialogState.ConfirmAction(
                                    title = "拒绝推荐导入",
                                    message = "确定要拒绝导入成员推荐的「$name」吗？",
                                    confirmText = "确认拒绝",
                                    isDestructive = true,
                                    action = DormPendingConfirmAction.RejectNomination(dorm.dormId, accId)
                                )
                            )
                        },
                        onOpenPreImport = {
                            viewModel.openLocalRoommatePicker(dorm.dormId, LocalRoommatePickerMode.PRE_IMPORT)
                        },
                        onOpenNominate = {
                            viewModel.openLocalRoommatePicker(dorm.dormId, LocalRoommatePickerMode.NOMINATE)
                        },
                        onKickMember = { member ->
                            viewModel.openDialog(
                                DormDialogState.ConfirmAction(
                                    title = "移出成员",
                                    message = "确定要将「${member.displayName}（${member.maskedPhone}）」移出寝室吗？服务端将立即吊销其访问权限并从账号池移除其账号。",
                                    confirmText = "确认移出",
                                    isDestructive = true,
                                    action = DormPendingConfirmAction.KickMember(dorm.dormId, member.memberId)
                                )
                            )
                        },
                        onDeleteUnclaimedAccount = { account ->
                            viewModel.openDialog(
                                DormDialogState.ConfirmAction(
                                    title = "移除托管账号",
                                    message = "确定要从寝室账号池移除未认领的「${account.displayName}（${account.maskedPhone}）」吗？",
                                    confirmText = "确认移除",
                                    isDestructive = true,
                                    action = DormPendingConfirmAction.DeleteUnclaimedAccount(dorm.dormId, account.accountId)
                                )
                            )
                        },
                        onUpdateFacePreference = { isAttach, selectedIds ->
                            viewModel.updateFacePreference(isAttach, selectedIds)
                        },
                        onOpenTransferOwner = {
                            val candidates = remote.members.filter { it.memberId != uiState.myMemberId }
                            if (candidates.isNotEmpty()) {
                                viewModel.openDialog(DormDialogState.TransferOwner(dorm.dormId, candidates))
                            }
                        },
                        onRequestLeave = {
                            val ownerExtra = if (dorm.myRole == DormRules.ROLE_OWNER) {
                                if (remote.members.size > 1) "你是群主，退出后群主身份将自动顺延给最早入寝的室友。" else "你是最后一位成员，退出后寝室将自动解散。"
                            } else {
                                ""
                            }
                            viewModel.openDialog(
                                DormDialogState.ConfirmAction(
                                    title = "退出寝室「${dorm.dormName}」",
                                    message = "${ownerExtra}退出后将自动清理通过寝室新导入的室友账号，但会完整保留你原本手动扫码添加的本地账号。",
                                    confirmText = "确认退出",
                                    isDestructive = true,
                                    action = DormPendingConfirmAction.LeaveDorm(dorm.dormId)
                                )
                            )
                        },
                        onRequestDissolve = {
                            viewModel.openDialog(
                                DormDialogState.ConfirmAction(
                                    title = "解散寝室「${dorm.dormName}」",
                                    message = "解散后服务端将彻底删除寝室及全部加密数据，全员本地将自动清理寝室新导入的账号（原手动扫码添加的账号仍会保留）。此操作不可撤销。",
                                    confirmText = "确认解散",
                                    isDestructive = true,
                                    action = DormPendingConfirmAction.DissolveDorm(dorm.dormId)
                                )
                            )
                        }
                    )
                }

                activeRemote?.status == DormRules.STATUS_PENDING && pendingReq != null -> {
                    val req = pendingReq
                    DormPendingSection(
                        pendingRequest = req,
                        clockAnchor = uiState.serverClockAnchor,
                        isBusy = uiState.isActionBusy,
                        onRefresh = { viewModel.refresh(isForceFull = true) },
                        onCancelRequest = { requestId ->
                            viewModel.openDialog(
                                DormDialogState.ConfirmAction(
                                    title = "撤回入寝申请",
                                    message = "确定要撤回加入「${req.dormName}」的申请吗？撤回后服务端暂存的密文将立即清空。",
                                    confirmText = "确认撤回",
                                    isDestructive = true,
                                    action = DormPendingConfirmAction.CancelPendingRequest(requestId)
                                )
                            )
                        }
                    )
                }

                else -> {
                    DormLandingSection(
                        serverConfigStatus = uiState.serverConfigStatus,
                        isBusy = uiState.isActionBusy,
                        errorMessage = uiState.errorMessage,
                        clipboardInvite = uiState.clipboardInvite,
                        onAcceptClipboardInvite = { parsed -> viewModel.previewInvite(parsed) },
                        onDismissClipboardInvite = { viewModel.dismissClipboardInvite() },
                        onCreateDorm = { viewModel.openCreateDormDialog() },
                        onScanInvite = { viewModel.openDialog(DormDialogState.ScanInviteQr) },
                        onPasteInvite = { viewModel.openDialog(DormDialogState.PasteInviteLink) },
                        onRetryRefresh = { viewModel.refresh(isForceFull = true) }
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }

        if (isScanningInvite) {
            DormInviteScanOverlay(
                onDismiss = { viewModel.dismissDialog() },
                onInvalidQr = { viewModel.notifyInvalidScanQr() },
                onValidInvite = { parsed ->
                    viewModel.dismissDialog()
                    viewModel.previewInvite(parsed, isWaitForLock = true)
                }
            )
        }
    }

    DormDialogsHost(uiState = uiState, viewModel = viewModel)
}

@Composable
private fun DormInviteScanOverlay(
    onDismiss: () -> Unit,
    onInvalidQr: () -> Unit,
    onValidInvite: (DormSuperLink.ParsedDormInvite) -> Unit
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
                val parsed = DormSuperLink.parseInviteInput(raw)
                if (parsed == null) {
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
                text = "请扫描寝室群主展示的 StarSign SuperLink 邀请二维码",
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
    viewModel: DormViewModel
) {
    when (val dialog = uiState.dialog) {
        DormDialogState.CreateDorm -> CreateDormDialog(
            candidates = uiState.candidateLocalUsers,
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { name, maxMembers, phones ->
                viewModel.createDorm(name, maxMembers, phones)
            }
        )

        is DormDialogState.CreateInvite -> CreateInviteOptionsDialog(
            defaultMaxUses = dialog.defaultMaxUses,
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { ttl, maxUses, requiresApproval ->
                viewModel.createInvite(dialog.dormId, ttl, maxUses, requiresApproval)
            }
        )

        is DormDialogState.ShowInviteQr -> ShowDormInviteQrDialog(
            created = dialog.created,
            dormName = uiState.remoteState?.dorm?.dormName.orEmpty(),
            clockAnchor = uiState.serverClockAnchor,
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onRevoke = { inviteId ->
                val dormId = uiState.remoteState?.dorm?.dormId.orEmpty()
                if (dormId.isNotBlank()) {
                    viewModel.revokeInvite(dormId, inviteId, shouldDismissDialog = true)
                }
            }
        )

        DormDialogState.PasteInviteLink -> PasteDormInviteDialog(
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onParsedInvite = { parsed -> viewModel.previewInvite(parsed) }
        )

        is DormDialogState.PreviewInvite -> PreviewDormInviteDialog(
            preview = dialog.preview,
            clockAnchor = uiState.serverClockAnchor,
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onConfirmJoin = { viewModel.joinByInvite(dialog.parsed) }
        )

        is DormDialogState.SelectLocalRoommates -> SelectLocalRoommatesDialog(
            mode = dialog.mode,
            candidates = uiState.candidateLocalUsers,
            remainingSlots = dialog.remainingSlots,
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { phones ->
                when (dialog.mode) {
                    LocalRoommatePickerMode.PRE_IMPORT -> viewModel.preImportLocalRoommates(dialog.dormId, phones)
                    LocalRoommatePickerMode.NOMINATE -> viewModel.nominateLocalRoommates(dialog.dormId, phones)
                }
            }
        )

        is DormDialogState.EditDormSettings -> EditDormSettingsDialog(
            currentName = dialog.currentName,
            currentMaxMembers = dialog.currentMaxMembers,
            minAllowedMembers = dialog.minAllowedMembers,
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { newName, newMax ->
                viewModel.updateSettings(dormId = dialog.dormId, dormName = newName, maxMembers = newMax)
            }
        )

        is DormDialogState.TransferOwner -> TransferOwnerDialog(
            candidates = dialog.candidates,
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { targetId -> viewModel.transferOwner(dialog.dormId, targetId) }
        )

        is DormDialogState.ConfirmAction -> DormGenericConfirmDialog(
            dialog = dialog,
            isBusy = uiState.isActionBusy,
            errorMessage = uiState.dialogError,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { viewModel.executeConfirmAction(dialog.action) }
        )

        DormDialogState.ScanInviteQr, null -> Unit
    }
}

private fun readPrimaryClipboardTextOrNull(context: Context): String? = runCatching {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    if (!cm.hasPrimaryClip()) return null
    val desc = cm.primaryClipDescription ?: return null
    val hasTextMime = desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
        desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
    if (!hasTextMime) return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    clip.getItemAt(0)?.coerceToText(context)?.toString()
}.getOrNull()
