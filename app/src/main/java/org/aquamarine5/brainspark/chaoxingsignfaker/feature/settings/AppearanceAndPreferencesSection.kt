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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.AppPreferences

/**
 * 常规偏好与外观区块：包含设备码图标开关、外部查询权限开关、自动更新开关及 Android 12+ 动态取色开关。
 */
@Composable
internal fun AppearanceAndPreferencesSection(
    preferences: AppPreferences,
    isDynamicColorSupported: Boolean,
    isExternalProviderTipsVisible: Boolean,
    onIgnoreConsistentDeviceCodeChange: (Boolean) -> Unit,
    onAllowExternalProviderChange: (Boolean) -> Unit,
    onShowExternalProviderTips: () -> Unit,
    onDismissExternalProviderTips: () -> Unit,
    onAutoCheckUpdateChange: (Boolean) -> Unit,
    onUseDynamicColorChange: (Boolean) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current

    SettingToggleRow(
        iconRes = R.drawable.ic_tablet_smartphone_check,
        title = "关闭设备码提示图标",
        checked = preferences.isIgnoreAllConsistentDeviceCodeComponents,
        onCheckedChange = { checked ->
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onIgnoreConsistentDeviceCodeChange(checked)
        }
    )

    Spacer(modifier = Modifier.height(2.dp))
    SettingToggleRow(
        iconRes = R.drawable.ic_server_plus,
        title = "允许其他应用查询学习通信息",
        titleLineHeight = 16.sp,
        checked = preferences.isAllowExternalProviderFetchInformation,
        onCheckedChange = { checked ->
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onAllowExternalProviderChange(checked)
        },
        trailingAction = {
            IconButton(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onShowExternalProviderTips()
            }) {
                Icon(
                    painterResource(R.drawable.ic_circle_question_mark),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = Color.Gray
                )
            }
        }
    )
    if (isExternalProviderTipsVisible) {
        ExternalProviderInformationTipsDialog(
            isAllowed = preferences.isAllowExternalProviderFetchInformation,
            onAllowChange = { checked ->
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onAllowExternalProviderChange(checked)
            },
            onDismiss = onDismissExternalProviderTips
        )
    }

    Spacer(modifier = Modifier.height(2.dp))
    SettingToggleRow(
        iconRes = R.drawable.ic_package_open,
        title = "启动时自动检查更新",
        checked = preferences.isAutoCheckUpdateEnabled,
        onCheckedChange = { checked ->
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onAutoCheckUpdateChange(checked)
        }
    )

    // 仅 Android 12+ 系统支持 Material You 动态取色，低版本隐藏该外观开关。
    if (isDynamicColorSupported) {
        Spacer(modifier = Modifier.height(2.dp))
        SettingToggleRow(
            iconRes = R.drawable.ic_palette,
            title = "跟随系统动态取色",
            subtitle = "关闭时使用 StarSign 星空金紫主题",
            titleLineHeight = 16.sp,
            checked = preferences.isUseDynamicColor,
            onCheckedChange = { checked ->
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onUseDynamicColorChange(checked)
            }
        )
    }
}

@Composable
internal fun ExternalProviderInformationTipsDialog(
    isAllowed: Boolean,
    onAllowChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    SnackbarAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                onDismiss()
            }) {
                Text("我知道了")
            }
        },
        icon = {
            Icon(painterResource(R.drawable.ic_triangle_alert), null)
        },
        text = {
            Column {
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = Color.Red)) {
                        append("启用此选项会允许其他应用查询你的学习通相关信息")
                    }
                    append(
                        "，包括但不限于加入的课程信息以及签到事件信息。关闭此选项不会阻止其他应用请求跳转到签到页或课程详情页的操作。"
                    )
                })
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text("你可以随时在设置页修改此设置。")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = isAllowed,
                        onCheckedChange = onAllowChange
                    )
                    Text(
                        "允许其他应用查询学习通信息",
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp)
                            .clickable { onAllowChange(!isAllowed) }
                    )
                }
            }
        }
    )
}
