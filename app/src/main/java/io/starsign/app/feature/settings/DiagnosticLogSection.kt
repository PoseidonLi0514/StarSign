package io.starsign.app.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.logging.DiagnosticQueueStats
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val uploadTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

/**
 * 诊断日志区块：管理宿舍内测诊断日志自动上传开关、设备备注名与手动立即上传入口。
 */
@Composable
internal fun DiagnosticLogSection(
    isUploadEnabled: Boolean,
    isEndpointConfigured: Boolean,
    deviceAlias: String,
    fallbackDisplayLabel: String,
    queueStats: DiagnosticQueueStats,
    isUploadingNow: Boolean,
    onUploadEnabledChange: (Boolean) -> Unit,
    onDeviceAliasSave: (String) -> Unit,
    onUploadNow: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    var isAliasDialogVisible by remember { mutableStateOf(false) }

    SettingToggleRow(
        iconRes = R.drawable.ic_server_plus,
        title = "自动上传诊断日志",
        subtitle = if (isEndpointConfigured) {
            "记录崩溃、签到与接口拉取归类日志（密码/Cookie 自动脱敏）"
        } else {
            "当前构建未配置上传地址（仅本地缓存）"
        },
        titleLineHeight = 16.sp,
        checked = isUploadEnabled,
        onCheckedChange = { checked ->
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onUploadEnabledChange(checked)
        }
    )

    Spacer(modifier = Modifier.height(2.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                isAliasDialogVisible = true
            }
            .padding(vertical = 8.dp)
    ) {
        Icon(
            painterResource(R.drawable.ic_user_round_pen),
            contentDescription = null,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "日志设备名称",
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp
            )
            Text(
                text = if (deviceAlias.isNotBlank()) {
                    "当前备注：$deviceAlias（点击修改）"
                } else {
                    "未设置，当前退化为：$fallbackDisplayLabel（点击设置）"
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    val pendingTotal = queueStats.pendingBatchFiles + queueStats.pendingCrashFiles
    val statusText = buildString {
        append("待传队列：")
        append(pendingTotal)
        append(" 份分片")
        if (queueStats.activeBufferedLines > 0) {
            append(" + ${queueStats.activeBufferedLines} 条缓冲")
        }
        if (queueStats.lastUploadSuccessTs > 0L) {
            append(" · 最近上传 ")
            append(uploadTimeFormatter.format(Instant.ofEpochMilli(queueStats.lastUploadSuccessTs)))
        }
        if (!queueStats.lastUploadError.isNullOrBlank()) {
            append("\n最近失败：${queueStats.lastUploadError}")
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 8.dp)
    ) {
        OutlinedButton(
            enabled = isEndpointConfigured && !isUploadingNow,
            onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onUploadNow()
            }
        ) {
            Text(if (isUploadingNow) "上传中..." else "立即上传诊断日志")
        }
        Text(
            text = statusText,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }

    if (isAliasDialogVisible) {
        DeviceAliasEditDialog(
            initialAlias = deviceAlias,
            fallbackDisplayLabel = fallbackDisplayLabel,
            onDismiss = { isAliasDialogVisible = false },
            onConfirm = { newAlias ->
                isAliasDialogVisible = false
                onDeviceAliasSave(newAlias)
            }
        )
    }
}

@Composable
private fun DeviceAliasEditDialog(
    initialAlias: String,
    fallbackDisplayLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var inputAlias by remember(initialAlias) { mutableStateOf(initialAlias) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置日志设备名称") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "建议填写你的昵称或设备备注（如“小明-红米”或“老王-云手机”），便于区分不同机型与崩溃来源。留空将自动退化为：$fallbackDisplayLabel",
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                OutlinedTextField(
                    value = inputAlias,
                    onValueChange = { if (it.length <= 32) inputAlias = it },
                    singleLine = true,
                    label = { Text("设备名称") },
                    placeholder = { Text(fallbackDisplayLabel) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(inputAlias.trim()) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
