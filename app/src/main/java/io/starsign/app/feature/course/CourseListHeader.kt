/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.course

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.components.NewFeatureTipsCard
import io.starsign.app.ui.theme.LocalHasCustomBackground

/**
 * 课程页顶部快捷入口：从群聊列表查找签到 + 扫描签到二维码快速跳转。
 */
@Composable
internal fun CourseQuickActionsRow(
    onOpenGroupList: () -> Unit,
    onOpenQRCodeScanner: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedButton(
            onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onOpenGroupList()
            },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.weight(1f)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painter = painterResource(R.drawable.ic_users_round),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    "从群聊列表\n查找签到",
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 10.sp,
                        maxFontSize = 14.sp
                    )
                )
            }
        }
        OutlinedButton(
            onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onOpenQRCodeScanner()
            },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.weight(1f)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painter = painterResource(R.drawable.ic_scan_qr_code),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    "扫描签到二维码\n快速跳转",
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 10.sp,
                        maxFontSize = 14.sp
                    )
                )
            }
        }
    }
}

/**
 * 滑块验证码自动识别模型新功能提示卡，通过回调交由数据层持久化关闭状态。
 */
@Composable
internal fun CaptchaAutoResolveTipCard(
    isVisible: Boolean,
    onDismiss: () -> Unit
) {
    val displayState = remember { mutableStateOf(isVisible) }
    displayState.value = isVisible

    NewFeatureTipsCard(
        isDisplay = displayState,
        tipsContent = {
            val brainIconId = "brain_icon"
            Text(
                buildAnnotatedString {
                    append("现在验证码会通过内置的识别模型自动滑动完成了，自动完成的验证码会以")
                    appendInlineContent(brainIconId, "[模型自动识别]")
                    append("显示，感谢 @0x77786d 提供的模型支持。")
                },
                inlineContent = mapOf(
                    brainIconId to InlineTextContent(
                        Placeholder(
                            width = 16.sp,
                            height = 16.sp,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.Center
                        )
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_brain_circuit),
                            contentDescription = "模型自动识别"
                        )
                    }
                ),
                fontSize = 14.sp,
                lineHeight = 16.sp
            )
        }
    ) {
        onDismiss()
    }
}

/**
 * 课程列表吸顶搜索框。
 */
@Composable
internal fun CourseSearchBar(
    query: String,
    onQueryChange: (String) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val hasCustomBackground = LocalHasCustomBackground.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            color = if (hasCustomBackground) {
                MaterialTheme.colorScheme.surface.copy(alpha = 0.84f)
            } else {
                MaterialTheme.colorScheme.background
            },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 3.dp),
                placeholder = { Text("搜索课程名称 / 老师 / 学校") },
                leadingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_search),
                        contentDescription = "搜索"
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onQueryChange("")
                        }) {
                            Icon(
                                painterResource(R.drawable.ic_x),
                                contentDescription = "清除搜索"
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(18.dp)
            )
        }
    }
}
