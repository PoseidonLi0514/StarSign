/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CommonCardTip
import org.aquamarine5.brainspark.chaoxingsignfaker.components.NewFeatureTipsCard
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.Orange

@Composable
internal fun OtherUserCodePreview(qrCode: Bitmap?, qrcodeSize: Dp) {
    Spacer(modifier = Modifier.height(8.dp))
    Box(
        modifier = Modifier
            .border(
                BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                shape = RoundedCornerShape(9.dp)
            )
            .size(qrcodeSize + 18.dp, qrcodeSize + 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(qrCode) { v ->
            if (v != null) {
                Image(bitmap = v.asImageBitmap(), contentDescription = "QR Code")
            }
        }
    }
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        buildAnnotatedString {
            append("使用其他设备打开 ")
            withStyle(
                SpanStyle(
                    fontWeight = FontWeight.Bold,
                    textDecoration = TextDecoration.Underline
                )
            ) {
                append("StarSign")
            }
            append(" 扫描二维码\n以将你的账号添加到其他设备中")
        },
        fontSize = 12.sp,
        lineHeight = 14.sp,
        textAlign = TextAlign.Center,
        color = Color.Gray
    )
}

@Composable
internal fun OtherUserPageTips(isVisible: Boolean, onHelp: () -> Unit, onDismiss: suspend () -> Unit) {
    val hapticFeedback = LocalHapticFeedback.current
    val visible = remember(isVisible) { mutableStateOf(isVisible) }
    Spacer(modifier = Modifier.height(8.dp))
    NewFeatureTipsCard(
        visible,
        tipsText = "现在支持给代签用户绑定统一的设备码，在绑定后进行代签时教师端不会被学习通检测出\"更换了签到设备\"。",
        modifier = Modifier.padding(6.dp, 0.dp),
        isAnimated = false,
        trailingAction = {
            IconButton(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onHelp()
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_circle_question_mark),
                    contentDescription = "设备码说明",
                    tint = Color.Gray,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    ) {
        onDismiss()
    }
    CommonCardTip(
        icon = R.drawable.ic_triangle_alert,
        containerColor = Orange,
        contentColor = Color.Black,
        text = "随意分享此二维码给他人会增加你的学习通账号风险，他人可以通过此二维码来控制你的账号，但这个分享行为只针对于学习通账号，并不会暴露你的实际密码。"
    )
}

@Composable
internal fun OtherUserListTip(isVisible: Boolean, onDismiss: suspend () -> Unit) {
    val visible = remember(isVisible) { mutableStateOf(isVisible) }
    NewFeatureTipsCard(
        visible,
        tipsContent = {
            val cloneIconId = "clone_icon"
            Text(
                buildAnnotatedString {
                    append("现在可以点击")
                    appendInlineContent(cloneIconId, "[克隆登录]")
                    append("克隆登录其他人的账号，来给其他人代签你没有的课程。")
                },
                inlineContent = mapOf(
                    cloneIconId to InlineTextContent(
                        Placeholder(
                            width = 16.sp,
                            height = 16.sp,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.Center
                        )
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_user_left_arrow),
                            contentDescription = "克隆登录"
                        )
                    }
                ),
                fontSize = 14.sp,
                lineHeight = 16.sp
            )
        },
        modifier = Modifier.padding(8.dp, 0.dp)
    ) {
        onDismiss()
    }
}

@Composable
internal fun OtherUserScanHint(isError: Boolean, errorText: String) {
    val resources = LocalResources.current
    Column(
        modifier = Modifier
            .offset(y = Dp(resources.displayMetrics.run {
                0.75f * heightPixels / density
            }) - 48.dp)
            .zIndex(2f)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Crossfade(isError) { failed ->
            val shape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .background(if (failed) Color(0x72F1441D) else Color(0x88888888), shape)
                    .border(BorderStroke(2.dp, if (failed) Color(0xFFF1441D) else Color(0xFF444444)), shape)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    painterResource(if (failed) R.drawable.ic_octagon_alert else R.drawable.ic_scan_qr_code),
                    contentDescription = if (failed) "Illegal QR Code" else "Scan QR Code"
                )
                Spacer(Modifier.width(5.dp))
                Text(if (failed) errorText else "扫描其他设备的二维码以添加用户")
            }
        }
    }
}
