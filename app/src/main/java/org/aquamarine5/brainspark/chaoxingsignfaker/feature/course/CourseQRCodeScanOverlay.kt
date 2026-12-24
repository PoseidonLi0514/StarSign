/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.course

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingSignHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.components.QRCodeScanComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.navigation.toSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.LocalAppPreferences
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingQRCodeSigner
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingPredictableException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.logUnexpectedError
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport
import kotlin.time.Duration.Companion.seconds

/**
 * 课程页内置二维码快速跳转扫码覆盖层，管理扫码暂停/解析态与返回键关闭。
 */
@Composable
internal fun CourseQRCodeScanOverlay(
    isVisible: Boolean,
    isCloneSession: Boolean,
    onClose: () -> Unit,
    onNavigateToSignActivity: (SignDestination) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val snackbarHost = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()
    val isDevelopedMode = LocalAppPreferences.current.isDevelopedMode

    // 隐藏态与退出动画期间保持暂停，避免 400ms slideOut 动画内相机组件继续回调触发重复导航。
    val isQRCodeScanPause = remember { mutableStateOf(!isVisible) }
    val isQRCodeResolving = remember { mutableStateOf(false) }
    var scanSessionId by remember { mutableLongStateOf(0L) }
    var resolveJob by remember { mutableStateOf<Job?>(null) }
    val latestIsVisible by rememberUpdatedState(isVisible)

    LaunchedEffect(isVisible) {
        scanSessionId += 1L
        resolveJob?.cancel()
        resolveJob = null
        isQRCodeResolving.value = false
        isQRCodeScanPause.value = !isVisible
    }

    val closeScanner = {
        scanSessionId += 1L
        resolveJob?.cancel()
        resolveJob = null
        isQRCodeResolving.value = false
        isQRCodeScanPause.value = true
        onClose()
    }

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInHorizontally(
            initialOffsetX = { it },
            animationSpec = tween(300)
        ),
        exit = slideOutHorizontally(
            animationSpec = tween(400),
            targetOffsetX = { (it * 1.5).toInt() }
        )
    ) {
        BackHandler(enabled = isVisible, onBack = closeScanner)
        QRCodeScanComponent(
            isPause = isQRCodeScanPause,
            isLoading = isQRCodeResolving,
            onClose = closeScanner,
            onScanResult = { barcode ->
                if (!latestIsVisible || isQRCodeScanPause.value) return@QRCodeScanComponent
                val activeSessionId = scanSessionId
                isQRCodeScanPause.value = true
                isQRCodeResolving.value = true
                resolveJob?.cancel()
                resolveJob = coroutineScope.launch {
                    runCatching {
                        val parseResult = ChaoxingQRCodeSigner.parseQRCode(barcode)
                        val httpClient = ChaoxingHttpClient.getClientInstanceOrClone(isCloneSession)
                            ?: throw ChaoxingPredictableException("请先登录后再扫描签到二维码")
                        ChaoxingSignHelper.resolveScannedQRCodeTarget(
                            httpClient,
                            parseResult,
                            isCloneSession
                        ).toSignDestination()
                    }.onSuccess { scannedDestination ->
                        if (!latestIsVisible || scanSessionId != activeSessionId) return@onSuccess
                        scanSessionId += 1L
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        isQRCodeResolving.value = false
                        // 成功后保持暂停直至下一次打开，防止退出动画期间再次消费同一二维码。
                        onClose()
                        onNavigateToSignActivity(scannedDestination)
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
                        if (!latestIsVisible || scanSessionId != activeSessionId) return@onFailure
                        (throwable as? ChaoxingQRCodeSigner.QRCodeParseException)?.let {
                            if (isDevelopedMode) {
                                snackbarHost.displaySnackbar(it.rawValue, coroutineScope)
                            }
                        } ?: throwable.logUnexpectedError()
                        throwable.snackbarReport(
                            snackbarHost,
                            coroutineScope,
                            "无法识别该签到二维码",
                            hapticFeedback
                        )
                        isQRCodeResolving.value = false
                        delay(1.seconds)
                        if (latestIsVisible && scanSessionId == activeSessionId) {
                            isQRCodeScanPause.value = false
                        }
                    }
                }
            }
        ) {}
    }
}
