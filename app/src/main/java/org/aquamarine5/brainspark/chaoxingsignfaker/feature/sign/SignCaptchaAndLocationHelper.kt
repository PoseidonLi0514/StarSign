/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingCourseHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpRequester
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerParams
import org.aquamarine5.brainspark.chaoxingsignfaker.components.GetLocationComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationDetailEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSnapshot
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationTighteningTracker
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignResult
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSigner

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
 * 通用滑块验证码二次提交协作：若首次签到返回 true（需要验证码），挂起等待弹窗结果后再带 validate 重试。
 */
suspend fun <S : ChaoxingSigner> executeSignWithCaptcha(
    signer: S,
    onRequestCaptcha: (CaptchaHandlerParams<S>) -> Unit,
    performSign: suspend S.(captchaValidate: String?) -> Boolean
): ChaoxingSignResult {
    return if (signer.performSign(null)) {
        val resolution = suspendCancellableCoroutine { continuation ->
            onRequestCaptcha(
                signer to { captchaResult ->
                    if (continuation.isActive) {
                        continuation.resumeWith(captchaResult)
                    }
                }
            )
        }
        signer.performSign(resolution.validate)
        ChaoxingSignResult(
            isCaptchaSigning = true,
            isCaptchaResolvedByModel = resolution.resolvedByModel
        )
    } else {
        ChaoxingSignResult(
            isCaptchaSigning = false,
            isCaptchaResolvedByModel = false
        )
    }
}

/**
 * 统一处理定位随机偏移与“不在范围内”收紧策略，并在位置确定无效时通知页面清空缓存位置。
 */
suspend fun executeWithLocationTightening(
    phoneNumber: String,
    currentLocation: ChaoxingLocationSignEntity?,
    tracker: ChaoxingLocationTighteningTracker,
    onInvalidateLocation: () -> Unit,
    onFailureExtra: suspend (Throwable) -> Unit = {},
    block: suspend (locationSnapshot: ChaoxingLocationSnapshot?) -> ChaoxingSignResult
): Result<ChaoxingSignResult> {
    val locationSnapshot = currentLocation?.let {
        tracker.createSnapshot(phoneNumber, it)
    }
    return runCatching {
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
        BackHandler(isVisible) {
            onCancel()
        }
        GetLocationComponent(
            locationInfo = locationInfo,
            classId = classId,
            confirmButtonText = { Text(confirmButtonText) },
            onLocationResult = onLocationSelected
        )
    }
}
