/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.qrcode

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.NewFeatureTipsCard
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.AppTooltipKey
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.TooltipRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignLocationSummaryRow

/**
 * 二维码签到页底部区域：已选位置恢复气泡提示、位置修改入口以及连续扫码功能提示卡。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QRCodeSignLocationSuffix(
    locationData: ChaoxingLocationSignEntity?,
    tooltipRepository: TooltipRepository,
    isDisplayKeepScanningTips: MutableState<Boolean>,
    onReselectLocation: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val tooltipState = rememberTooltipState(isPersistent = true)
    LaunchedEffect(Unit) {
        if (!tooltipRepository.isLearnt(AppTooltipKey.RESTORE_LOCATION_OF_QRCODE_SIGN)) {
            tooltipState.show()
        }
    }
    AnimatedVisibility(
        visible = locationData != null,
        enter = slideInHorizontally()
    ) {
        TooltipBox(
            onDismissRequest = {},
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                TooltipAnchorPosition.Below,
                13.dp
            ),
            hasAction = true,
            tooltip = {
                RichTooltip(
                    maxWidth = 200.dp,
                    caretShape = TooltipDefaults.caretShape(DpSize(14.dp, 7.dp))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(2.dp, 6.dp, 0.dp, 6.dp)
                    ) {
                        Text(
                            "现在二维码签到的位置会自动保存起来，再次扫码签到时就无需重新获取位置。",
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                tooltipState.dismiss()
                                coroutineScope.launch(Dispatchers.IO) {
                                    tooltipRepository.markLearnt(
                                        AppTooltipKey.RESTORE_LOCATION_OF_QRCODE_SIGN
                                    )
                                }
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_x),
                                contentDescription = "关闭提示"
                            )
                        }
                    }
                }
            },
            state = tooltipState
        ) {
            SignLocationSummaryRow(
                title = "选定的签到位置：",
                addressText = locationData?.address ?: "地址获取中...",
                buttonText = "重新获取位置",
                onSelectLocationClick = onReselectLocation
            )
        }
    }
    NewFeatureTipsCard(
        isDisplayKeepScanningTips,
        tipsText = "在新版本中，如果需要为很多人进行动态的二维码签到，请手持手机保持在扫描二维码界面，等待为所有用户签到完毕后扫描页面会自动退出，无需担心二维码已过期的问题。"
    ) {
        tooltipRepository.markLearnt(AppTooltipKey.QRCODE_SUPPORT_KEEP_SCANNING)
    }
}
