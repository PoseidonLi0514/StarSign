/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.sign

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import io.starsign.app.components.CenterCircularProgressIndicator
import io.starsign.app.components.NetworkExceptionComponent
import io.starsign.app.components.NotReadyToSignNoticeComponent
import io.starsign.app.components.OldSignVersionWarningTips
import io.starsign.app.components.SignOutRedirectTips
import io.starsign.app.components.SignPotentialWarningTips
import io.starsign.app.entity.ChaoxingSignActivityStatus
import io.starsign.app.entity.ChaoxingSignOutEntity
import io.starsign.app.entity.SignDestination
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.snackbarReport

/**
 * 签到活动预加载结果：包含签到就绪状态与各签到方式特化的载荷数据。
 */
data class SignActivityPreloadResult<T>(
    val status: ChaoxingSignActivityStatus,
    val payload: T
)

/**
 * 签到页通用阶段骨架：统一承载首次加载、失败重试、未就绪/已签到/已过期提示以及进入就绪态过渡，
 * 各签到页只需提供 loadActivity 与 readyContent，保留各自专属的输入控件与状态。
 */
@Composable
fun <T> SignActivityStageScaffold(
    startTime: Long?,
    endTime: Long?,
    isLate: Boolean,
    onNavigateBack: () -> Unit,
    loadActivity: suspend () -> SignActivityPreloadResult<T>,
    readyContent: @Composable (payload: T, isSignForOther: Boolean) -> Unit
) {
    val snackbarHost = LocalSnackbarHostState.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    var loadResult by remember { mutableStateOf<Result<SignActivityPreloadResult<T>>?>(null) }
    var signActivityStatus by remember { mutableStateOf<ChaoxingSignActivityStatus?>(null) }
    var isSignForOther by remember { mutableStateOf(false) }
    var loadJob by remember { mutableStateOf<Job?>(null) }

    suspend fun performLoad() {
        val result = runCatching {
            loadActivity()
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
            throwable.snackbarReport(
                snackbarHost,
                coroutineScope,
                "获取签到信息失败",
                hapticFeedback
            )
        }
        result.onSuccess { preload ->
            signActivityStatus = preload.status
        }
        loadResult = result
    }

    LaunchedEffect(Unit) {
        performLoad()
    }

    Crossfade(loadResult) { state ->
        if (state == null) {
            CenterCircularProgressIndicator()
        } else if (state.isFailure) {
            NetworkExceptionComponent(state.exceptionOrNull()!!) {
                if (loadJob?.isActive == true) return@NetworkExceptionComponent
                loadResult = null
                loadJob = coroutineScope.launch {
                    try {
                        performLoad()
                    } finally {
                        loadJob = null
                    }
                }
            }
        } else {
            val payload = state.getOrThrow().payload
            Crossfade(signActivityStatus) { status ->
                when {
                    status == null -> CenterCircularProgressIndicator()
                    status != ChaoxingSignActivityStatus.READY_TO_SIGN -> {
                        Box(modifier = Modifier.padding(8.dp, 0.dp, 8.dp, 8.dp)) {
                            NotReadyToSignNoticeComponent(
                                onSignForOtherUser = {
                                    signActivityStatus = ChaoxingSignActivityStatus.READY_TO_SIGN
                                    isSignForOther = true
                                },
                                onDismiss = {
                                    signActivityStatus = ChaoxingSignActivityStatus.READY_TO_SIGN
                                },
                                isExpiredSign = status == ChaoxingSignActivityStatus.EXPIRED,
                                navBack = onNavigateBack
                            )
                            if (startTime != null) {
                                SignPotentialWarningTips(
                                    startTime,
                                    endTime,
                                    isLate,
                                    isPadding = true
                                )
                            }
                        }
                    }

                    else -> readyContent(payload, isSignForOther)
                }
            }
        }
    }
}

/**
 * 签到页通用顶部提示组合：老版本警告、签退跳转卡片与潜在迟到/超时风险提示。
 */
@Composable
fun SignPrefixTipsBlock(
    isOldSignVersion: Boolean,
    signOutEntity: ChaoxingSignOutEntity?,
    startTime: Long?,
    endTime: Long?,
    isLate: Boolean,
    isCloneSession: Boolean = false,
    onNavigateToOtherSign: (SignDestination) -> Unit
) {
    if (isOldSignVersion) {
        OldSignVersionWarningTips()
    }
    if (signOutEntity != null) {
        SignOutRedirectTips(signOutEntity, isCloneSession = isCloneSession) { destination ->
            onNavigateToOtherSign(destination)
        }
    }
    if (startTime != null) {
        SignPotentialWarningTips(startTime, endTime, isLate)
    }
}
