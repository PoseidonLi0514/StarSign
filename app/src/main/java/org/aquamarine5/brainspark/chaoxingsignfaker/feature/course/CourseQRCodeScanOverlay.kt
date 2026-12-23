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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingSignHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.components.QRCodeScanComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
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

    val isQRCodeScanPause = remember { mutableStateOf(false) }
    val isQRCodeResolving = remember { mutableStateOf(false) }

    LaunchedEffect(isVisible) {
        if (!isVisible) {
            isQRCodeScanPause.value = false
            isQRCodeResolving.value = false
        }
    }

    val closeScanner = {
        isQRCodeResolving.value = false
        isQRCodeScanPause.value = false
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
                if (isQRCodeScanPause.value) return@QRCodeScanComponent
                isQRCodeScanPause.value = true
                isQRCodeResolving.value = true
                coroutineScope.launch {
                    runCatching {
                        val parseResult = ChaoxingQRCodeSigner.parseQRCode(barcode)
                        val httpClient = ChaoxingHttpClient.getClientInstanceOrClone(isCloneSession)
                            ?: throw ChaoxingPredictableException("请先登录后再扫描签到二维码")
                        ChaoxingSignHelper.getScannedQRCodeDestination(
                            httpClient,
                            parseResult,
                            isCloneSession
                        )
                    }.onSuccess { scannedDestination ->
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        isQRCodeResolving.value = false
                        onClose()
                        onNavigateToSignActivity(scannedDestination)
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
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
                        isQRCodeScanPause.value = false
                    }
                }
            }
        ) {}
    }
}
