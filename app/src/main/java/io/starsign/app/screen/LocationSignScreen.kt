/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.baidu.mapapi.model.CoordUtil
import com.baidu.mapapi.model.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingHttpRequesterPool
import io.starsign.app.components.CaptchaHandlerDialog
import io.starsign.app.components.CaptchaHandlerParams
import io.starsign.app.components.FaceRecognitionNewFeatureTips
import io.starsign.app.components.OtherUserSelectorComponent
import io.starsign.app.components.SaveFaceImagesDialog
import io.starsign.app.components.SaveFavoriteLocationDialog
import io.starsign.app.components.cloneSessionGuard
import io.starsign.app.components.httpClientGuard
import io.starsign.app.data.location.LocationRepository
import io.starsign.app.data.settings.AppTooltipKey
import io.starsign.app.data.settings.TooltipRepository
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.entity.ChaoxingLocationDetailEntity
import io.starsign.app.entity.ChaoxingLocationSignEntity
import io.starsign.app.entity.ChaoxingLocationTighteningTracker
import io.starsign.app.entity.ChaoxingSignActivityEntity
import io.starsign.app.entity.ChaoxingSignOutEntity
import io.starsign.app.entity.DONT_SAVE_NEARBY_DISTANCE
import io.starsign.app.entity.SignDestination
import io.starsign.app.entity.sameCoordinatesAs
import io.starsign.app.feature.sign.SignActivityPreloadResult
import io.starsign.app.feature.sign.SignActivityStageScaffold
import io.starsign.app.feature.sign.SignExecutionEffectHost
import io.starsign.app.feature.sign.SignExecutionStateHolder
import io.starsign.app.feature.sign.SignFaceCaptureOverlay
import io.starsign.app.feature.sign.SignLocationPickerOverlay
import io.starsign.app.feature.sign.SignLocationSummaryRow
import io.starsign.app.feature.sign.SignPrefixTipsBlock
import io.starsign.app.feature.sign.dispatchSignExecutionEvent
import io.starsign.app.feature.sign.executeSignWithCaptcha
import io.starsign.app.feature.sign.executeWithLocationTightening
import io.starsign.app.feature.sign.prepareStoredFaceRecognitionImages
import io.starsign.app.feature.sign.resolveOrUploadFaceImageObjectId
import io.starsign.app.feature.sign.resolveOtherUserSignInput
import io.starsign.app.feature.sign.verifySelfBeforeCloneSignIfNeeded
import io.starsign.app.navigation.toSignInput
import io.starsign.app.shell.LocalAppPreferences
import io.starsign.app.signer.ChaoxingLocationSigner
import io.starsign.app.signer.ChaoxingSignHandler
import io.starsign.app.utilities.ChaoxingAnalyser
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.rememberFaceRecognitionData

@Immutable
@Serializable
data class GetLocationDestination(
    override val activeId: Long,
    override val classId: Int,
    override val courseId: Long,
    val extContent: String,
    val startTime: Long?,
    override val endTime: Long?,
    val isLate: Boolean,
    override val isCloneSession: Boolean,
    override val isOldSignVersion: Boolean = false,
    override val chatId: Long? = null
) : SignDestination {
    companion object {
        fun parseFromSignActivityEntity(
            activityEntity: ChaoxingSignActivityEntity,
            isLate: Boolean,
            isCloneSession: Boolean
        ): GetLocationDestination {
            return GetLocationDestination(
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

private data class LocationSignPreloadPayload(
    val signInfo: ChaoxingLocationDetailEntity,
    val signOutData: ChaoxingSignOutEntity?,
    val isFaceRequired: Boolean
)

@Composable
fun LocationSignScreen(
    destination: GetLocationDestination,
    navToCourseDetailDestination: () -> Unit,
    navToOtherSign: (SignDestination) -> Unit,
    navToOtherUserDestination: () -> Unit
) {
    if (!cloneSessionGuard(
            destination.isCloneSession,
            onCloneInvalid = navToCourseDetailDestination
        )
    ) return
    val client = httpClientGuard(onNavigateBack = navToCourseDetailDestination) ?: return
    val signInput = remember(destination) { destination.toSignInput() }
    val signer = remember(client, signInput) { ChaoxingLocationSigner(client, signInput) }
    var captchaValidateParams by remember {
        mutableStateOf<CaptchaHandlerParams<ChaoxingLocationSigner>>(null)
    }
    captchaValidateParams?.let { (captchaSigner, onResult) ->
        CaptchaHandlerDialog(
            captchaSigner,
            onResult,
            onDismiss = { captchaValidateParams = null }
        )
    }

    val latestAlwaysForceSign by rememberUpdatedState(LocalAppPreferences.current.isAlwaysForceSign)
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val locationRepository = remember(context) { LocationRepository(context.chaoxingDataStore) }
    val tooltipRepository = remember(context) { TooltipRepository(context.chaoxingDataStore) }
    var selectedLocation by remember { mutableStateOf<ChaoxingLocationSignEntity?>(null) }
    val faceRecognitionData = rememberFaceRecognitionData()
    val isDisplayFaceRecognitionImageNewFeatureTips = remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        isDisplayFaceRecognitionImageNewFeatureTips.value =
            !tooltipRepository.isLearnt(AppTooltipKey.SAVE_FACE_RECOGNITION_IMAGES_TO_LOCAL)
        selectedLocation = locationRepository.readClassSelectedLocation(destination.classId)
    }

    SignActivityStageScaffold(
        startTime = destination.startTime,
        endTime = destination.endTime,
        isLate = destination.isLate,
        onNavigateBack = navToCourseDetailDestination,
        loadActivity = {
            val activeSigner = if (destination.isCloneSession) {
                ChaoxingLocationSigner(ChaoxingHttpClient.cloneInstance!!, signInput)
            } else {
                signer
            }
            val isFaceRequired = activeSigner.isFaceRequired()
            val status = activeSigner.preSign(context)
            val (signInfo, signOutData) = activeSigner.getLocationSignInfo()
            SignActivityPreloadResult(
                status = status,
                payload = LocationSignPreloadPayload(
                    signInfo = signInfo,
                    signOutData = signOutData,
                    isFaceRequired = isFaceRequired
                )
            )
        }
    ) { payload, isSignForOther ->
        val isFaceRequired = payload.isFaceRequired
        var isGetLocation by remember { mutableStateOf(false) }
        val signStateHolder = remember { SignExecutionStateHolder() }
        val signExecutionState by signStateHolder.uiState.collectAsState()
        SignExecutionEffectHost(signStateHolder)
        var isSelfForSign by remember { mutableStateOf(false) }
        val isSigning = remember { mutableStateOf(false) }
        var otherUserSessionForSignList by remember {
            mutableStateOf<List<ChaoxingOtherUserSession?>>(emptyList())
        }
        val userSelections = remember {
            mutableStateListOf(!destination.isCloneSession && !isSignForOther)
        }
        var isFaceImageCaptured by remember { mutableStateOf(false) }
        var showFaceSaveDialog by remember { mutableStateOf(false) }
        var signedLocation by remember { mutableStateOf<ChaoxingLocationSignEntity?>(null) }
        var isShowSaveFavoriteDialog by remember { mutableStateOf(false) }

        if (isShowSaveFavoriteDialog) {
            signedLocation?.let { signed ->
                SaveFavoriteLocationDialog(
                    location = signed,
                    onDismiss = { isShowSaveFavoriteDialog = false }
                )
            }
        }
        if (showFaceSaveDialog) {
            SaveFaceImagesDialog(
                faceRecognitionData,
                otherUserSessionForSignList
            ) {
                showFaceSaveDialog = false
            }
        }

        val locationTighteningTracker = remember { ChaoxingLocationTighteningTracker() }
        val signHandler = remember(isFaceRequired) {
            ChaoxingSignHandler.createWithAndroidContext<ChaoxingLocationSignEntity>(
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
                        onAllSigningFinished = { isSuccessful ->
                            isSigning.value = false
                            if (isSuccessful) {
                                signedLocation?.let { target ->
                                    coroutineScope.launch {
                                        val savedSnapshot =
                                            locationRepository.readFavoriteAndMutedLocations()
                                        val isAlreadySaved = savedSnapshot.favoriteLocations.any {
                                            it.sameCoordinatesAs(target.latitude, target.longitude)
                                        } || savedSnapshot.dontSaveNearbyPositions.any { muted ->
                                            CoordUtil.getDistance(
                                                CoordUtil.ll2point(
                                                    LatLng(target.latitude, target.longitude)
                                                ),
                                                CoordUtil.ll2point(
                                                    LatLng(muted.latitude, muted.longitude)
                                                )
                                            ) < DONT_SAVE_NEARBY_DISTANCE
                                        }
                                        if (!isAlreadySaved) {
                                            isShowSaveFavoriteDialog = true
                                        }
                                    }
                                }
                                if (faceRecognitionData.newImagePhones.isNotEmpty()) {
                                    showFaceSaveDialog = true
                                }
                            }
                        }
                    )
                },
                onSelfSigning = { _ ->
                    val selfClient = ChaoxingHttpClient.instance!!
                    executeWithLocationTightening(
                        phoneNumber = selfClient.phoneNumber,
                        currentLocation = selectedLocation,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { selectedLocation = null },
                        isLocationRequired = true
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
                                sign(locationSnapshot!!, faceImageObjectId, context)
                            } else {
                                sign(locationSnapshot!!, faceImageObjectId, context, captchaValidate)
                            }
                        }
                    }
                },
                onOtherUserSigning = { _, session, bypassChecking, _ ->
                    executeWithLocationTightening(
                        phoneNumber = session.phoneNumber,
                        currentLocation = selectedLocation,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { selectedLocation = null },
                        isLocationRequired = true
                    ) { locationSnapshot ->
                        val otherClient = if (isFaceRequired) {
                            ChaoxingHttpRequesterPool.getClient(context, session.phoneNumber)
                        } else {
                            ChaoxingHttpRequesterPool.getRequester(context, session.phoneNumber)
                        }
                        val otherSigner = ChaoxingLocationSigner(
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
                        executeSignWithCaptcha(
                            signer = otherSigner,
                            onRequestCaptcha = { captchaValidateParams = it }
                        ) { captchaValidate ->
                            if (captchaValidate == null) {
                                sign(locationSnapshot!!, faceImageObjectId, context)
                            } else {
                                sign(locationSnapshot!!, faceImageObjectId, context, captchaValidate)
                            }
                        }
                    }
                },
                onSigningFinished = { value, _, isOtherUser ->
                    coroutineScope.launch {
                        ChaoxingAnalyser.onLocationSignEvent(context, isOtherUser)
                    }
                    val signed = selectedLocation ?: value
                    selectedLocation = signed
                    coroutineScope.launch(Dispatchers.IO) {
                        locationRepository.recordSignedLocation(destination.classId, signed)
                    }
                }
            )
        }

        var pendingAutoSignAction by remember {
            mutableStateOf<((ChaoxingLocationSignEntity) -> Unit)?>(null)
        }

        val startSigningWithSelectedLocation = {
            val savedLocation = selectedLocation
            if (savedLocation == null) {
                pendingAutoSignAction = { result ->
                    signedLocation = result
                    signHandler.startSigning(
                        result,
                        isSelfForSign,
                        otherUserSessionForSignList,
                        coroutineScope
                    )
                }
                isGetLocation = true
            } else {
                signedLocation = savedLocation
                signHandler.startSigning(
                    savedLocation,
                    isSelfForSign,
                    otherUserSessionForSignList,
                    coroutineScope
                )
            }
        }

        Column(modifier = Modifier.padding(8.dp, 4.dp, 8.dp, 0.dp)) {
            Spacer(modifier = Modifier.height(6.dp))
            OtherUserSelectorComponent(
                navToOtherUser = navToOtherUserDestination,
                signStatuses = signExecutionState.statuses,
                onInitializeSignStatuses = signStateHolder::initializeStatuses,
                onMarkRetrying = signStateHolder::markRetrying,
                onClearObsoleteSession = signStateHolder::clearObsoleteSession,
                isCurrentAlreadySigned = isSignForOther,
                isSigning = isSigning,
                userSelections = userSelections.toList(),
                onSelectionsChange = userSelections::applySelectionChange,
                prefixTipsContent = {
                    SignPrefixTipsBlock(
                        isOldSignVersion = destination.isOldSignVersion,
                        signOutEntity = payload.signOutData,
                        startTime = destination.startTime,
                        endTime = destination.endTime,
                        isLate = destination.isLate,
                        isCloneSession = destination.isCloneSession,
                        onNavigateToOtherSign = navToOtherSign
                    )
                    if (isFaceRequired) {
                        FaceRecognitionNewFeatureTips(isDisplayFaceRecognitionImageNewFeatureTips)
                    }
                    selectedLocation?.let { current ->
                        SignLocationSummaryRow(
                            title = "选定的签到位置：",
                            addressText = current.address,
                            buttonText = "重新获取位置",
                            onSelectLocationClick = {
                                pendingAutoSignAction = null
                                isGetLocation = true
                            }
                        )
                    }
                },
                faceRecognitionData = faceRecognitionData.takeIf { isFaceRequired },
                isCloneSession = destination.isCloneSession,
                onRetrySignAction = { index, session, bypassChecking ->
                    signHandler.retryOtherUserSigning(session, index, bypassChecking)
                }
            ) { isSelf, otherUserSessionList, _ ->
                isSigning.value = true
                isSelfForSign = isSelf
                otherUserSessionForSignList = otherUserSessionList
                coroutineScope.launch {
                    val needsFaceCapture = isFaceRequired && prepareStoredFaceRecognitionImages(
                        context = context,
                        isSelf = isSelf,
                        otherUserSessions = otherUserSessionList,
                        faceRecognitionData = faceRecognitionData
                    )
                    if (needsFaceCapture) {
                        isFaceImageCaptured = true
                    } else {
                        startSigningWithSelectedLocation()
                    }
                }
            }
        }

        SignFaceCaptureOverlay(
            isVisible = isFaceImageCaptured,
            isSelfForSign = isSelfForSign,
            otherUserSessions = otherUserSessionForSignList,
            faceRecognitionData = faceRecognitionData,
            onCancel = {
                isSigning.value = false
                isFaceImageCaptured = false
            },
            onCaptured = {
                startSigningWithSelectedLocation()
                isFaceImageCaptured = false
            }
        )

        SignLocationPickerOverlay(
            isVisible = isGetLocation,
            classId = destination.classId,
            locationInfo = payload.signInfo,
            confirmButtonText = if (pendingAutoSignAction != null) "签到" else "设置",
            onCancel = {
                val hadPendingSign = pendingAutoSignAction != null
                pendingAutoSignAction = null
                if (hadPendingSign) {
                    isSigning.value = false
                }
                isGetLocation = false
            },
            onLocationSelected = { result ->
                isGetLocation = false
                selectedLocation = result
                val pendingAction = pendingAutoSignAction
                pendingAutoSignAction = null
                pendingAction?.invoke(result)
            }
        )
    }
}
