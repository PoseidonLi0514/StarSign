/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.settings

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import io.starsign.app.R
import io.starsign.app.api.ChaoxingDeviceInfoHelper
import io.starsign.app.api.LocalOaidReader
import io.starsign.app.api.LocalOaidStatus
import io.starsign.app.components.AnalyserCard
import io.starsign.app.components.CustomizeClientCard
import io.starsign.app.components.SnackbarAlertDialog
import io.starsign.app.ui.theme.LocalStarSignCardPalette

/**
 * 账号信息与常用功能区块：展示当前登录用户、登出入口、常用签到位置、统计卡与客户端预设卡。
 */
@Composable
internal fun AccountSection(
    account: SettingsAccountInfo?,
    imageLoader: ImageLoader,
    deviceCodeResolution: ChaoxingDeviceInfoHelper.LocalDeviceCodeResolution?,
    isRefreshingOaid: Boolean,
    onRefreshOaid: () -> Unit,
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

    DeviceOaidStatusCard(
        resolution = deviceCodeResolution,
        isRefreshing = isRefreshingOaid,
        onRefresh = onRefreshOaid
    )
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
private fun DeviceOaidStatusCard(
    resolution: ChaoxingDeviceInfoHelper.LocalDeviceCodeResolution?,
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val oaid = resolution?.oaidResult
    val source = resolution?.source

    val availableOaid = oaid?.takeIf { it.isAvailable }
    val isOaidActive = availableOaid != null && resolution.isNotRandomizedDeviceCode
    val isOaidCollided = availableOaid != null &&
        source == ChaoxingDeviceInfoHelper.DeviceCodeSource.OAID_COLLIDED_FALLBACK
    val isOaidDuplicatedFallback = availableOaid != null &&
        !resolution.isNotRandomizedDeviceCode &&
        !isOaidCollided
    val title = when {
        resolution == null -> "本机 OAID 状态：检测中..."
        isOaidActive -> "本机已采集真机 OAID"
        isOaidCollided -> "真机 OAID 与本地代签账号冲突"
        isOaidDuplicatedFallback -> "因历史重复签到暂用独立设备码"
        oaid?.status == LocalOaidStatus.ZERO_OR_LIMITED -> "本机 OAID 已被系统限制"
        oaid?.status == LocalOaidStatus.UNSUPPORTED -> "当前设备不支持 OAID"
        else -> "本机 OAID 读取异常"
    }
    val subtitle = when {
        resolution == null -> "正在探测本机系统 OAID 通道，用于与官方学在西电对齐设备码。"
        isOaidActive ->
            "通道：${LocalOaidReader.providerDisplayName(availableOaid.provider)}（${availableOaid.oaidLength} 位）· 设备码与官方学在西电一致，寝室成员自动同步。"
        isOaidCollided ->
            "通道：${LocalOaidReader.providerDisplayName(availableOaid.provider)} · 为避免同机重复签到已回退为独立设备码。"
        isOaidDuplicatedFallback ->
            "通道：${LocalOaidReader.providerDisplayName(availableOaid.provider)} · 此前命中同设备重复签到已自动回退；如需切回真机 OAID 请点击右侧刷新。"
        oaid?.status == LocalOaidStatus.ZERO_OR_LIMITED ->
            "通道：${LocalOaidReader.providerDisplayName(oaid.provider)} · 请在系统隐私设置开启广告标识符（OAID）后点击右侧刷新；当前使用固定设备码。"
        oaid?.status == LocalOaidStatus.UNSUPPORTED ->
            "模拟器、海外系统或未内置 OAID 服务属正常情况，已使用固定设备码；建议全程通过 StarSign 签到避免混用官方客户端。"
        else ->
            "通道：${LocalOaidReader.providerDisplayName(oaid?.provider.orEmpty())}（${oaid?.errorSummary ?: "IPC异常"}）· 当前使用固定设备码，可点击右侧重试。"
    }
    val iconRes = when {
        isOaidActive -> R.drawable.ic_tablet_smartphone_check
        oaid?.status == LocalOaidStatus.UNSUPPORTED -> R.drawable.ic_tablet_smartphone_info
        else -> R.drawable.ic_tablet_smartphone_warning
    }
    val iconTint = when {
        isOaidActive -> Color(0xFF4CAF50)
        oaid?.status == LocalOaidStatus.UNSUPPORTED -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> Color(0xFFFF9800)
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (resolution == null || isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = title,
                    tint = iconTint,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 18.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                enabled = !isRefreshing && resolution != null,
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onRefresh()
                }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh_rounded),
                    contentDescription = "重新检测 OAID",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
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
