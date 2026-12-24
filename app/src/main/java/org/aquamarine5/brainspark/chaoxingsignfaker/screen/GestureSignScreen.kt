/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.github.ihsg.patternlocker.DefaultLockerNormalCellView
import com.github.ihsg.patternlocker.OnPatternChangeListener
import com.github.ihsg.patternlocker.PatternLockerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpRequesterPool
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerParams
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CommonCardTip
import org.aquamarine5.brainspark.chaoxingsignfaker.components.NewFeatureTipsCard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.OtherUserSelectorComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.components.cloneSessionGuard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.httpClientGuard
import org.aquamarine5.brainspark.chaoxingsignfaker.data.location.LocationRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.AppTooltipKey
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.TooltipRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationTighteningTracker
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignOutEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignActivityPreloadResult
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignActivityStageScaffold
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignExecutionEffectHost
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignExecutionStateHolder
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignLocationPickerOverlay
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignLocationSummaryRow
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignPrefixTipsBlock
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.dispatchSignExecutionEvent
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.executeSignWithCaptcha
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.executeWithLocationTightening
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.resolveOtherUserSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.navigation.toSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.LocalAppPreferences
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingGestureSigner
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSignHandler
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingAnalyser
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport
import kotlin.time.Duration.Companion.milliseconds

@Serializable
data class GestureSignDestination(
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
        ): GestureSignDestination {
            return GestureSignDestination(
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

private data class GestureSignPreloadPayload(
    val signOutData: ChaoxingSignOutEntity?,
    val isWeChatSignForbidden: Boolean,
    val isMapRequired: Boolean
)

@Composable
fun GestureSignScreen(
    destination: GestureSignDestination,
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
    val signer = remember(client, signInput) { ChaoxingGestureSigner(client, signInput) }
    var captchaValidateParams by remember {
        mutableStateOf<CaptchaHandlerParams<ChaoxingGestureSigner>>(null)
    }
    captchaValidateParams?.let { (captchaSigner, onResult) ->
        CaptchaHandlerDialog(
            captchaSigner,
            onResult,
            onDismiss = { captchaValidateParams = null }
        )
    }

    val snackbarHost = LocalSnackbarHostState.current
    val isAlwaysForceSign = LocalAppPreferences.current.isAlwaysForceSign
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val hapticFeedback = LocalHapticFeedback.current
    val locationRepository = remember(context) { LocationRepository(context.chaoxingDataStore) }
    val tooltipRepository = remember(context) { TooltipRepository(context.chaoxingDataStore) }

    SignActivityStageScaffold(
        startTime = destination.startTime,
        endTime = destination.endTime,
        isLate = destination.isLate,
        onNavigateBack = navToCourseDetailDestination,
        loadActivity = {
            val activeSigner = if (destination.isCloneSession) {
                ChaoxingGestureSigner(ChaoxingHttpClient.cloneInstance!!, signInput)
            } else {
                signer
            }
            val isWeChatSignForbidden =
                activeSigner.getSignInfo().getInteger("openCheckWeChatFlag") == 1
            val status = activeSigner.preSign(context)
            val isMapRequired = activeSigner.isPositionRequired()
            val signOutData = activeSigner.getGestureSignInfo()
            SignActivityPreloadResult(
                status = status,
                payload = GestureSignPreloadPayload(
                    signOutData = signOutData,
                    isWeChatSignForbidden = isWeChatSignForbidden,
                    isMapRequired = isMapRequired
                )
            )
        }
    ) { payload, isSignForOther ->
        var isCheckingStatus by remember { mutableStateOf(false) }
        var gestureCode by remember { mutableStateOf("") }
        val isDisplayAutoFetchGestureTips = remember { mutableStateOf(false) }
        var locationData by remember { mutableStateOf<ChaoxingLocationSignEntity?>(null) }
        LaunchedEffect(Unit) {
            isDisplayAutoFetchGestureTips.value =
                !tooltipRepository.isLearnt(AppTooltipKey.FETCH_GESTURE_SIGN_CODE_DIRECTLY)
            locationData = locationRepository.readClassSelectedLocation(destination.classId)
        }
        var isMapGetting by remember { mutableStateOf(false) }
        var pendingAutoSignAction by remember { mutableStateOf<(() -> Unit)?>(null) }
        val signStateHolder = remember { SignExecutionStateHolder() }
        val signExecutionState by signStateHolder.uiState.collectAsState()
        SignExecutionEffectHost(signStateHolder)
        val userSelections = remember { mutableStateListOf(isSignForOther.not()) }
        val isSigning = remember { mutableStateOf(false) }

        GesturePatternInputOverlay(
            isVisible = !isCheckingStatus,
            isWeChatSignForbidden = payload.isWeChatSignForbidden,
            isOldSignVersion = destination.isOldSignVersion,
            isDisplayAutoFetchTips = isDisplayAutoFetchGestureTips,
            signer = signer,
            onDismissAutoFetchTips = {
                tooltipRepository.markLearnt(AppTooltipKey.FETCH_GESTURE_SIGN_CODE_DIRECTLY)
            },
            onGestureReady = { resolvedCode ->
                gestureCode = resolvedCode
                isCheckingStatus = true
            }
        )

        val locationTighteningTracker = remember { ChaoxingLocationTighteningTracker() }
        val signHandler = remember {
            ChaoxingSignHandler.createWithAndroidContext<String>(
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
                onSelfSigning = { value ->
                    val selfPhoneNumber = ChaoxingHttpClient.instance!!.phoneNumber
                    executeWithLocationTightening(
                        phoneNumber = selfPhoneNumber,
                        currentLocation = locationData,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { locationData = null }
                    ) { locationSnapshot ->
                        executeSignWithCaptcha(
                            signer = signer,
                            onRequestCaptcha = { captchaValidateParams = it }
                        ) { captchaValidate ->
                            if (captchaValidate == null) {
                                sign(value, locationSnapshot)
                            } else {
                                sign(value, locationSnapshot, captchaValidate)
                            }
                        }
                    }
                },
                onOtherUserSigning = { value, session, bypassChecking, _ ->
                    executeWithLocationTightening(
                        phoneNumber = session.phoneNumber,
                        currentLocation = locationData,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { locationData = null }
                    ) { locationSnapshot ->
                        val otherClient = ChaoxingHttpRequesterPool.getRequester(
                            context,
                            session.phoneNumber
                        )
                        val otherSigner = ChaoxingGestureSigner(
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
                                sign(value, locationSnapshot)
                            } else {
                                sign(value, locationSnapshot, captchaValidate)
                            }
                        }
                    }
                },
                onSigningFinished = { _, _, isOtherUser ->
                    coroutineScope.launch {
                        ChaoxingAnalyser.onGestureSignEvent(context, isOtherUser)
                    }
                    locationData?.let { saved ->
                        coroutineScope.launch(Dispatchers.IO) {
                            locationRepository.saveClassSelectedLocation(destination.classId, saved)
                        }
                    }
                }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0f)
        ) {
            Column(modifier = Modifier.padding(8.dp, 4.dp, 8.dp, 0.dp)) {
                OtherUserSelectorComponent(
                    navToOtherUser = navToOtherUserDestination,
                    signStatuses = signExecutionState.statuses,
                    onInitializeSignStatuses = signStateHolder::initializeStatuses,
                    onMarkRetrying = signStateHolder::markRetrying,
                    onClearObsoleteSession = signStateHolder::clearObsoleteSession,
                    isCurrentAlreadySigned = isSignForOther,
                    userSelections = userSelections.toList(),
                    onSelectionsChange = userSelections::applySelectionChange,
                    isCloneSession = destination.isCloneSession,
                    isSigning = isSigning,
                    prefixTipsContent = {
                        SignPrefixTipsBlock(
                            isOldSignVersion = destination.isOldSignVersion,
                            signOutEntity = payload.signOutData,
                            startTime = destination.startTime,
                            endTime = destination.endTime,
                            isLate = destination.isLate,
                            onNavigateToOtherSign = navToOtherSign
                        )
                        if (payload.isMapRequired) {
                            SignLocationSummaryRow(
                                title = "签到位置：",
                                addressText = locationData?.address ?: "尚未选择位置",
                                buttonText = if (locationData == null) "选择位置" else "重新获取位置",
                                onSelectLocationClick = { isMapGetting = true },
                                modifier = Modifier.padding(0.dp, 6.dp)
                            )
                        }
                    },
                    onRetrySignAction = { index, session, bypassChecking ->
                        signHandler.retryOtherUserSigning(session, index, bypassChecking)
                    }
                ) { isSelf, otherUserSessionList, _ ->
                    if (!isCheckingStatus) {
                        coroutineScope.launch {
                            snackbarHost.currentSnackbarData?.dismiss()
                            snackbarHost.showSnackbar(
                                "请先输入正确的图案签到码",
                                withDismissAction = true
                            )
                        }
                        return@OtherUserSelectorComponent
                    }
                    if (payload.isMapRequired && locationData == null) {
                        pendingAutoSignAction = {
                            isSigning.value = true
                            signHandler.startSigning(
                                gestureCode,
                                isSelf,
                                otherUserSessionList,
                                coroutineScope
                            )
                        }
                        isMapGetting = true
                        return@OtherUserSelectorComponent
                    }
                    isSigning.value = true
                    signHandler.startSigning(
                        gestureCode,
                        isSelf,
                        otherUserSessionList,
                        coroutineScope
                    )
                }
            }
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
                        pendingAutoSignAction = null
                        isSigning.value = false
                        isMapGetting = false
                    },
                    onLocationSelected = { selected ->
                        isMapGetting = false
                        locationData = selected
                        pendingAutoSignAction?.invoke()
                        pendingAutoSignAction = null
                    }
                )
            }
        }
    }
}

@Composable
private fun GesturePatternInputOverlay(
    isVisible: Boolean,
    isWeChatSignForbidden: Boolean,
    isOldSignVersion: Boolean,
    isDisplayAutoFetchTips: MutableState<Boolean>,
    signer: ChaoxingGestureSigner,
    onDismissAutoFetchTips: suspend () -> Unit,
    onGestureReady: (String) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current
    val hapticFeedback = LocalHapticFeedback.current

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInHorizontally(
            initialOffsetX = { it },
            animationSpec = tween(300)
        ) + fadeIn(animationSpec = tween(300)),
        exit = slideOutHorizontally(
            animationSpec = tween(300),
            targetOffsetX = { it }
        ) + fadeOut(animationSpec = tween(300)),
        modifier = Modifier.zIndex(1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(painterResource(R.drawable.ic_pattern_locking), null)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "请绘制签到图案",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                modifier = Modifier.padding(0.dp, 6.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (isWeChatSignForbidden) {
                CommonCardTip(
                    icon = R.drawable.ic_face_slightly_frowning,
                    containerColor = Color.DarkGray,
                    text = "新版本中获取手势签到图案的方法依赖于微信客户端，由于老师在发布签到时禁止了通过微信进行签到，故此签到仍然无法破解获取手势码。"
                )
            } else {
                NewFeatureTipsCard(
                    isDisplayAutoFetchTips,
                    tipsText = "在新版本中，我们破解了手势签到的签到图案，现在支持一键获取手势图案了！",
                    modifier = Modifier.padding(12.dp, 0.dp),
                    onDismiss = onDismissAutoFetchTips
                )
            }
            if (isOldSignVersion) {
                CommonCardTip(
                    icon = R.drawable.ic_face_slightly_smiling,
                    containerColor = Color.DarkGray,
                    text = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                buildAnnotatedString {
                                    append("对于学习通的部分老版本签到，可以不绘制手势，点击")
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                        append("绕过")
                                    }
                                    append("按钮以直接进行签到")
                                },
                                color = Color.White,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.W500,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = { onGestureReady("") }) {
                                Text("绕过")
                            }
                        }
                    }
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val patternLockerView = remember {
                    PatternLockerView(context).apply {
                        (normalCellView as? DefaultLockerNormalCellView?)?.let {
                            it.styleDecorator.lineWidth = 15f
                            it.styleDecorator.normalColor = 0xFF63BBD0.toInt()
                            it.styleDecorator.hitColor = 0xFF3F51B5.toInt()
                        }
                        setOnPatternChangedListener(object : OnPatternChangeListener {
                            override fun onChange(
                                view: PatternLockerView,
                                hitIndexList: List<Int>
                            ) {
                                hapticFeedback.performHapticFeedback(
                                    HapticFeedbackType.SegmentFrequentTick
                                )
                            }

                            override fun onClear(view: PatternLockerView) {
                                view.updateStatus(false)
                            }

                            override fun onComplete(
                                view: PatternLockerView,
                                hitIndexList: List<Int>
                            ) {
                                val currentGestureOrderCode =
                                    hitIndexList.joinToString("") { (it + 1).toString() }
                                coroutineScope.launch {
                                    runCatching {
                                        if (signer.checkSignGesture(currentGestureOrderCode)) {
                                            hapticFeedback.performHapticFeedback(
                                                HapticFeedbackType.Confirm
                                            )
                                            onGestureReady(currentGestureOrderCode)
                                            snackbarHost.displaySnackbar(
                                                "签到码验证成功",
                                                coroutineScope
                                            )
                                        } else {
                                            hapticFeedback.performHapticFeedback(
                                                HapticFeedbackType.Reject
                                            )
                                            snackbarHost.displaySnackbar(
                                                "签到码错误，请重新输入",
                                                coroutineScope
                                            )
                                            view.updateStatus(true)
                                            coroutineScope.launch {
                                                delay(600.milliseconds)
                                                view.clearHitState()
                                            }
                                        }
                                    }.onFailure {
                                        it.snackbarReport(
                                            snackbarHost,
                                            coroutineScope,
                                            "签到码验证失败",
                                            hapticFeedback
                                        )
                                        view.updateStatus(true)
                                    }
                                }
                            }

                            override fun onStart(view: PatternLockerView) {
                                view.updateStatus(false)
                            }
                        })
                    }
                }
                AndroidView(
                    factory = { patternLockerView },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                ) { view ->
                    view.requestLayout()
                }
                if (!isWeChatSignForbidden) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = {
                        coroutineScope.launch {
                            runCatching {
                                val autoCode = signer.getGestureSignCode()
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                onGestureReady(autoCode)
                                snackbarHost.displaySnackbar("手势图案获取成功", coroutineScope)
                            }.onFailure {
                                it.snackbarReport(
                                    snackbarHost,
                                    coroutineScope,
                                    "获取手势图案失败",
                                    hapticFeedback
                                )
                            }
                        }
                    }) {
                        Text("自动获取手势图案")
                    }
                }
            }
        }
    }
}
