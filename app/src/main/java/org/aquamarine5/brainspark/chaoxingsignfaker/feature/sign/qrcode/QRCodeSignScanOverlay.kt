/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.qrcode

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.google.mlkit.vision.barcode.common.Barcode
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.QRCodeScanComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignStatus
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalImageLoader

/**
 * 动态二维码连续代签时的队列展示快照。
 */
data class QRCodeContinuousQueueUiState(
    val isActive: Boolean = false,
    val currentTarget: Int? = null,
    val targets: List<Int> = emptyList(),
    val names: List<String> = emptyList(),
    val avatars: List<String?> = emptyList()
)

/**
 * 二维码签到扫码浮层：承载扫码预览、异常/过期提示胶囊以及连续代签进度条。
 */
@Composable
fun QRCodeSignScanOverlay(
    isVisible: Boolean,
    isScanPaused: MutableState<Boolean>,
    isParsing: MutableState<Boolean>,
    isQrCodeIllegal: Boolean,
    illegalPromptText: String,
    queueState: QRCodeContinuousQueueUiState,
    signStatuses: List<ChaoxingSignStatus>,
    onClose: () -> Unit,
    onScanResult: (Barcode) -> Unit
) {
    val resources = LocalResources.current
    val latestIsVisible by rememberUpdatedState(isVisible)
    val latestOnScanResult by rememberUpdatedState(onScanResult)

    // 隐藏态与退场动画期间立即暂停扫描，拦截 400ms slideOut 内相机帧与相册迟到回调。
    LaunchedEffect(isVisible) {
        if (!isVisible) {
            isScanPaused.value = true
        }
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
        BackHandler(isVisible) {
            onClose()
        }
        QRCodeScanComponent(
            isPause = isScanPaused,
            isLoading = isParsing,
            onClose = onClose,
            onScanResult = { barcode ->
                if (!latestIsVisible || isScanPaused.value) return@QRCodeScanComponent
                latestOnScanResult(barcode)
            }
        ) {
            Column(
                modifier = Modifier
                    .offset(
                        y = Dp(resources.displayMetrics.run {
                            0.66f * heightPixels / density
                        }) - 48.dp
                    )
                    .zIndex(2f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Crossfade(isQrCodeIllegal) { isIllegal ->
                    if (isIllegal) {
                        Row(
                            modifier = Modifier
                                .background(Color(0x72F1441D), RoundedCornerShape(8.dp))
                                .border(
                                    BorderStroke(2.dp, Color(0xFFF1441D)),
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_octagon_alert),
                                contentDescription = "Illegal QR Code"
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(illegalPromptText)
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .background(Color(0x88888888), RoundedCornerShape(8.dp))
                                .border(
                                    BorderStroke(2.dp, Color(0xFF444444)),
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_scan_qr_code),
                                contentDescription = "Scan QR Code"
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("扫描签到二维码")
                        }
                    }
                }
                val currentTarget = queueState.currentTarget
                if (queueState.isActive && queueState.targets.isNotEmpty() && currentTarget != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val outerStatusIndex = if (currentTarget == -1) 0 else currentTarget + 1
                    val isOuterSuccess = signStatuses.getOrNull(outerStatusIndex)?.isSuccess == true
                    val isDarkTheme = isSystemInDarkTheme()
                    val queueChipBackground =
                        if (isDarkTheme) Color(0xCC1C1C1C) else Color(0xCCFFFFFF)
                    val queueChipBorder =
                        if (isDarkTheme) Color(0xFFBBBBBB) else Color(0xFF444444)
                    val queueChipContent = if (isDarkTheme) Color.White else Color.Black
                    Row(
                        modifier = Modifier
                            .background(queueChipBackground, RoundedCornerShape(8.dp))
                            .border(
                                BorderStroke(2.dp, queueChipBorder),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text("为", color = queueChipContent)
                        Spacer(modifier = Modifier.width(6.dp))
                        Crossfade(targetState = currentTarget) { target ->
                            val currentPos = queueState.targets.indexOf(target).coerceAtLeast(0)
                            val currentName = queueState.names.getOrNull(currentPos).orEmpty()
                            val currentAvatar = queueState.avatars.getOrNull(currentPos)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                AsyncImage(
                                    model = currentAvatar,
                                    imageLoader = LocalImageLoader.current,
                                    contentDescription = "头像",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(currentName, color = queueChipContent)
                            }
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("签到中", color = queueChipContent)
                        Spacer(modifier = Modifier.width(6.dp))
                        if (isOuterSuccess) {
                            Icon(
                                painterResource(R.drawable.ic_check),
                                contentDescription = "已签到",
                                tint = Color(0xFF4CAF50),
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = queueChipContent,
                                strokeWidth = 2.dp
                            )
                        }
                    }
                }
            }
        }
    }
}
