/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import io.starsign.app.R
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingHttpRequesterPool
import io.starsign.app.components.CaptchaHandlerDialog
import io.starsign.app.components.CaptchaHandlerParams
import io.starsign.app.components.CommonCardTip
import io.starsign.app.components.OtherUserSelectorComponent
import io.starsign.app.components.cloneSessionGuard
import io.starsign.app.components.httpClientGuard
import io.starsign.app.data.location.LocationRepository
import io.starsign.app.entity.ChaoxingLocationSignEntity
import io.starsign.app.entity.ChaoxingLocationTighteningTracker
import io.starsign.app.entity.ChaoxingSignActivityEntity
import io.starsign.app.entity.ChaoxingSignOutEntity
import io.starsign.app.entity.SignDestination
import io.starsign.app.feature.sign.SignActivityPreloadResult
import io.starsign.app.feature.sign.SignActivityStageScaffold
import io.starsign.app.feature.sign.SignExecutionEffectHost
import io.starsign.app.feature.sign.SignExecutionStateHolder
import io.starsign.app.feature.sign.SignLocationPickerOverlay
import io.starsign.app.feature.sign.SignLocationSummaryRow
import io.starsign.app.feature.sign.SignPrefixTipsBlock
import io.starsign.app.feature.sign.dispatchSignExecutionEvent
import io.starsign.app.feature.sign.executeSignWithCaptcha
import io.starsign.app.feature.sign.executeWithLocationTightening
import io.starsign.app.feature.sign.resolveOtherUserSignInput
import io.starsign.app.feature.sign.verifySelfBeforeCloneSignIfNeeded
import io.starsign.app.navigation.toSignInput
import io.starsign.app.shell.LocalAppPreferences
import io.starsign.app.signer.ChaoxingPasswordSigner
import io.starsign.app.signer.ChaoxingSignHandler
import io.starsign.app.utilities.ChaoxingAnalyser
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.snackbarReport
import kotlin.time.Duration.Companion.seconds

@Serializable
data class PasswordSignDestination(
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
        ): PasswordSignDestination {
            return PasswordSignDestination(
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

private enum class PasswordCodeStatus {
    ENTERED, INPUTTING, PENDING, INCORRECT, CORRECT
}

private data class PasswordSignPreloadPayload(
    val numberCount: Int,
    val signOutData: ChaoxingSignOutEntity?,
    val isMapRequired: Boolean
)

@Composable
fun PasswordSignScreen(
    destination: PasswordSignDestination,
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
    val signer = remember(client, signInput) { ChaoxingPasswordSigner(client, signInput) }
    var captchaValidateParams by remember {
        mutableStateOf<CaptchaHandlerParams<ChaoxingPasswordSigner>>(null)
    }
    captchaValidateParams?.let { (captchaSigner, onResult) ->
        CaptchaHandlerDialog(
            captchaSigner,
            onResult,
            onDismiss = { captchaValidateParams = null }
        )
    }

    val snackbarHost = LocalSnackbarHostState.current
    val latestAlwaysForceSign by rememberUpdatedState(LocalAppPreferences.current.isAlwaysForceSign)
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val locationRepository = remember(context) { LocationRepository(context.chaoxingDataStore) }

    SignActivityStageScaffold(
        startTime = destination.startTime,
        endTime = destination.endTime,
        isLate = destination.isLate,
        onNavigateBack = navToCourseDetailDestination,
        loadActivity = {
            val activeSigner = if (destination.isCloneSession) {
                ChaoxingPasswordSigner(ChaoxingHttpClient.cloneInstance!!, signInput)
            } else {
                signer
            }
            val status = activeSigner.preSign(context)
            val isMapRequired = activeSigner.isPositionRequired()
            val (numberCount, signOutData) = activeSigner.getPasswordInfo()
            SignActivityPreloadResult(
                status = status,
                payload = PasswordSignPreloadPayload(
                    numberCount = numberCount,
                    signOutData = signOutData,
                    isMapRequired = isMapRequired
                )
            )
        }
    ) { payload, isSignForOther ->
        val isSigning = remember { mutableStateOf(false) }
        var passwordCode by remember { mutableStateOf("") }
        var isCheckingSuccess by remember { mutableStateOf<Boolean?>(null) }
        var locationData by remember { mutableStateOf<ChaoxingLocationSignEntity?>(null) }
        val locationTighteningTracker = remember { ChaoxingLocationTighteningTracker() }
        var isBypassSign by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            locationData = locationRepository.readClassSelectedLocation(destination.classId)
        }
        var isMapGetting by remember { mutableStateOf(false) }
        var pendingAutoSignAction by remember { mutableStateOf<(() -> Unit)?>(null) }
        val signStateHolder = remember { SignExecutionStateHolder() }
        val signExecutionState by signStateHolder.uiState.collectAsState()
        SignExecutionEffectHost(signStateHolder)
        val userSelections = remember {
            mutableStateListOf(!destination.isCloneSession && !isSignForOther)
        }

        val signHandler = remember {
            ChaoxingSignHandler.createWithAndroidContext<String>(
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
                        onAllSigningFinished = { isSigning.value = false }
                    )
                },
                onSelfSigning = { value ->
                    val selfPhoneNumber = ChaoxingHttpClient.instance!!.phoneNumber
                    executeWithLocationTightening(
                        phoneNumber = selfPhoneNumber,
                        currentLocation = locationData,
                        tracker = locationTighteningTracker,
                        onInvalidateLocation = { locationData = null },
                        isLocationRequired = payload.isMapRequired
                    ) { locationSnapshot ->
                        verifySelfBeforeCloneSignIfNeeded(
                            signer = signer,
                            context = context,
                            isCloneSession = destination.isCloneSession,
                            isAlwaysForceSign = latestAlwaysForceSign
                        )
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
                        onInvalidateLocation = { locationData = null },
                        isLocationRequired = payload.isMapRequired
                    ) { locationSnapshot ->
                        val otherClient = ChaoxingHttpRequesterPool.getRequester(
                            context,
                            session.phoneNumber
                        )
                        val otherSigner = ChaoxingPasswordSigner(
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
                                sign(value, locationSnapshot)
                            } else {
                                sign(value, locationSnapshot, captchaValidate)
                            }
                        }
                    }
                },
                onSigningFinished = { _, _, isOtherUser ->
                    coroutineScope.launch {
                        ChaoxingAnalyser.onPasswordSignEvent(context, isOtherUser)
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
                    isSigning = isSigning,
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
                    },
                    onRetrySignAction = { index, session, bypassChecking ->
                        signHandler.retryOtherUserSigning(session, index, bypassChecking)
                    },
                    isCloneSession = destination.isCloneSession,
                    suffixContent = {
                        if (payload.isMapRequired) {
                            SignLocationSummaryRow(
                                title = "签到位置：",
                                addressText = locationData?.address ?: "尚未选择位置",
                                buttonText = if (locationData == null) "选择位置" else "重新获取位置",
                                onSelectLocationClick = {
                                    pendingAutoSignAction = null
                                    isMapGetting = true
                                },
                                modifier = Modifier.padding(0.dp, 6.dp)
                            )
                        }
                        PasswordSignCodeInputSection(
                            numberCount = payload.numberCount,
                            isOldSignVersion = destination.isOldSignVersion,
                            passwordCode = passwordCode,
                            isBypassSign = isBypassSign,
                            isCheckingSuccess = isCheckingSuccess,
                            signer = signer,
                            onPasswordCodeChange = { passwordCode = it },
                            onBypassChange = { enabled ->
                                isBypassSign = enabled
                                passwordCode = ""
                                isCheckingSuccess = if (enabled) true else null
                            },
                            onCheckResultChange = { isCheckingSuccess = it }
                        )
                    }
                ) { isSelf, otherUserSessionList, _ ->
                    if (isCheckingSuccess != true) {
                        coroutineScope.launch {
                            snackbarHost.currentSnackbarData?.dismiss()
                            snackbarHost.showSnackbar(
                                "请先输入正确的数字签到码",
                                withDismissAction = true
                            )
                        }
                        return@OtherUserSelectorComponent
                    }
                    if (payload.isMapRequired && locationData == null) {
                        pendingAutoSignAction = {
                            isSigning.value = true
                            signHandler.startSigning(
                                passwordCode,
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
                        passwordCode,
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
                        val hadPendingSign = pendingAutoSignAction != null
                        pendingAutoSignAction = null
                        if (hadPendingSign) {
                            isSigning.value = false
                        }
                        isMapGetting = false
                    },
                    onLocationSelected = { selected ->
                        isMapGetting = false
                        locationData = selected
                        val pendingAction = pendingAutoSignAction
                        pendingAutoSignAction = null
                        pendingAction?.invoke()
                    }
                )
            }
        }
    }
}

@Composable
private fun PasswordSignCodeInputSection(
    numberCount: Int,
    isOldSignVersion: Boolean,
    passwordCode: String,
    isBypassSign: Boolean,
    isCheckingSuccess: Boolean?,
    signer: ChaoxingPasswordSigner,
    onPasswordCodeChange: (String) -> Unit,
    onBypassChange: (Boolean) -> Unit,
    onCheckResultChange: (Boolean?) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current
    val hapticFeedback = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    var isCheckingStatus by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(isCheckingStatus) {
        delay(1.seconds)
        if (isCheckingStatus == false) {
            isCheckingStatus = null
            onPasswordCodeChange("")
        }
    }

    Column {
        CommonCardTip(
            icon = if (isOldSignVersion) {
                R.drawable.ic_face_slightly_smiling
            } else {
                R.drawable.ic_face_slightly_frowning
            },
            containerColor = Color.DarkGray,
            text = {
                if (isOldSignVersion) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            buildAnnotatedString {
                                append("对于学习通的部分老版本签到，可以不输入签到码，点击")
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
                        Switch(
                            checked = isBypassSign,
                            onCheckedChange = onBypassChange
                        )
                    }
                } else {
                    Text(
                        "由于 StarSign 是一个完整在本机发送网络请求的软件，无法做到暴力大量发送网络请求破解签到码，目前只有在知道签到码的情况下才可以进行签到。",
                        color = Color.White,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.W500,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        )
        AnimatedVisibility(visible = !isBypassSign) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "请输入数字签到码：",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(0.dp, 6.dp)
                )
                BasicTextField(
                    value = passwordCode,
                    singleLine = true,
                    onValueChange = { newText ->
                        if (newText.length <= numberCount && newText.all { it.isDigit() }) {
                            onPasswordCodeChange(newText)
                            if (newText.length == numberCount) {
                                coroutineScope.launch {
                                    runCatching {
                                        signer.checkSignCode(newText).let { isValid ->
                                            onCheckResultChange(isValid)
                                            isCheckingStatus = isValid
                                            if (isValid) {
                                                hapticFeedback.performHapticFeedback(
                                                    HapticFeedbackType.Confirm
                                                )
                                                focusManager.clearFocus()
                                            } else {
                                                hapticFeedback.performHapticFeedback(
                                                    HapticFeedbackType.Reject
                                                )
                                            }
                                        }
                                    }.onFailure {
                                        isCheckingStatus = false
                                        it.snackbarReport(
                                            snackbarHost,
                                            coroutineScope,
                                            "签到码校验失败",
                                            hapticFeedback
                                        )
                                    }
                                }
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            if (it.isFocused) {
                                keyboardController?.show()
                            }
                        }
                        .wrapContentHeight(),
                    readOnly = isCheckingSuccess == true,
                    decorationBox = {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.Transparent),
                            horizontalArrangement = Arrangement.SpaceAround
                        ) {
                            for (i in 0 until numberCount) {
                                key(i) {
                                    val codeState = when {
                                        isCheckingStatus == true -> PasswordCodeStatus.CORRECT
                                        isCheckingStatus == false -> PasswordCodeStatus.INCORRECT
                                        i < passwordCode.length -> PasswordCodeStatus.ENTERED
                                        i == passwordCode.length -> PasswordCodeStatus.INPUTTING
                                        else -> PasswordCodeStatus.PENDING
                                    }
                                    val animatedContainerColor by animateColorAsState(
                                        when (codeState) {
                                            PasswordCodeStatus.ENTERED -> Color(0xFF2196F3)
                                            PasswordCodeStatus.CORRECT -> Color(0xFF43B244)
                                            PasswordCodeStatus.INCORRECT -> Color(0xFFF43E06)
                                            PasswordCodeStatus.INPUTTING -> Color.White
                                            PasswordCodeStatus.PENDING -> Color(0xFF9E9E9E)
                                        }
                                    )
                                    val elevation = when (codeState) {
                                        PasswordCodeStatus.INPUTTING -> 15.dp
                                        PasswordCodeStatus.PENDING -> 0.dp
                                        else -> 7.dp
                                    }
                                    val animatedTextColor by animateColorAsState(
                                        when (codeState) {
                                            PasswordCodeStatus.ENTERED,
                                            PasswordCodeStatus.CORRECT,
                                            PasswordCodeStatus.INCORRECT -> Color.White

                                            else -> Color.Gray
                                        }
                                    )
                                    Card(
                                        modifier = Modifier.size((276 / numberCount).dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = animatedContainerColor
                                        ),
                                        elevation = CardDefaults.cardElevation(
                                            defaultElevation = elevation
                                        )
                                    ) {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (codeState != PasswordCodeStatus.PENDING) {
                                                Text(
                                                    passwordCode.getOrElse(i) { '_' }.toString(),
                                                    style = TextStyle(
                                                        fontSize = (144 / numberCount).sp,
                                                        color = animatedTextColor,
                                                        textAlign = TextAlign.Center
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                )
            }
        }
    }
}
