/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.sign

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.entity.ChaoxingSignStatus
import io.starsign.app.ui.theme.Orange

/**
 * 单个目标的签到结果展示组件（从 entity.ChaoxingSignStatus 迁入展示层）。
 */
@Composable
fun SignResultCard(
    status: ChaoxingSignStatus,
    onRetry: (() -> Unit)? = null,
    isRetryEnabled: Boolean = true
) {
    val hapticFeedback = LocalHapticFeedback.current
    when (status.isSuccess) {
        true -> {
            Icon(painterResource(R.drawable.ic_check), "签到成功")
        }

        false -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                if (onRetry != null) {
                    IconButton(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onRetry()
                        },
                        enabled = isRetryEnabled
                    ) {
                        Icon(painterResource(R.drawable.ic_refresh_rounded), null)
                    }
                }
                Text(
                    status.error,
                    color = when (status.error) {
                        ChaoxingSignStatus.ALREADY_SIGNED_MESSAGE -> LocalContentColor.current
                        ChaoxingSignStatus.LATE_SIGN_MESSAGE -> Orange
                        else -> Color(0xFFF43E06)
                    },
                    lineHeight = 16.sp
                )
            }
        }

        null -> {
            if (status.isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
            } else if (status.error.isNotEmpty()) {
                Text(
                    status.error,
                    color = Orange,
                    lineHeight = 16.sp
                )
            }
        }
    }
}
