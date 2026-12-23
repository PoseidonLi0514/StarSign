/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.AnalyserCard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CustomizeClientCard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.LocalStarSignCardPalette

/**
 * 账号信息与常用功能区块：展示当前登录用户、登出入口、常用签到位置、统计卡与客户端预设卡。
 */
@Composable
internal fun AccountSection(
    account: SettingsAccountInfo?,
    imageLoader: ImageLoader,
    onRequestSignoff: () -> Unit,
    onNavigateFavoriteLocation: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val cardPalette = LocalStarSignCardPalette.current

    account?.let { entity ->
        Card(
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, cardPalette.accountBorder),
            colors = CardDefaults.cardColors(
                containerColor = cardPalette.accountContainer,
                contentColor = cardPalette.accountContent
            )
        ) {
            Row(
                modifier = Modifier
                    .padding(24.dp, 8.dp)
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    entity.avatarUrl,
                    imageLoader = imageLoader,
                    contentDescription = "头像",
                    modifier = Modifier
                        .height(40.dp)
                        .width(40.dp)
                        .clip(RoundedCornerShape(5.dp))
                )
                Text(
                    "登录用户：${entity.name}",
                    modifier = Modifier
                        .padding(8.dp, 0.dp)
                        .weight(1f),
                    fontWeight = FontWeight.Bold,
                    color = cardPalette.accountContent
                )
                IconButton(
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onRequestSignoff()
                    }
                ) {
                    Icon(
                        painterResource(R.drawable.ic_log_out),
                        null,
                        tint = cardPalette.accountContent
                    )
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))

    Button(
        onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onNavigateFavoriteLocation()
        },
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = cardPalette.favoriteLocationContainer,
            contentColor = cardPalette.favoriteLocationContent
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(R.drawable.ic_map_pinned),
                contentDescription = null,
                modifier = Modifier.size(40.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    "收藏的签到位置",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 18.sp
                )
                Text(
                    "在地图上收藏常用的签到位置，位置签到时可以直接选用。",
                    fontSize = 10.sp,
                    lineHeight = 12.sp
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    AnalyserCard()
    Spacer(modifier = Modifier.height(8.dp))
    CustomizeClientCard()
}

@Composable
internal fun SignoffConfirmDialog(
    onDismiss: () -> Unit,
    onConfirmSignoff: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    SnackbarAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确定要登出吗？") },
        text = {
            Text("当你登出时，你的签到统计数据和代签用户不会丢失。")
        },
        dismissButton = {
            OutlinedButton(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onDismiss()
            }) {
                Text("取消")
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                    onConfirmSignoff()
                }
            ) {
                Text("登出")
            }
        }
    )
}
