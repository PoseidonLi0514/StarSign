/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.sign.photo

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.starsign.app.R
import io.starsign.app.api.ChaoxingCloudDriveHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingHttpRequesterPool
import io.starsign.app.api.ChaoxingRecommendHelper
import io.starsign.app.components.CameraComponent
import io.starsign.app.components.CaptchaHandlerParams
import io.starsign.app.components.OtherUserSelectorComponent
import io.starsign.app.components.SignOutRedirectTips
import io.starsign.app.components.SnackbarAlertDialog
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.entity.ChaoxingSignInput
import io.starsign.app.entity.ChaoxingSignOutEntity
import io.starsign.app.entity.SignDestination
import io.starsign.app.feature.sign.MediaStorePhotoPicker
import io.starsign.app.feature.sign.SignExecutionEffectHost
import io.starsign.app.feature.sign.SignExecutionStateHolder
import io.starsign.app.feature.sign.SignPrefixTipsBlock
import io.starsign.app.feature.sign.dispatchSignExecutionEvent
import io.starsign.app.feature.sign.executeSignWithCaptcha
import io.starsign.app.feature.sign.resolveOtherUserSignInput
import io.starsign.app.feature.sign.verifySelfBeforeCloneSignIfNeeded
import io.starsign.app.screen.PhotoSignDestination
import io.starsign.app.screen.applySelectionChange
import io.starsign.app.shell.LocalAppPreferences
import io.starsign.app.signer.ChaoxingPhotoSigner
import io.starsign.app.signer.ChaoxingSignHandler
import io.starsign.app.utilities.ChaoxingAnalyser
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.checkPredictable
import io.starsign.app.utilities.decodePhotoBitmap
import io.starsign.app.utilities.randomizeStylizeImage
import io.starsign.app.utilities.scaleDownToMaxDimension
import io.starsign.app.utilities.snackbarReport

/**
 * 普通点击签到（无需拍照）内容区。
 */
@Composable
fun PhotoClickSignContent(
    destination: PhotoSignDestination,
    signInput: ChaoxingSignInput,
    signer: ChaoxingPhotoSigner,
    signOutEntity: ChaoxingSignOutEntity?,
    isCurrentAlreadySigned: Boolean,
    onRequestCaptcha: (CaptchaHandlerParams<ChaoxingPhotoSigner>) -> Unit,
    onNavigateToOtherSign: (SignDestination) -> Unit,
    onNavigateToOtherUser: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val latestAlwaysForceSign by rememberUpdatedState(LocalAppPreferences.current.isAlwaysForceSign)
    val isSigning = remember { mutableStateOf(false) }
    val signStateHolder = remember { SignExecutionStateHolder() }
    val signExecutionState by signStateHolder.uiState.collectAsState()
    SignExecutionEffectHost(signStateHolder)
    val userSelections = remember {
        mutableStateListOf(!destination.isCloneSession && !isCurrentAlreadySigned)
    }

    val signHandler = remember {
        ChaoxingSignHandler.createWithAndroidContext<Unit>(
            context = context,
            signEndTime = destination.endTime,
            isTargetSucceeded = signStateHolder::isTargetSucceeded,
            hasAnySucceeded = signStateHolder::hasAnySucceeded,
            onEvent = { event ->
                dispatchSignExecutionEvent(
                    event = event,
                    stateHolder = signStateHolder,
                    context = context,
                    onSelectionChange = userSelections::applySelectionChange,
                    onAllSigningFinished = { isSigning.value = false }
                )
            },
            onSelfSigning = {
                runCatching {
                    verifySelfBeforeCloneSignIfNeeded(
                        signer = signer,
                        context = context,
                        isCloneSession = destination.isCloneSession,
                        isAlwaysForceSign = latestAlwaysForceSign
                    )
                    executeSignWithCaptcha(
                        signer = signer,
                        onRequestCaptcha = onRequestCaptcha
                    ) { captchaValidate ->
                        if (captchaValidate == null) signByClick() else signByClick(captchaValidate)
                    }
                }.onFailure {
                    if (it is CancellationException) throw it
                }
            },
            onOtherUserSigning = { _, session, bypassChecking, _ ->
                runCatching {
                    val otherClient = ChaoxingHttpRequesterPool.getRequester(
                        context,
                        session.phoneNumber
                    )
                    val otherSigner = ChaoxingPhotoSigner(
                        otherClient,
                        resolveOtherUserSignInput(
                            client = otherClient,
                            signInput = signInput,
                            isAlwaysForceSign = latestAlwaysForceSign,
                            isBypassChecking = bypassChecking
                        ),
                        signer.getSignInfo()
                    )
                    if (!(latestAlwaysForceSign || bypassChecking)) {
                        otherSigner.checkSignStatusThrowException(context)
                    }
                    executeSignWithCaptcha(
                        signer = otherSigner,
                        onRequestCaptcha = onRequestCaptcha
                    ) { captchaValidate ->
                        if (captchaValidate == null) signByClick() else signByClick(captchaValidate)
                    }
                }.onFailure {
                    if (it is CancellationException) throw it
                }
            },
            onSigningFinished = { _, _, isOtherUser ->
                coroutineScope.launch {
                    ChaoxingAnalyser.onClickSignEvent(context, isOtherUser)
                }
            }
        )
    }

    Column(modifier = Modifier.padding(8.dp, 4.dp, 8.dp, 0.dp)) {
        OtherUserSelectorComponent(
            navToOtherUser = onNavigateToOtherUser,
            signStatuses = signExecutionState.statuses,
            onInitializeSignStatuses = signStateHolder::initializeStatuses,
            onMarkRetrying = signStateHolder::markRetrying,
            onClearObsoleteSession = signStateHolder::clearObsoleteSession,
            isCurrentAlreadySigned = isCurrentAlreadySigned,
            userSelections = userSelections.toList(),
            onSelectionsChange = userSelections::applySelectionChange,
            isSigning = isSigning,
            prefixTipsContent = {
                SignPrefixTipsBlock(
                    isOldSignVersion = destination.isOldSignVersion,
                    signOutEntity = signOutEntity,
                    startTime = destination.startTime,
                    endTime = destination.endTime,
                    isLate = destination.isLate,
                    isCloneSession = destination.isCloneSession,
                    onNavigateToOtherSign = onNavigateToOtherSign
                )
            },
            isCloneSession = destination.isCloneSession,
            onRetrySignAction = { index, session, bypassChecking ->
                signHandler.retryOtherUserSigning(session, index, bypassChecking)
            }
        ) { isSelf, otherUserSessionList, _ ->
            isSigning.value = true
            signHandler.startSigning(Unit, isSelf, otherUserSessionList, coroutineScope)
        }
    }
}

/**
 * 多人拍照/多图签到内容区。
 */
@Composable
fun MultiUserPhotoSignContent(
    destination: PhotoSignDestination,
    signInput: ChaoxingSignInput,
    signer: ChaoxingPhotoSigner,
    signOutEntity: ChaoxingSignOutEntity?,
    isCurrentAlreadySigned: Boolean,
    isActive: Boolean,
    onRequestCaptcha: (CaptchaHandlerParams<ChaoxingPhotoSigner>) -> Unit,
    onBackToModeSelector: () -> Unit,
    onNavigateToOtherSign: (SignDestination) -> Unit,
    onNavigateToOtherUser: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val hapticFeedback = LocalHapticFeedback.current
    val latestAlwaysForceSign by rememberUpdatedState(LocalAppPreferences.current.isAlwaysForceSign)

    val userSelections = remember {
        mutableStateListOf(!destination.isCloneSession && !isCurrentAlreadySigned)
    }
    val signStateHolder = remember { SignExecutionStateHolder() }
    val signExecutionState by signStateHolder.uiState.collectAsState()
    SignExecutionEffectHost(signStateHolder)
    var isCamera by remember { mutableStateOf(false) }
    val isSigning = remember { mutableStateOf(false) }
    var isSelfForSign by remember { mutableStateOf(false) }
    // 按目标行下标（0=本人，index+1=代签用户）持久缓存本页拍摄的底图，支持多图预览与跨批单行重试
    val userPhotoBitmaps = remember { mutableStateMapOf<Int, Bitmap>() }
    val otherUserSessionForSignList = remember { mutableStateListOf<ChaoxingOtherUserSession?>() }
    var bitmapIndexList by remember { mutableStateOf<List<Int>>(emptyList()) }

    DisposableEffect(Unit) {
        onDispose {
            userPhotoBitmaps.values.forEach { bitmap ->
                if (!bitmap.isRecycled) {
                    runCatching { bitmap.recycle() }
                }
            }
            userPhotoBitmaps.clear()
        }
    }

    val signHandler = remember {
        ChaoxingSignHandler.createWithAndroidContext<Unit>(
            context = context,
            signEndTime = destination.endTime,
            isTargetSucceeded = signStateHolder::isTargetSucceeded,
            hasAnySucceeded = signStateHolder::hasAnySucceeded,
            onEvent = { event ->
                dispatchSignExecutionEvent(
                    event = event,
                    stateHolder = signStateHolder,
                    context = context,
                    onSelectionChange = userSelections::applySelectionChange,
                    onAllSigningFinished = { isSigning.value = false }
                )
            },
            onSelfSigning = {
                runCatching {
                    val selfClient = ChaoxingHttpClient.instance
                        ?: throw ChaoxingPredictableException("当前未登录")
                    verifySelfBeforeCloneSignIfNeeded(
                        signer = signer,
                        context = context,
                        isCloneSession = destination.isCloneSession,
                        isAlwaysForceSign = latestAlwaysForceSign
                    )
                    val sourceBitmap = userPhotoBitmaps[0]
                    checkPredictable(sourceBitmap != null && !sourceBitmap.isRecycled) {
                        "未找到本人的签到照片，请重新拍摄"
                    }
                    val stylized = randomizeStylizeImage(sourceBitmap)
                    val objectId = try {
                        ChaoxingCloudDriveHelper.uploadImage(selfClient, stylized)
                    } finally {
                        if (stylized !== sourceBitmap && !stylized.isRecycled) {
                            stylized.recycle()
                        }
                    }
                    executeSignWithCaptcha(
                        signer = signer,
                        onRequestCaptcha = onRequestCaptcha
                    ) { captchaValidate ->
                        if (captchaValidate == null) {
                            signByImage(objectId)
                        } else {
                            signByImage(objectId, captchaValidate)
                        }
                    }
                }.onFailure {
                    if (it is CancellationException) throw it
                }
            },
            onOtherUserSigning = { _, session, bypassChecking, index ->
                runCatching {
                    val otherClient = ChaoxingHttpRequesterPool.getRequester(
                        context,
                        session.phoneNumber
                    )
                    val otherSigner = ChaoxingPhotoSigner(
                        otherClient,
                        resolveOtherUserSignInput(
                            client = otherClient,
                            signInput = signInput,
                            isAlwaysForceSign = latestAlwaysForceSign,
                            isBypassChecking = bypassChecking
                        ),
                        signer.getSignInfo()
                    )
                    if (!(latestAlwaysForceSign || bypassChecking)) {
                        otherSigner.checkSignStatusThrowException(context)
                    }
                    val sourceBitmap = userPhotoBitmaps[index + 1]
                    checkPredictable(sourceBitmap != null && !sourceBitmap.isRecycled) {
                        "未找到 ${session.name} 的签到照片，请重新拍摄"
                    }
                    val stylized = randomizeStylizeImage(sourceBitmap)
                    val objectId = try {
                        ChaoxingCloudDriveHelper.uploadImage(otherClient, stylized)
                    } finally {
                        if (stylized !== sourceBitmap && !stylized.isRecycled) {
                            stylized.recycle()
                        }
                    }
                    executeSignWithCaptcha(
                        signer = otherSigner,
                        onRequestCaptcha = onRequestCaptcha
                    ) { captchaValidate ->
                        if (captchaValidate == null) {
                            signByImage(objectId)
                        } else {
                            signByImage(objectId, captchaValidate)
                        }
                    }
                }.onFailure {
                    if (it is CancellationException) throw it
                }
            },
            onSigningFinished = { _, _, isOtherUser ->
                coroutineScope.launch {
                    ChaoxingAnalyser.onPhotoSignEvent(context, isOtherUser)
                }
            }
        )
    }

    BackHandler(isActive && !isCamera) {
        onBackToModeSelector()
    }

    Box(
        modifier = Modifier
            .zIndex(0f)
            .fillMaxSize()
    ) {
        Column(modifier = Modifier.padding(8.dp, 4.dp, 8.dp, 0.dp)) {
            OtherUserSelectorComponent(
                navToOtherUser = onNavigateToOtherUser,
                signStatuses = signExecutionState.statuses,
                onInitializeSignStatuses = signStateHolder::initializeStatuses,
                onMarkRetrying = signStateHolder::markRetrying,
                onClearObsoleteSession = signStateHolder::clearObsoleteSession,
                isCloneSession = destination.isCloneSession,
                isCurrentAlreadySigned = isCurrentAlreadySigned,
                userSelections = userSelections.toList(),
                onSelectionsChange = userSelections::applySelectionChange,
                isSigning = isSigning,
                prefixTipsContent = {
                    SignPrefixTipsBlock(
                        isOldSignVersion = destination.isOldSignVersion,
                        signOutEntity = signOutEntity,
                        startTime = destination.startTime,
                        endTime = destination.endTime,
                        isLate = destination.isLate,
                        isCloneSession = destination.isCloneSession,
                        onNavigateToOtherSign = onNavigateToOtherSign
                    )
                },
                onRetrySignAction = { index, session, bypassChecking ->
                    signHandler.retryOtherUserSigning(session, index, bypassChecking)
                },
                userContent = { index ->
                    var isShowDialog by remember { mutableStateOf(false) }
                    val previewBitmap = userPhotoBitmaps[index]?.takeIf { !it.isRecycled }
                    if (previewBitmap != null) {
                        IconButton(onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            isShowDialog = true
                        }) {
                            Icon(painterResource(R.drawable.ic_image), null)
                        }
                        if (isShowDialog) {
                            SnackbarAlertDialog(
                                onDismissRequest = { isShowDialog = false },
                                confirmButton = {
                                    Button(onClick = {
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.ContextClick
                                        )
                                        isShowDialog = false
                                    }) {
                                        Text("关闭")
                                    }
                                },
                                text = { _ ->
                                    Image(
                                        previewBitmap.asImageBitmap(),
                                        null,
                                        modifier = Modifier
                                            .fillMaxHeight(0.5f)
                                            .padding(4.dp, 0.dp)
                                    )
                                }
                            )
                        }
                    }
                }
            ) { isSelf, otherUserSessionList, indexList ->
                isSelfForSign = isSelf
                isSigning.value = true
                otherUserSessionForSignList.clear()
                otherUserSessionForSignList.addAll(otherUserSessionList)
                bitmapIndexList = indexList
                isCamera = true
            }
        }
        Column(
            modifier = Modifier
                .zIndex(1f)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AnimatedVisibility(
                isCamera,
                enter = slideInHorizontally(
                    initialOffsetX = { it },
                    animationSpec = tween(300)
                ),
                exit = slideOutHorizontally(
                    animationSpec = tween(400),
                    targetOffsetX = { (it * 1.5).toInt() }
                )
            ) {
                BackHandler(isCamera) {
                    isSigning.value = false
                    isCamera = false
                }
                val combinedUserList by remember {
                    derivedStateOf {
                        if (isSelfForSign) {
                            listOf(ChaoxingHttpClient.instance?.name ?: "本人") +
                                otherUserSessionForSignList.filterNotNull().map { it.name }
                        } else {
                            otherUserSessionForSignList.filterNotNull().map { it.name }
                        }
                    }
                }
                var imageIndex by remember(combinedUserList) { mutableIntStateOf(0) }
                Column(
                    modifier = Modifier
                        .zIndex(1f)
                        .fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CameraComponent(
                        pictureCount = combinedUserList.size.coerceAtLeast(1),
                        onNextPhoto = {
                            if (combinedUserList.isNotEmpty()) {
                                imageIndex = (imageIndex + 1).coerceAtMost(combinedUserList.lastIndex)
                            }
                        },
                        content = {
                            val currentUserName = combinedUserList.getOrNull(imageIndex)
                                ?: combinedUserList.lastOrNull()
                                ?: ""
                            Row(
                                modifier = Modifier
                                    .animateContentSize()
                                    .background(Color(0x88888888), RoundedCornerShape(14.dp))
                                    .border(
                                        BorderStroke(2.dp, Color(0xFF444444)),
                                        RoundedCornerShape(14.dp)
                                    )
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text("拍摄给 $currentUserName 签到的图片")
                            }
                        }
                    ) { imageList ->
                        isCamera = false
                        val pairCount = minOf(bitmapIndexList.size, imageList.size)
                        for (i in 0 until pairCount) {
                            val statusIndex = bitmapIndexList[i]
                            val newBitmap = imageList[i]
                            val previous = userPhotoBitmaps.put(statusIndex, newBitmap)
                            if (previous != null && previous !== newBitmap && !previous.isRecycled) {
                                runCatching { previous.recycle() }
                            }
                        }
                        // 回收超出目标数的多余照片（若有）
                        for (i in pairCount until imageList.size) {
                            val extra = imageList[i]
                            if (!extra.isRecycled) runCatching { extra.recycle() }
                        }
                        signHandler.startSigning(
                            Unit,
                            isSelfForSign,
                            otherUserSessionForSignList.toList(),
                            coroutineScope
                        )
                    }
                }
            }
        }
    }
}

/**
 * 单人为自己图库选图签到内容区。
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun SingleSelfPhotoSignContent(
    destination: PhotoSignDestination,
    signer: ChaoxingPhotoSigner,
    signOutEntity: ChaoxingSignOutEntity?,
    isActive: Boolean,
    onRequestCaptcha: (CaptchaHandlerParams<ChaoxingPhotoSigner>) -> Unit,
    onBackToModeSelector: () -> Unit,
    onNavigateToOtherSign: (SignDestination) -> Unit,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current
    val hapticFeedback = LocalHapticFeedback.current
    val latestAlwaysForceSign by rememberUpdatedState(LocalAppPreferences.current.isAlwaysForceSign)
    var isSignSuccess by remember { mutableStateOf(false) }
    var isShowPhotoPicker by remember { mutableStateOf(false) }
    var isUploadingOrSigning by remember { mutableStateOf(false) }

    BackHandler(isActive) {
        onBackToModeSelector()
    }

    val isNeedPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
    val permissionState = if (isNeedPermission) {
        rememberMultiplePermissionsState(listOf(Manifest.permission.READ_EXTERNAL_STORAGE))
    } else {
        null
    }

    if (isNeedPermission && permissionState?.allPermissionsGranted != true) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("请授予应用读取图片权限")
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    permissionState?.launchMultiplePermissionRequest()
                },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text("授予")
            }
        }
        return
    }

    if (isShowPhotoPicker) {
        MediaStorePhotoPicker { uri ->
            isShowPhotoPicker = false
            if (uri == null || isUploadingOrSigning) {
                return@MediaStorePhotoPicker
            }
            isUploadingOrSigning = true
            coroutineScope.launch {
                try {
                    runCatching {
                        val currentHttpClient = ChaoxingHttpClient.instance
                            ?: throw ChaoxingPredictableException("当前未登录")
                        verifySelfBeforeCloneSignIfNeeded(
                            signer = signer,
                            context = context,
                            isCloneSession = destination.isCloneSession,
                            isAlwaysForceSign = latestAlwaysForceSign
                        )
                        val bitmap = withContext(Dispatchers.IO) {
                            context.contentResolver.decodePhotoBitmap(uri)
                                ?.scaleDownToMaxDimension()
                        } ?: throw ChaoxingPhotoSigner.ChaoxingPhotoSignException("无法读取照片")
                        val stylized = try {
                            randomizeStylizeImage(bitmap)
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                        val objectId = try {
                            ChaoxingCloudDriveHelper.uploadImage(currentHttpClient, stylized)
                        } finally {
                            if (!stylized.isRecycled) stylized.recycle()
                        }
                        executeSignWithCaptcha(
                            signer = signer,
                            onRequestCaptcha = onRequestCaptcha
                        ) { captchaValidate ->
                            if (captchaValidate == null) {
                                signByImage(objectId)
                            } else {
                                signByImage(objectId, captchaValidate)
                            }
                        }
                        coroutineScope.launch {
                            runCatching {
                                ChaoxingRecommendHelper.recordRecommendEvent(
                                    context,
                                    destination.classId,
                                    destination.courseId,
                                    currentHttpClient
                                )
                            }.onFailure {
                                if (it is CancellationException) throw it
                            }
                        }
                        ChaoxingAnalyser.onPhotoSignEvent(context)
                        isSignSuccess = true
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                    }.onFailure {
                        it.snackbarReport(
                            snackbarHost,
                            coroutineScope,
                            "签到失败",
                            hapticFeedback
                        )
                    }
                } finally {
                    isUploadingOrSigning = false
                }
            }
        }
    }

    Crossfade(isSignSuccess) { succeeded ->
        if (succeeded) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(painterResource(R.drawable.ic_check_px80), "")
                Text("签到成功")
                Button(onClick = onNavigateBack) {
                    Text("返回")
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (signOutEntity != null) {
                    SignOutRedirectTips(
                        signOutEntity,
                        isCloneSession = destination.isCloneSession
                    ) { destination ->
                        onNavigateToOtherSign(destination)
                    }
                }
                Button(
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        isShowPhotoPicker = true
                    },
                    enabled = !isUploadingOrSigning
                ) {
                    Text(if (isUploadingOrSigning) "签到中..." else "选择图片")
                }
            }
        }
    }
}
