/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.baidu.mapapi.model.CoordUtil
import com.baidu.mapapi.model.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpRequesterPool
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerParams
import org.aquamarine5.brainspark.chaoxingsignfaker.components.FaceRecognitionNewFeatureTips
import org.aquamarine5.brainspark.chaoxingsignfaker.components.OtherUserSelectorComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SaveFaceImagesDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SaveFavoriteLocationDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.cloneSessionGuard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.httpClientGuard
import org.aquamarine5.brainspark.chaoxingsignfaker.data.location.LocationRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.AppTooltipKey
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.TooltipRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationDetailEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationTighteningTracker
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignOutEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.DONT_SAVE_NEARBY_DISTANCE
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.sameCoordinatesAs
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignActivityPreloadResult
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignActivityStageScaffold
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignExecutionEffectHost
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignExecutionStateHolder
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignFaceCaptureOverlay
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignLocationPickerOverlay
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignLocationSummaryRow
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignPrefixTipsBlock
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.dispatchSignExecutionEvent
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.executeSignWithCaptcha
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.executeWithLocationTightening
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.prepareStoredFaceRecognitionImages
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.resolveOrUploadFaceImageObjectId
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.resolveOtherUserSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.navigation.toSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.LocalAppPreferences
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingLocationSigner
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSignHandler
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingAnalyser
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.rememberFaceRecognitionData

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

    val isAlwaysForceSign = LocalAppPreferences.current.isAlwaysForceSign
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
        val userSelections = remember { mutableStateListOf(isSignForOther.not()) }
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
                hasAnySucceeded = signStateHolder::hasAnySucceeded,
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
                onSelfSigning = { value ->
                    val selfClient = ChaoxingHttpClient.instance!!
                    executeWithLocationTightening(
                        phoneNumber = selfClient.phoneNumber,
                        currentLocation = value,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { selectedLocation = null }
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
                                sign(locationSnapshot!!, faceImageObjectId, context)
                            } else {
                                sign(locationSnapshot!!, faceImageObjectId, context, captchaValidate)
                            }
                        }
                    }
                },
                onOtherUserSigning = { value, session, bypassChecking, _ ->
                    executeWithLocationTightening(
                        phoneNumber = session.phoneNumber,
                        currentLocation = value,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { selectedLocation = null }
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
                                isAlwaysForceSign = isAlwaysForceSign,
                                isBypassChecking = bypassChecking
                            ),
                            signer.getSignInfo()
                        )
                        if (!(isAlwaysForceSign || bypassChecking)) {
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
                    selectedLocation = value
                    coroutineScope.launch(Dispatchers.IO) {
                        locationRepository.recordSignedLocation(destination.classId, value)
                    }
                }
            )
        }

        val startSigningWithSelectedLocation = {
            val savedLocation = selectedLocation
            if (savedLocation == null) {
                isGetLocation = true
            } else {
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
                            onSelectLocationClick = { isGetLocation = true }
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
            confirmButtonText = "签到",
            onCancel = {
                isSigning.value = false
                isGetLocation = false
            },
            onLocationSelected = { result ->
                isGetLocation = false
                selectedLocation = result
                signedLocation = result
                signHandler.startSigning(
                    result,
                    isSelfForSign,
                    otherUserSessionForSignList,
                    coroutineScope
                )
            }
        )
    }
}
