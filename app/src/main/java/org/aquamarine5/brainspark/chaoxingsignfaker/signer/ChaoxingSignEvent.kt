/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.signer

import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession

/**
 * 底层签到流程请求的语义化触感类型，由 UI 层映射到具体平台的 HapticFeedbackType。
 */
enum class SignHapticType {
    CONFIRM,
    REJECT
}

/**
 * 底层 [ChaoxingSignHandler] 向上抛出的只读状态与一次性交互事件。
 * 底层不再持有 Compose 可变列表、SnackbarHostState 或 HapticFeedback，统一由上层状态持有者消费并渲染。
 */
sealed interface ChaoxingSignEvent {
    data class StatusLoading(val statusIndex: Int) : ChaoxingSignEvent

    data class StatusLoadingCleared(val statusIndex: Int) : ChaoxingSignEvent

    data class StatusSucceeded(
        val statusIndex: Int,
        val isLate: Boolean,
        val isCaptchaResolvedByModel: Boolean
    ) : ChaoxingSignEvent

    data class StatusFailed(
        val statusIndex: Int,
        val throwable: Throwable,
        val isSessionObsoleted: Boolean = false
    ) : ChaoxingSignEvent

    data class DeselectTarget(val statusIndex: Int) : ChaoxingSignEvent

    data class CurrentTargetChanged(val target: Int?) : ChaoxingSignEvent

    data class FaceOutcome(
        val phoneNumber: String,
        val isSuccess: Boolean,
        val isFaceException: Boolean,
        val otherUserSessionList: List<ChaoxingOtherUserSession?>
    ) : ChaoxingSignEvent

    data class SnackbarMessage(
        val message: String,
        val haptic: SignHapticType? = null
    ) : ChaoxingSignEvent

    data class ErrorReport(
        val throwable: Throwable,
        val prefix: String
    ) : ChaoxingSignEvent

    data class AllFinished(val isSuccessful: Boolean) : ChaoxingSignEvent
}
