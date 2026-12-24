/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import org.aquamarine5.brainspark.chaoxingsignfaker.components.UserSelectionChange
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSignEvent
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.SignHapticType
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.FaceRecognitionData
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport

private fun HapticFeedback.performSignHaptic(type: SignHapticType) {
    performHapticFeedback(
        when (type) {
            SignHapticType.CONFIRM -> HapticFeedbackType.Confirm
            SignHapticType.REJECT -> HapticFeedbackType.Reject
        }
    )
}

/**
 * 消费 [SignExecutionStateHolder] 队列中的一次性触感反馈与 Snackbar 提示。
 */
@Composable
fun SignExecutionEffectHost(stateHolder: SignExecutionStateHolder) {
    val uiState by stateHolder.uiState.collectAsState()
    val snackbarHost = LocalSnackbarHostState.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(stateHolder, uiState.pendingEffects) {
        uiState.pendingEffects.forEach { pending ->
            val effect = stateHolder.consumeEffect(pending.id) ?: return@forEach
            when (effect) {
                is SignUiEffect.Haptic -> {
                    hapticFeedback.performSignHaptic(effect.type)
                }

                is SignUiEffect.SnackbarMessage -> {
                    snackbarHost.displaySnackbar(effect.message, coroutineScope)
                    effect.haptic?.let { hapticFeedback.performSignHaptic(it) }
                }

                is SignUiEffect.ErrorReport -> {
                    effect.throwable.snackbarReport(
                        snackbarHostState = snackbarHost,
                        coroutineScope = coroutineScope,
                        prefixTips = effect.prefix,
                        hapticFeedback = hapticFeedback
                    )
                }
            }
        }
    }
}

/**
 * 统一分发 [ChaoxingSignEvent] 到状态持有者、选择状态、人脸识别状态及完成回调。
 */
suspend fun dispatchSignExecutionEvent(
    event: ChaoxingSignEvent,
    stateHolder: SignExecutionStateHolder,
    context: Context,
    onSelectionChange: (UserSelectionChange) -> Unit,
    onAllSigningFinished: suspend (isSuccessful: Boolean) -> Unit,
    faceRecognitionData: FaceRecognitionData? = null,
    onCurrentTargetChanged: ((Int?) -> Unit)? = null
) {
    stateHolder.applyEvent(event)
    when (event) {
        is ChaoxingSignEvent.DeselectTarget -> {
            onSelectionChange(UserSelectionChange.Set(event.statusIndex, false))
        }

        is ChaoxingSignEvent.FaceOutcome -> {
            if (event.isSuccess) {
                faceRecognitionData?.markSuccess(event.phoneNumber, event.otherUserSessionList)
            } else if (event.isFaceException) {
                faceRecognitionData?.markFailure(event.phoneNumber, event.otherUserSessionList)
            }
            faceRecognitionData?.reportUsage(context, event.phoneNumber, event.isFaceException)
        }

        is ChaoxingSignEvent.CurrentTargetChanged -> {
            onCurrentTargetChanged?.invoke(event.target)
        }

        is ChaoxingSignEvent.AllFinished -> {
            onAllSigningFinished(event.isSuccessful)
        }

        else -> Unit
    }
}
