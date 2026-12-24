/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingAccountHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpRequesterPool
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingOtherUserHelper.getSessionPuid
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerParams
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CommonCardTip
import org.aquamarine5.brainspark.chaoxingsignfaker.components.FaceRecognitionNewFeatureTips
import org.aquamarine5.brainspark.chaoxingsignfaker.components.OldSignVersionWarningTips
import org.aquamarine5.brainspark.chaoxingsignfaker.components.OtherUserSelectorComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SaveFaceImagesDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SignOutRedirectTips
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SignPotentialWarningTips
import org.aquamarine5.brainspark.chaoxingsignfaker.components.cloneSessionGuard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.httpClientGuard
import org.aquamarine5.brainspark.chaoxingsignfaker.data.location.LocationRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.AppTooltipKey
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.TooltipRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.isLearnt
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationTighteningTracker
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingQRCodeParseResult
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignOutEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignActivityPreloadResult
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignActivityStageScaffold
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignExecutionEffectHost
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignExecutionStateHolder
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignFaceCaptureOverlay
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignLocationPickerOverlay
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.dispatchSignExecutionEvent
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.executeSignWithCaptcha
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.executeWithLocationTightening
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.prepareStoredFaceRecognitionImages
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.qrcode.QRCodeContinuousQueueUiState
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.qrcode.QRCodeSignLocationSuffix
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.qrcode.QRCodeSignScanOverlay
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.resolveOrUploadFaceImageObjectId
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.resolveOtherUserSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.navigation.toSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.LocalAppPreferences
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingQRCodeSigner
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSignHandler
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingAnalyser
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.logUnexpectedError
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.rememberFaceRecognitionData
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
    val isAlwaysForceSign = appPreferences.isAlwaysForceSign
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
        var getQRCodeContinuation by remember {
            mutableStateOf<CancellableContinuation<ChaoxingQRCodeParseResult>?>(null)
        }
        var locationData by remember { mutableStateOf<ChaoxingLocationSignEntity?>(null) }
        val locationTighteningTracker = remember { ChaoxingLocationTighteningTracker() }
        LaunchedEffect(Unit) {
            locationData = locationRepository.readClassSelectedLocation(destination.classId)
        }
        var illegalPromptResetJob by remember { mutableStateOf<Job?>(null) }
        val userSelections = remember { mutableStateListOf(true) }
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
                hasAnySucceeded = signStateHolder::hasAnySucceeded,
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
                        onFailureExtra = { throwable ->
                            if (throwable is ChaoxingQRCodeSigner.QRCodeExpiredException) {
                                expiredEnc = value.enc
                                withContext(Dispatchers.Main) {
                                    reportQRCodeExpiredTips()
                                }
                            }
                        }
                    ) { locationSnapshot ->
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
                        onFailureExtra = { throwable ->
                            if (throwable is ChaoxingQRCodeSigner.QRCodeExpiredException) {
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
            isQRCodeScanning = staticParseResult == null
            coroutineScope.launch(Dispatchers.IO) {
                runCatching {
                    val avatars = targets.map { target ->
                        if (target == -1) {
                            currentUserEntity?.pic.orEmpty()
                        } else {
                            val session = signUserList[target]!!
                            runCatching {
                                session.getSessionPuid(context)?.let {
                                    ChaoxingAccountHelper.getAvatarUrl(it)
                                }
                            }.getOrNull()
                        }
                    }
                    withContext(Dispatchers.Main) {
                        queueState = queueState.copy(avatars = avatars)
                    }
                }
            }
            continuousJob?.cancel()
            continuousJob = signHandler.startContinuousSigning(
                isSelf = isSelfForSign,
                otherUserSessionList = signUserList,
                coroutineScope = coroutineScope,
                getFreshEnc = {
                    if (staticParseResult != null) {
                        staticParseResult
                    } else {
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
                    }
                },
                executionPlan = executionPlan
            )
        }

        fun closeQRScanning() {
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
                isQRCodeScanPause.value = false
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
                    isQRCodeScanning = false
                    if (continuation?.isActive == true) {
                        continuation.resume(parseResult)
                    }
                }.onFailure { throwable ->
                    val continuation = getQRCodeContinuation
                    getQRCodeContinuation = null
                    isQRCodeScanning = false
                    if (continuation?.isActive == true) {
                        continuation.resumeWith(Result.failure(throwable))
                    }
                }
                return
            }

            isSigning.value = true
            isQRCodeScanPause.value = true
            isQRCodeParsing.value = true
            runCatching {
                ChaoxingQRCodeSigner.parseQRCode(result)
            }.onSuccess { parseResult ->
                coroutineScope.launch {
                    if (expiredEnc != null && parseResult.enc != null && parseResult.enc == expiredEnc) {
                        isQRCodeIllegal = true
                        isQRCodeScanPause.value = true
                        qrcodeIllegalText = "二维码已过期"
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                        illegalPromptResetJob?.cancel()
                        illegalPromptResetJob = coroutineScope.launch {
                            delay(1.seconds)
                            isQRCodeScanPause.value = false
                            delay(1.seconds)
                            isQRCodeIllegal = false
                        }
                        return@launch
                    }
                    val pendingSelf =
                        isSelfForSign && userSelections[0] && !signStateHolder.isTargetSucceeded(0)
                    val pendingOthers = signUserList.mapIndexed { index, session ->
                        if (session != null && userSelections[index + 1] &&
                            !signStateHolder.isTargetSucceeded(index + 1)
                        ) {
                            session
                        } else {
                            null
                        }
                    }
                    if (!pendingSelf && pendingOthers.all { it == null }) {
                        isSigning.value = false
                        isQRCodeScanning = false
                        isQRCodeScanPause.value = true
                        isQRCodeParsing.value = false
                        return@launch
                    }
                    isQRCodeScanning = false
                    signHandler.startSigning(
                        parseResult,
                        pendingSelf,
                        pendingOthers,
                        coroutineScope
                    )
                }
            }.onFailure { throwable ->
                logQrCodeParseError(throwable)
                isQRCodeIllegal = true
                isQRCodeScanPause.value = true
                qrcodeIllegalText = throwable.message ?: "二维码解析失败，不是正确码。"
                illegalPromptResetJob?.cancel()
                illegalPromptResetJob = coroutineScope.launch {
                    delay(1.seconds)
                    isQRCodeScanPause.value = false
                    delay(1.seconds)
                    isQRCodeIllegal = false
                }
            }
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
                            SignOutRedirectTips(payload.signOutData) { navToOtherSign(it) }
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
                            onReselectLocation = { isMapGetting = true }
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
                            isMapRequired && locationData == null -> isMapGetting = true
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
                        isSigning.value = false
                        isMapGetting = false
                    },
                    onLocationSelected = { selected ->
                        locationData = selected
                        isMapGetting = false
                        beginQRContinuousSigning()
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
