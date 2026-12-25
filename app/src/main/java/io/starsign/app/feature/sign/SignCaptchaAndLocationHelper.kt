/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.sign

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import io.starsign.app.api.ChaoxingCaptchaPredictor.CaptchaResolution
import io.starsign.app.api.ChaoxingCourseHelper
import io.starsign.app.api.ChaoxingHttpRequester
import io.starsign.app.components.CaptchaHandlerParams
import io.starsign.app.components.GetLocationComponent
import io.starsign.app.entity.ChaoxingLocationDetailEntity
import io.starsign.app.entity.ChaoxingLocationSignEntity
import io.starsign.app.entity.ChaoxingLocationSnapshot
import io.starsign.app.entity.ChaoxingLocationTighteningTracker
import io.starsign.app.entity.ChaoxingSignInput
import io.starsign.app.entity.ChaoxingSignResult
import io.starsign.app.signer.ChaoxingSigner
import io.starsign.app.utilities.checkPredictable

/**
 * 为代签目标解析 classId：在强制签到、跳过状态检查或老版本课程签到时尝试按 courseId 回查真实 classId。
 */
suspend fun resolveOtherUserSignInput(
    client: ChaoxingHttpRequester,
    signInput: ChaoxingSignInput,
    isAlwaysForceSign: Boolean,
    isBypassChecking: Boolean
): ChaoxingSignInput {
    val shouldResolveClassId =
        isAlwaysForceSign || isBypassChecking || (signInput.isOldSignVersion && signInput.courseId > 0L)
    if (!shouldResolveClassId) return signInput
    val resolvedClassId = ChaoxingCourseHelper.getClassIdFromCourseId(
        client,
        signInput.courseId
    ).getOrNull() ?: signInput.classId
    return signInput.copy(classId = resolvedClassId)
}

/**
 * 克隆模式下预加载使用的是被克隆账号，本人（主账号）在发起签到前需补跑状态与班级归属校验，
 * 避免主账号不在该班级或已签到时误提交或中断连续批量队列。
 */
suspend fun verifySelfBeforeCloneSignIfNeeded(
    signer: ChaoxingSigner,
    context: Context,
    isCloneSession: Boolean,
    isAlwaysForceSign: Boolean
) {
    if (isCloneSession && !isAlwaysForceSign) {
        signer.checkSignStatusThrowException(context)
    }
}

const val MAX_CAPTCHA_RETRY_ATTEMPTS = 3

/**
 * 通用滑块验证码二次提交协作：若首次签到返回 true（需要验证码），挂起等待弹窗结果后再带 validate 重试，
 * 并检查二次提交返回值；超出上限仍要求校验时抛出 [ChaoxingSigner.CaptchaCheckException]。
 */
suspend fun <S> executeSignWithCaptcha(
    signer: S,
    onRequestCaptcha: (CaptchaHandlerParams<S>) -> Unit,
    maxCaptchaAttempts: Int = MAX_CAPTCHA_RETRY_ATTEMPTS,
    performSign: suspend S.(captchaValidate: String?) -> Boolean
): ChaoxingSignResult {
    var needsCaptcha = signer.performSign(null)
    if (!needsCaptcha) {
        return ChaoxingSignResult(
            isCaptchaSigning = false,
            isCaptchaResolvedByModel = false
        )
    }
    val maxAttempts = maxCaptchaAttempts.coerceAtLeast(1)
    for (attempt in 1..maxAttempts) {
        val resolution = suspendCancellableCoroutine<CaptchaResolution> { continuation ->
            val request: CaptchaHandlerParams<S> = signer to { captchaResult ->
                if (continuation.isActive) {
                    continuation.resumeWith(captchaResult)
                }
            }
            continuation.invokeOnCancellation {
                onRequestCaptcha(null)
            }
            onRequestCaptcha(request)
        }
        needsCaptcha = signer.performSign(resolution.validate)
        if (!needsCaptcha) {
            return ChaoxingSignResult(
                isCaptchaSigning = true,
                isCaptchaResolvedByModel = resolution.resolvedByModel
            )
        }
    }
    throw ChaoxingSigner.CaptchaCheckException("滑块验证码多次校验未通过，请重试")
}

/**
 * 统一处理定位随机偏移与“不在范围内”收紧策略，并在位置确定无效时通知页面清空缓存位置。
 */
suspend fun executeWithLocationTightening(
    phoneNumber: String,
    currentLocation: ChaoxingLocationSignEntity?,
    tracker: ChaoxingLocationTighteningTracker,
    onInvalidateLocation: () -> Unit,
    isLocationRequired: Boolean = false,
    onFailureExtra: suspend (Throwable) -> Unit = {},
    block: suspend (locationSnapshot: ChaoxingLocationSnapshot?) -> ChaoxingSignResult
): Result<ChaoxingSignResult> {
    return runCatching {
        if (isLocationRequired) {
            checkPredictable(currentLocation != null) { "签到位置尚未选择，请先选择位置" }
        }
        val locationSnapshot = currentLocation?.let {
            tracker.createSnapshot(phoneNumber, it)
        }
        block(locationSnapshot).also {
            currentLocation?.let { tracker.markSucceeded(it) }
        }
    }.onFailure { throwable ->
        if (throwable is CancellationException) throw throwable
        onFailureExtra(throwable)
        if (throwable is ChaoxingSigner.WrongPositionException && currentLocation != null) {
            if (throwable.isAlreadyDisabledRandomizedLocation) {
                if (!tracker.isLocationConfirmedValid(currentLocation)) {
                    onInvalidateLocation()
                }
            } else {
                tracker.markTightened(phoneNumber, currentLocation)
            }
        }
    }
}

@Composable
fun SignLocationSummaryRow(
    title: String,
    addressText: String,
    buttonText: String,
    onSelectLocationClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hapticFeedback = LocalHapticFeedback.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(addressText)
        }
        Button(onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onSelectLocationClick()
        }) {
            Text(buttonText)
        }
    }
}

@Composable
fun SignLocationPickerOverlay(
    isVisible: Boolean,
    classId: Int,
    confirmButtonText: String,
    locationInfo: ChaoxingLocationDetailEntity? = null,
    onCancel: () -> Unit,
    onLocationSelected: (ChaoxingLocationSignEntity) -> Unit
) {
    // 仅在由隐藏切为可见时递增会话序号，确保 300ms 退场动画期间保持锁定，再次打开时可靠复位
    var openSessionId by remember { mutableIntStateOf(0) }
    var previousVisible by remember { mutableStateOf(false) }
    if (isVisible && !previousVisible) {
        openSessionId++
    }
    previousVisible = isVisible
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
        // 防止 300ms 退场动画期间连点确认按钮导致 onLocationSelected 重复触发
        var hasDeliveredSelection by remember(openSessionId) { mutableStateOf(false) }
        BackHandler(isVisible) {
            onCancel()
        }
        GetLocationComponent(
            locationInfo = locationInfo,
            classId = classId,
            confirmButtonText = { Text(confirmButtonText) },
            submissionSessionKey = openSessionId,
            onLocationResult = { selected ->
                if (!hasDeliveredSelection) {
                    hasDeliveredSelection = true
                    onLocationSelected(selected)
                }
            }
        )
    }
}
