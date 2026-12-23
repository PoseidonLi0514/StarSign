/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.FontGilroy
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.LocalStarSignCardPalette

/**
 * 更新与项目信息区块：提供手动检查更新、仓库跳转与构建版本信息入口。
 */
@Composable
internal fun UpdateSection(
    isCheckingUpdate: Boolean,
    versionName: String,
    versionCode: Int,
    releaseDate: String,
    onCheckUpdate: () -> Unit,
    onOpenRepository: () -> Unit,
    onVersionInfoClick: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val cardPalette = LocalStarSignCardPalette.current

    Button(
        enabled = !isCheckingUpdate,
        onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onCheckUpdate()
        },
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = cardPalette.updateContainer,
            contentColor = cardPalette.updateContent
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isCheckingUpdate) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.5.dp,
                    color = cardPalette.updateContent
                )
            } else {
                Icon(
                    painterResource(R.drawable.ic_refresh_rounded),
                    contentDescription = "check update",
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = if (isCheckingUpdate) "正在检查更新..." else "检查应用更新",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 18.sp
                )
                Text(
                    text = "当前版本：v$versionName ($versionCode)",
                    fontSize = 11.sp,
                    lineHeight = 13.sp
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))

    Button(
        onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onOpenRepository()
        },
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = cardPalette.githubContainer,
            contentColor = cardPalette.githubContent
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(R.drawable.ic_github), contentDescription = "github")
            Spacer(modifier = Modifier.width(8.dp))
            Text(buildAnnotatedString {
                append("前往 GitHub 给项目点一个 Star 吧\n前往：")
                withStyle(
                    SpanStyle(
                        fontFamily = FontGilroy,
                        fontSize = 14.sp
                    )
                ) {
                    append("PoseidonLi0514")
                }
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append("/")
                }
                withStyle(
                    SpanStyle(
                        fontFamily = FontGilroy,
                        fontSize = 14.sp
                    )
                ) {
                    append("StarSign")
                }
            })
        }
    }

    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = "StarSign $versionName ($versionCode)," +
            " buildDate: $releaseDate," +
            " developed by Marvin Lee.",
        fontSize = 10.sp,
        lineHeight = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clickable(onClick = onVersionInfoClick)
    )
}
