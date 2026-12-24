/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.photo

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingCloudDriveHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpRequesterPool
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingRecommendHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CameraComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerParams
import org.aquamarine5.brainspark.chaoxingsignfaker.components.OtherUserSelectorComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SignOutRedirectTips
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignOutEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.MediaStorePhotoPicker
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignExecutionEffectHost
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignExecutionStateHolder
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignPrefixTipsBlock
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.dispatchSignExecutionEvent
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.executeSignWithCaptcha
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.resolveOtherUserSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PhotoSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.applySelectionChange
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.LocalAppPreferences
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingPhotoSigner
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSignHandler
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingAnalyser
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.decodePhotoBitmap
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.randomizeStylizeImage
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport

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
    val isAlwaysForceSign = LocalAppPreferences.current.isAlwaysForceSign
    val isSigning = remember { mutableStateOf(false) }
    val signStateHolder = remember { SignExecutionStateHolder() }
    val signExecutionState by signStateHolder.uiState.collectAsState()
    SignExecutionEffectHost(signStateHolder)
    val userSelections = remember { mutableStateListOf(isCurrentAlreadySigned.not()) }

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
                    executeSignWithCaptcha(
                        signer = signer,
                        onRequestCaptcha = onRequestCaptcha
                    ) { captchaValidate ->
                        if (captchaValidate == null) signByClick() else signByClick(captchaValidate)
                    }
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
                            isAlwaysForceSign = isAlwaysForceSign,
                            isBypassChecking = bypassChecking
                        ),
                        signer.getSignInfo()
                    )
                    if (!(isAlwaysForceSign || bypassChecking)) {
                        otherSigner.checkSignStatusThrowException(context)
                    }
                    executeSignWithCaptcha(
                        signer = otherSigner,
                        onRequestCaptcha = onRequestCaptcha
                    ) { captchaValidate ->
                        if (captchaValidate == null) signByClick() else signByClick(captchaValidate)
                    }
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
    val isAlwaysForceSign = LocalAppPreferences.current.isAlwaysForceSign

    val userSelections = remember { mutableStateListOf(isCurrentAlreadySigned.not()) }
    val signStateHolder = remember { SignExecutionStateHolder() }
    val signExecutionState by signStateHolder.uiState.collectAsState()
    SignExecutionEffectHost(signStateHolder)
    var isCamera by remember { mutableStateOf(false) }
    val isSigning = remember { mutableStateOf(false) }
    var isSelfForSign by remember { mutableStateOf(false) }
    val bitmapList by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    val otherUserSessionForSignList = remember { mutableStateListOf<ChaoxingOtherUserSession?>() }
    var bitmapIndexList by remember { mutableStateOf<List<Int>>(emptyList()) }

    val signHandler = remember {
        ChaoxingSignHandler.createWithAndroidContext<List<Bitmap>>(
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
            onSelfSigning = { images ->
                runCatching {
                    val objectId = ChaoxingCloudDriveHelper.uploadImage(
                        ChaoxingHttpClient.instance!!,
                        randomizeStylizeImage(images[0])
                    )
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
                }
            },
            onOtherUserSigning = { images, session, bypassChecking, index ->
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
                            isAlwaysForceSign = isAlwaysForceSign,
                            isBypassChecking = bypassChecking
                        ),
                        signer.getSignInfo()
                    )
                    if (!(isAlwaysForceSign || bypassChecking)) {
                        otherSigner.checkSignStatusThrowException(context)
                    }
                    val objectId = ChaoxingCloudDriveHelper.uploadImage(
                        otherClient,
                        randomizeStylizeImage(images[bitmapIndexList.indexOf(index + 1)])
                    )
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
                        onNavigateToOtherSign = onNavigateToOtherSign
                    )
                },
                onRetrySignAction = { index, session, bypassChecking ->
                    signHandler.retryOtherUserSigning(session, index, bypassChecking)
                },
                userContent = { index ->
                    var isShowDialog by remember { mutableStateOf(false) }
                    val bitmapIndex by remember(index) {
                        derivedStateOf { bitmapIndexList.indexOf(index) }
                    }
                    if (bitmapIndex != -1 && bitmapList.size > bitmapIndex) {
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
                                        bitmapList[bitmapIndex].asImageBitmap(),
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
                            listOf(ChaoxingHttpClient.instance!!.name) +
                                otherUserSessionForSignList.filterNotNull().map { it.name }
                        } else {
                            otherUserSessionForSignList.filterNotNull().map { it.name }
                        }
                    }
                }
                var imageIndex by remember { mutableIntStateOf(0) }
                Column(
                    modifier = Modifier
                        .zIndex(1f)
                        .fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CameraComponent(
                        pictureCount = combinedUserList.size,
                        onNextPhoto = { imageIndex++ },
                        content = {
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
                                Text("拍摄给 ${combinedUserList[imageIndex]} 签到的图片")
                            }
                        }
                    ) { imageList ->
                        isCamera = false
                        signHandler.startSigning(
                            imageList,
                            isSelfForSign,
                            otherUserSessionForSignList,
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
    var isSignSuccess by remember { mutableStateOf(false) }
    var isShowPhotoPicker by remember { mutableStateOf(false) }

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
            if (uri == null) {
                isShowPhotoPicker = false
                return@MediaStorePhotoPicker
            }
            coroutineScope.launch {
                runCatching {
                    val currentHttpClient = ChaoxingHttpClient.instance!!
                    val bitmap = withContext(Dispatchers.IO) {
                        context.contentResolver.decodePhotoBitmap(uri)
                    } ?: throw ChaoxingPhotoSigner.ChaoxingPhotoSignException("无法读取照片")
                    val objectId = randomizeStylizeImage(bitmap).also {
                        bitmap.recycle()
                    }.let { stylized ->
                        ChaoxingCloudDriveHelper.uploadImage(
                            currentHttpClient,
                            stylized
                        ).also { stylized.recycle() }
                    }
                    if (signer.signByImage(objectId)) {
                        onRequestCaptcha(
                            signer to { captchaResult ->
                                captchaResult.onSuccess { resolution ->
                                    signer.signByImage(objectId, resolution.validate)
                                    coroutineScope.launch {
                                        ChaoxingRecommendHelper.recordRecommendEvent(
                                            context,
                                            destination.classId,
                                            destination.courseId,
                                            ChaoxingHttpClient.instance!!
                                        )
                                    }
                                    isSignSuccess = true
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                }.onFailure {
                                    it.snackbarReport(
                                        snackbarHost,
                                        coroutineScope,
                                        "验证码校验错误",
                                        hapticFeedback
                                    )
                                }
                            }
                        )
                    } else {
                        isSignSuccess = true
                    }
                    ChaoxingAnalyser.onPhotoSignEvent(context)
                }.onFailure {
                    it.snackbarReport(
                        snackbarHost,
                        coroutineScope,
                        "签到失败",
                        hapticFeedback
                    )
                }
                isShowPhotoPicker = false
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
                    SignOutRedirectTips(signOutEntity) { destination ->
                        onNavigateToOtherSign(destination)
                    }
                }
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isShowPhotoPicker = true
                }) {
                    Text("选择图片")
                }
            }
        }
    }
}
