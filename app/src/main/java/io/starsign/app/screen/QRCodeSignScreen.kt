/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.screen

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.google.mlkit.vision.barcode.common.Barcode
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import io.starsign.app.R
import io.starsign.app.api.ChaoxingAccountHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingHttpRequesterPool
import io.starsign.app.api.ChaoxingOtherUserHelper.getSessionPuid
import io.starsign.app.components.CaptchaHandlerDialog
import io.starsign.app.components.CaptchaHandlerParams
import io.starsign.app.components.CommonCardTip
import io.starsign.app.components.FaceRecognitionNewFeatureTips
import io.starsign.app.components.OldSignVersionWarningTips
import io.starsign.app.components.OtherUserSelectorComponent
import io.starsign.app.components.SaveFaceImagesDialog
import io.starsign.app.components.SignOutRedirectTips
import io.starsign.app.components.SignPotentialWarningTips
import io.starsign.app.components.cloneSessionGuard
import io.starsign.app.components.httpClientGuard
import io.starsign.app.data.location.LocationRepository
import io.starsign.app.data.settings.AppTooltipKey
import io.starsign.app.data.settings.TooltipRepository
import io.starsign.app.data.settings.isLearnt
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.entity.ChaoxingLocationSignEntity
import io.starsign.app.entity.ChaoxingLocationTighteningTracker
import io.starsign.app.entity.ChaoxingQRCodeParseResult
import io.starsign.app.entity.ChaoxingSignActivityEntity
import io.starsign.app.entity.ChaoxingSignOutEntity
import io.starsign.app.entity.SignDestination
import io.starsign.app.feature.sign.SignActivityPreloadResult
import io.starsign.app.feature.sign.SignActivityStageScaffold
import io.starsign.app.feature.sign.SignExecutionEffectHost
import io.starsign.app.feature.sign.SignExecutionStateHolder
import io.starsign.app.feature.sign.SignFaceCaptureOverlay
import io.starsign.app.feature.sign.SignLocationPickerOverlay
import io.starsign.app.feature.sign.dispatchSignExecutionEvent
import io.starsign.app.feature.sign.executeSignWithCaptcha
import io.starsign.app.feature.sign.executeWithLocationTightening
import io.starsign.app.feature.sign.prepareStoredFaceRecognitionImages
import io.starsign.app.feature.sign.qrcode.QRCodeContinuousQueueUiState
import io.starsign.app.feature.sign.qrcode.QRCodeSignLocationSuffix
import io.starsign.app.feature.sign.qrcode.QRCodeSignScanOverlay
import io.starsign.app.feature.sign.resolveOrUploadFaceImageObjectId
import io.starsign.app.feature.sign.resolveOtherUserSignInput
import io.starsign.app.feature.sign.verifySelfBeforeCloneSignIfNeeded
import io.starsign.app.navigation.toSignInput
import io.starsign.app.shell.LocalAppPreferences
import io.starsign.app.signer.ChaoxingQRCodeSigner
import io.starsign.app.signer.ChaoxingSignHandler
import io.starsign.app.utilities.ChaoxingAnalyser
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.logUnexpectedError
import io.starsign.app.utilities.rememberFaceRecognitionData
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

@Serializable
data class QRCodeSignDestination(
    override val activeId: Long,
    override val classId: Int,
    override val courseId: Long,
    val extContent: String,
    val startTime: Long?,
    override val endTime: Long?,
    val isLate: Boolean,
    override val isCloneSession: Boolean,
    override val isOldSignVersion: Boolean = false,
    override val chatId: Long? = null,
    val staticQRCode: String? = null
) : SignDestination {
    companion object {
        fun parseFromSignActivityEntity(
            activityEntity: ChaoxingSignActivityEntity,
            isLate: Boolean,
            isCloneSession: Boolean
        ): QRCodeSignDestination {
            return QRCodeSignDestination(
                activityEntity.id,
                activityEntity.course.classId,
                activityEntity.course.courseId,
                activityEntity.ext,
                activityEntity.startTime,
                activityEntity.endTime,
                isLate,
                isCloneSession
            )
        }
    }
}

private data class QRCodeSignPreloadPayload(
    val isMapRequired: Boolean,
    val isFaceRequired: Boolean,
    val signOutData: ChaoxingSignOutEntity?
)

@Composable
fun QRCodeSignScreen(
    destination: QRCodeSignDestination,
    navToOtherUser: () -> Unit,
    navToOtherSign: (SignDestination) -> Unit,
    navBack: () -> Unit
) {
    if (!cloneSessionGuard(destination.isCloneSession, onCloneInvalid = navBack)) return
    val client = httpClientGuard(onNavigateBack = navBack) ?: return
    val coroutineScope = rememberCoroutineScope()
    val signInput = remember(destination) { destination.toSignInput() }
    val signer = remember(client, signInput) { ChaoxingQRCodeSigner(client, signInput) }
    val context = LocalContext.current
    val currentUserEntity = ChaoxingHttpClient.instance?.userEntity
    val snackbarHost = LocalSnackbarHostState.current
    val appPreferences = LocalAppPreferences.current
    val isDevelopedMode = appPreferences.isDevelopedMode
    val latestAlwaysForceSign by rememberUpdatedState(appPreferences.isAlwaysForceSign)
    val hapticFeedback = LocalHapticFeedback.current
    val locationRepository = remember(context) { LocationRepository(context.chaoxingDataStore) }
    val tooltipRepository = remember(context) { TooltipRepository(context.chaoxingDataStore) }

    val isSigning = remember { mutableStateOf(false) }
    var captchaValidateParams by remember {
        mutableStateOf<CaptchaHandlerParams<ChaoxingQRCodeSigner>>(null)
    }
    captchaValidateParams?.let { (captchaSigner, onResult) ->
        CaptchaHandlerDialog(
            captchaSigner,
            onResult,
            onDismiss = { captchaValidateParams = null }
        )
    }
    val faceRecognitionData = rememberFaceRecognitionData()
    val isDisplayFaceRecognitionImageNewFeatureTips = remember { mutableStateOf(false) }
    val isDisplayQRCodeKeepScanningNewFeatureTips = remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val learnt = tooltipRepository.readLearntTooltips()
        isDisplayFaceRecognitionImageNewFeatureTips.value =
            !learnt.isLearnt(AppTooltipKey.SAVE_FACE_RECOGNITION_IMAGES_TO_LOCAL)
        isDisplayQRCodeKeepScanningNewFeatureTips.value =
            !learnt.isLearnt(AppTooltipKey.QRCODE_SUPPORT_KEEP_SCANNING)
    }

    SignActivityStageScaffold(
        startTime = destination.startTime,
        endTime = destination.endTime,
        isLate = destination.isLate,
        onNavigateBack = navBack,
        loadActivity = {
            val activeSigner = if (destination.isCloneSession) {
                ChaoxingQRCodeSigner(ChaoxingHttpClient.cloneInstance!!, signInput)
            } else {
                signer
            }
            val isFaceRequired = activeSigner.isFaceRequired()
            val status = activeSigner.preSign(context)
            val (qrDetail, signOutData) = activeSigner.getQRCodeSignInfo()
            SignActivityPreloadResult(
                status = status,
                payload = QRCodeSignPreloadPayload(
                    isMapRequired = qrDetail.isPositionRequired,
                    isFaceRequired = isFaceRequired,
                    signOutData = signOutData
                )
            )
        }
    ) { payload, isCurrentAlreadySigned ->
        val isFaceRequired = payload.isFaceRequired
        val isMapRequired = payload.isMapRequired
        var isSelfForSign by remember { mutableStateOf(false) }
        var isQRCodeScanning by remember { mutableStateOf(false) }
        val isQRCodeScanPause = remember { mutableStateOf(false) }
        val isQRCodeParsing = remember { mutableStateOf(false) }
        var isQRCodeIllegal by remember { mutableStateOf(false) }
        var isMapGetting by remember { mutableStateOf(false) }
        var qrcodeIllegalText by remember { mutableStateOf("二维码不合法") }
        var signUserList by remember {
            mutableStateOf<List<ChaoxingOtherUserSession?>>(emptyList())
        }
        var queueState by remember { mutableStateOf(QRCodeContinuousQueueUiState()) }
        var latestEnc by remember { mutableStateOf<ChaoxingQRCodeParseResult?>(null) }
        var expiredEnc by remember { mutableStateOf<String?>(null) }
        var lastExpiredPromptTimeMs by remember { mutableLongStateOf(0L) }
        var encWaiter by remember {
            mutableStateOf<CancellableContinuation<ChaoxingQRCodeParseResult>?>(null)
        }
        var continuousJob by remember { mutableStateOf<Job?>(null) }
        var avatarLoadJob by remember { mutableStateOf<Job?>(null) }
        var pendingAutoSignAction by remember { mutableStateOf<(() -> Unit)?>(null) }
        var getQRCodeContinuation by remember {
            mutableStateOf<CancellableContinuation<ChaoxingQRCodeParseResult>?>(null)
        }
        var locationData by remember { mutableStateOf<ChaoxingLocationSignEntity?>(null) }
        val locationTighteningTracker = remember { ChaoxingLocationTighteningTracker() }
        LaunchedEffect(Unit) {
            locationData = locationRepository.readClassSelectedLocation(destination.classId)
        }
        var illegalPromptResetJob by remember { mutableStateOf<Job?>(null) }
        val userSelections = remember {
            mutableStateListOf(!destination.isCloneSession && !isCurrentAlreadySigned)
        }
        val signStateHolder = remember { SignExecutionStateHolder() }
        val signExecutionState by signStateHolder.uiState.collectAsState()
        SignExecutionEffectHost(signStateHolder)

        var isFaceImageCaptured by remember { mutableStateOf(false) }
        var showFaceSaveDialog by remember { mutableStateOf(false) }
        if (showFaceSaveDialog) {
            SaveFaceImagesDialog(
                faceRecognitionData,
                signUserList
            ) {
                showFaceSaveDialog = false
            }
        }

        fun reportQRCodeExpiredTips() {
            lastExpiredPromptTimeMs = System.currentTimeMillis()
            isQRCodeIllegal = true
            qrcodeIllegalText = "二维码已过期"
            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
            illegalPromptResetJob?.cancel()
            illegalPromptResetJob = coroutineScope.launch {
                delay(1.seconds)
                isQRCodeIllegal = false
            }
        }

        fun logQrCodeParseError(throwable: Throwable) {
            throwable.printStackTrace()
            val parseException = throwable as? ChaoxingQRCodeSigner.QRCodeParseException
            if (parseException == null) {
                throwable.logUnexpectedError()
            } else {
                if (isDevelopedMode) {
                    snackbarHost.displaySnackbar(parseException.rawValue, coroutineScope)
                }
                Log.w("ChaoxingQRCodeSigner", parseException.rawValue)
            }
        }

        val signHandler = remember(isFaceRequired) {
            ChaoxingSignHandler.createWithAndroidContext<ChaoxingQRCodeParseResult>(
                context = context,
                signEndTime = destination.endTime,
                isTargetSucceeded = signStateHolder::isTargetSucceeded,
                hasAnySucceeded = locationTighteningTracker::isCurrentLocationConfirmedValid,
                onEvent = { event ->
                    dispatchSignExecutionEvent(
                        event = event,
                        stateHolder = signStateHolder,
                        context = context,
                        onSelectionChange = userSelections::applySelectionChange,
                        faceRecognitionData = faceRecognitionData.takeIf { isFaceRequired },
                        onCurrentTargetChanged = { target ->
                            queueState = queueState.copy(currentTarget = target)
                        },
                        onAllSigningFinished = { isSuccessful ->
                            isSigning.value = false
                            if (queueState.isActive) {
                                queueState = queueState.copy(
                                    isActive = false,
                                    currentTarget = null
                                )
                                isQRCodeScanning = false
                                isQRCodeScanPause.value = true
                                isQRCodeParsing.value = false
                                encWaiter?.cancel()
                                encWaiter = null
                            }
                            if (isSuccessful && faceRecognitionData.newImagePhones.isNotEmpty()) {
                                showFaceSaveDialog = true
                            }
                        }
                    )
                },
                signTimeSpan = ChaoxingSignHandler.SHORT_SIGN_TIME_SPAN,
                getSignRealtimeParameter = {
                    val staticQRCode = destination.staticQRCode
                    if (staticQRCode != null) {
                        ChaoxingQRCodeParseResult(destination.activeId, staticQRCode, null)
                    } else {
                        suspendCancellableCoroutine { continuation ->
                            getQRCodeContinuation?.cancel()
                            getQRCodeContinuation = continuation
                            continuation.invokeOnCancellation {
                                if (getQRCodeContinuation === continuation) {
                                    getQRCodeContinuation = null
                                }
                            }
                            isQRCodeScanPause.value = false
                            isQRCodeParsing.value = false
                            isQRCodeScanning = true
                        }
                    }
                },
                onSelfSigning = { value ->
                    val selfClient = ChaoxingHttpClient.instance!!
                    executeWithLocationTightening(
                        phoneNumber = selfClient.phoneNumber,
                        currentLocation = locationData,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { locationData = null },
                        isLocationRequired = isMapRequired,
                        onFailureExtra = { throwable ->
                            if (throwable is ChaoxingQRCodeSigner.QRCodeExpiredException && queueState.isActive) {
                                expiredEnc = value.enc
                                withContext(Dispatchers.Main) {
                                    reportQRCodeExpiredTips()
                                }
                            }
                        }
                    ) { locationSnapshot ->
                        verifySelfBeforeCloneSignIfNeeded(
                            signer = signer,
                            context = context,
                            isCloneSession = destination.isCloneSession,
                            isAlwaysForceSign = latestAlwaysForceSign
                        )
                        val faceImageObjectId = if (isFaceRequired) {
                            resolveOrUploadFaceImageObjectId(
                                client = selfClient,
                                phoneNumber = selfClient.phoneNumber,
                                displayName = null,
                                faceRecognitionData = faceRecognitionData
                            )
                        } else {
                            null
                        }
                        executeSignWithCaptcha(
                            signer = signer,
                            onRequestCaptcha = { captchaValidateParams = it }
                        ) { captchaValidate ->
                            if (captchaValidate == null) {
                                sign(value, locationSnapshot, faceImageObjectId, context)
                            } else {
                                sign(
                                    value,
                                    locationSnapshot,
                                    faceImageObjectId,
                                    context,
                                    captchaValidate
                                )
                            }
                        }
                    }
                },
                onSigningFinished = { _, _, isOtherUser ->
                    coroutineScope.launch {
                        ChaoxingAnalyser.onQRCodeSignEvent(context, isOtherUser)
                    }
                    locationData?.let { saved ->
                        coroutineScope.launch(Dispatchers.IO) {
                            locationRepository.saveClassSelectedLocation(destination.classId, saved)
                        }
                    }
                },
                onOtherUserSigning = { value, session, bypassChecking, _ ->
                    executeWithLocationTightening(
                        phoneNumber = session.phoneNumber,
                        currentLocation = locationData,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { locationData = null },
                        isLocationRequired = isMapRequired,
                        onFailureExtra = { throwable ->
                            if (throwable is ChaoxingQRCodeSigner.QRCodeExpiredException && queueState.isActive) {
                                expiredEnc = value.enc
                                withContext(Dispatchers.Main) {
                                    reportQRCodeExpiredTips()
                                }
                            }
                        }
                    ) { locationSnapshot ->
                        val otherClient = if (isFaceRequired) {
                            ChaoxingHttpRequesterPool.getClient(context, session.phoneNumber)
                        } else {
                            ChaoxingHttpRequesterPool.getRequester(context, session.phoneNumber)
                        }
                        val faceImageObjectId = if (isFaceRequired) {
                            resolveOrUploadFaceImageObjectId(
                                client = otherClient,
                                phoneNumber = session.phoneNumber,
                                displayName = session.name,
                                faceRecognitionData = faceRecognitionData
                            )
                        } else {
                            null
                        }
                        val otherSigner = ChaoxingQRCodeSigner(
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
                            onRequestCaptcha = { captchaValidateParams = it }
                        ) { captchaValidate ->
                            if (captchaValidate == null) {
                                sign(value, locationSnapshot, faceImageObjectId, context)
                            } else {
                                sign(
                                    value,
                                    locationSnapshot,
                                    faceImageObjectId,
                                    context,
                                    captchaValidate
                                )
                            }
                        }
                    }
                }
            )
        }

        fun beginQRContinuousSigning() {
            val staticParseResult = destination.staticQRCode?.let {
                ChaoxingQRCodeParseResult(destination.activeId, it, null)
            }
            encWaiter?.cancel()
            encWaiter = null
            getQRCodeContinuation?.cancel()
            getQRCodeContinuation = null
            latestEnc = null
            expiredEnc = null
            lastExpiredPromptTimeMs = 0L
            val executionPlan = signHandler.prepareExecutionPlan(isSelfForSign, signUserList)
            if (staticParseResult != null) {
                // 静态码无扫码界面，改走单次批量签到，遇过期立即中止避免 500ms 无限重试
                queueState = queueState.copy(isActive = false, currentTarget = null)
                isQRCodeScanning = false
                isQRCodeScanPause.value = true
                isQRCodeParsing.value = false
                isQRCodeIllegal = false
                continuousJob?.cancel()
                continuousJob = signHandler.startSigning(
                    value = staticParseResult,
                    isSelf = isSelfForSign,
                    otherUserSessionList = signUserList,
                    coroutineScope = coroutineScope,
                    executionPlan = executionPlan
                )
                return
            }
            val targets = executionPlan.targets
            queueState = QRCodeContinuousQueueUiState(
                isActive = true,
                currentTarget = targets.firstOrNull(),
                targets = targets,
                names = targets.map { target ->
                    if (target == -1) ChaoxingHttpClient.instance!!.name
                    else signUserList[target]!!.name
                },
                avatars = targets.map { target ->
                    if (target == -1) currentUserEntity?.pic.orEmpty() else null
                }
            )
            isQRCodeScanPause.value = false
            isQRCodeParsing.value = false
            isQRCodeIllegal = false
            isQRCodeScanning = true
            // 在主线程提前快照 session 列表，避免后台协程读取 Compose 状态；单飞取消旧头像加载任务
            val targetSessionsSnapshot = targets.map { target ->
                if (target == -1) null else signUserList.getOrNull(target)
            }
            val selfAvatarPic = currentUserEntity?.pic.orEmpty()
            avatarLoadJob?.cancel()
            avatarLoadJob = coroutineScope.launch(Dispatchers.IO) {
                runCatching {
                    val avatars = targetSessionsSnapshot.map { session ->
                        if (session == null) {
                            selfAvatarPic
                        } else {
                            runCatching {
                                session.getSessionPuid(context)?.let {
                                    ChaoxingAccountHelper.getAvatarUrl(it)
                                }
                            }.onFailure {
                                if (it is CancellationException) throw it
                            }.getOrNull()
                        }
                    }
                    withContext(Dispatchers.Main) {
                        queueState = queueState.copy(avatars = avatars)
                    }
                }.onFailure {
                    if (it is CancellationException) throw it
                }
            }
            continuousJob?.cancel()
            continuousJob = signHandler.startContinuousSigning(
                isSelf = isSelfForSign,
                otherUserSessionList = signUserList,
                coroutineScope = coroutineScope,
                getFreshEnc = {
                    var parseResult: ChaoxingQRCodeParseResult
                    do {
                        parseResult = latestEnc?.takeIf {
                            it.enc == null || it.enc != expiredEnc
                        } ?: suspendCancellableCoroutine { continuation ->
                            encWaiter?.cancel()
                            encWaiter = continuation
                            continuation.invokeOnCancellation {
                                if (encWaiter == continuation) encWaiter = null
                            }
                        }
                    } while (parseResult.enc != null && parseResult.enc == expiredEnc)
                    parseResult
                },
                executionPlan = executionPlan
            )
        }

        fun closeQRScanning() {
            avatarLoadJob?.cancel()
            avatarLoadJob = null
            if (queueState.isActive) {
                continuousJob?.cancel()
                continuousJob = null
                encWaiter?.cancel()
                encWaiter = null
                getQRCodeContinuation?.cancel()
                getQRCodeContinuation = null
                signStateHolder.clearPendingLoading()
                queueState = queueState.copy(isActive = false, currentTarget = null)
                isSigning.value = false
                isQRCodeScanning = false
                isQRCodeParsing.value = false
                isQRCodeScanPause.value = true
                isQRCodeIllegal = false
            } else {
                getQRCodeContinuation?.cancel()
                getQRCodeContinuation = null
                signStateHolder.clearPendingLoading()
                isSigning.value = false
                isQRCodeScanning = false
                isQRCodeParsing.value = false
                isQRCodeScanPause.value = true
                isQRCodeIllegal = false
            }
        }

        fun handleScannedBarcode(result: Barcode) {
            if (queueState.isActive) {
                runCatching {
                    ChaoxingQRCodeSigner.parseQRCode(result)
                }.onSuccess { parseResult ->
                    if (expiredEnc != null && parseResult.enc != null && parseResult.enc == expiredEnc) {
                        if (System.currentTimeMillis() - lastExpiredPromptTimeMs >= 1500L) {
                            reportQRCodeExpiredTips()
                        }
                    } else {
                        isQRCodeIllegal = false
                        illegalPromptResetJob?.cancel()
                        latestEnc = parseResult
                        encWaiter?.let { waiter ->
                            if (waiter.isActive) {
                                waiter.resume(parseResult)
                                encWaiter = null
                            }
                        }
                    }
                }.onFailure { throwable ->
                    logQrCodeParseError(throwable)
                    isQRCodeIllegal = true
                    qrcodeIllegalText = throwable.message ?: "二维码解析失败，不是正确码。"
                    illegalPromptResetJob?.cancel()
                    illegalPromptResetJob = coroutineScope.launch {
                        delay(2.seconds)
                        if (latestEnc != null) isQRCodeIllegal = false
                    }
                }
                return
            }

            if (getQRCodeContinuation?.isActive == true) {
                runCatching {
                    ChaoxingQRCodeSigner.parseQRCode(result)
                }.onSuccess { parseResult ->
                    if (expiredEnc != null && parseResult.enc != null && parseResult.enc == expiredEnc) {
                        if (System.currentTimeMillis() - lastExpiredPromptTimeMs >= 1500L) {
                            reportQRCodeExpiredTips()
                        }
                        return
                    }
                    val continuation = getQRCodeContinuation
                    getQRCodeContinuation = null
                    isQRCodeScanPause.value = true
                    isQRCodeScanning = false
                    if (continuation?.isActive == true) {
                        continuation.resume(parseResult)
                    }
                }.onFailure { throwable ->
                    val continuation = getQRCodeContinuation
                    getQRCodeContinuation = null
                    isQRCodeScanPause.value = true
                    isQRCodeScanning = false
                    if (continuation?.isActive == true) {
                        continuation.resumeWith(Result.failure(throwable))
                    }
                }
                return
            }

            // 既非连续签到会话又无待恢复的单次重试请求（如退场动画期残余回调），直接忽略。
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0f)
        ) {
            Column(modifier = Modifier.padding(8.dp, 4.dp, 8.dp, 0.dp)) {
                OtherUserSelectorComponent(
                    navToOtherUser = navToOtherUser,
                    signStatuses = signExecutionState.statuses,
                    onInitializeSignStatuses = signStateHolder::initializeStatuses,
                    onMarkRetrying = signStateHolder::markRetrying,
                    onClearObsoleteSession = signStateHolder::clearObsoleteSession,
                    isCurrentAlreadySigned = isCurrentAlreadySigned,
                    userSelections = userSelections.toList(),
                    onSelectionsChange = userSelections::applySelectionChange,
                    faceRecognitionData = faceRecognitionData.takeIf { isFaceRequired },
                    prefixTipsContent = {
                        if (destination.isOldSignVersion) {
                            OldSignVersionWarningTips()
                        }
                        if (payload.signOutData != null) {
                            SignOutRedirectTips(
                                payload.signOutData,
                                isCloneSession = destination.isCloneSession
                            ) { navToOtherSign(it) }
                        }
                        CommonCardTip(
                            R.drawable.ic_info,
                            Color.DarkGray,
                            "自己不在课堂现场时，必须需要另一名在场的用户为你代签，StarSign 不支持破解二维码签到。"
                        )
                        if (destination.startTime != null) {
                            SignPotentialWarningTips(
                                destination.startTime,
                                destination.endTime,
                                destination.isLate
                            )
                        }
                        if (isFaceRequired) {
                            FaceRecognitionNewFeatureTips(
                                isDisplayFaceRecognitionImageNewFeatureTips
                            )
                        }
                    },
                    isSigning = isSigning,
                    onRetrySignAction = { index, session, bypassChecking ->
                        signHandler.retryOtherUserSigning(session, index, bypassChecking)
                    },
                    isCloneSession = destination.isCloneSession,
                    hasSignRealtimeParameter = signHandler.hasSignRealtimeParameter,
                    suffixContent = {
                        QRCodeSignLocationSuffix(
                            locationData = locationData,
                            tooltipRepository = tooltipRepository,
                            isDisplayKeepScanningTips = isDisplayQRCodeKeepScanningNewFeatureTips,
                            onReselectLocation = {
                                pendingAutoSignAction = null
                                isMapGetting = true
                            }
                        )
                    }
                ) { isSelf, otherUserSessionList, _ ->
                    isSigning.value = true
                    isSelfForSign = isSelf
                    signUserList = otherUserSessionList
                    coroutineScope.launch {
                        val needsFaceCapture = isFaceRequired && prepareStoredFaceRecognitionImages(
                            context = context,
                            isSelf = isSelf,
                            otherUserSessions = otherUserSessionList,
                            faceRecognitionData = faceRecognitionData
                        )
                        when {
                            needsFaceCapture -> isFaceImageCaptured = true
                            isMapRequired && locationData == null -> {
                                pendingAutoSignAction = { beginQRContinuousSigning() }
                                isMapGetting = true
                            }
                            else -> beginQRContinuousSigning()
                        }
                    }
                }
            }

            SignFaceCaptureOverlay(
                isVisible = isFaceImageCaptured,
                isSelfForSign = isSelfForSign,
                otherUserSessions = signUserList,
                faceRecognitionData = faceRecognitionData,
                onCancel = {
                    isSigning.value = false
                    isFaceImageCaptured = false
                },
                onCaptured = {
                    isFaceImageCaptured = false
                    if (isMapRequired && locationData == null) {
                        pendingAutoSignAction = { beginQRContinuousSigning() }
                        isMapGetting = true
                    } else {
                        beginQRContinuousSigning()
                    }
                }
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1f)
            ) {
                SignLocationPickerOverlay(
                    isVisible = isMapGetting,
                    classId = destination.classId,
                    confirmButtonText = "设置",
                    onCancel = {
                        val hadPendingSign = pendingAutoSignAction != null
                        pendingAutoSignAction = null
                        if (hadPendingSign) {
                            isSigning.value = false
                        }
                        isMapGetting = false
                    },
                    onLocationSelected = { selected ->
                        locationData = selected
                        isMapGetting = false
                        val pendingAction = pendingAutoSignAction
                        pendingAutoSignAction = null
                        pendingAction?.invoke()
                    }
                )
                QRCodeSignScanOverlay(
                    isVisible = isQRCodeScanning,
                    isScanPaused = isQRCodeScanPause,
                    isParsing = isQRCodeParsing,
                    isQrCodeIllegal = isQRCodeIllegal,
                    illegalPromptText = qrcodeIllegalText,
                    queueState = queueState,
                    signStatuses = signExecutionState.statuses,
                    onClose = ::closeQRScanning,
                    onScanResult = ::handleScannedBarcode
                )
            }
        }
    }
}
