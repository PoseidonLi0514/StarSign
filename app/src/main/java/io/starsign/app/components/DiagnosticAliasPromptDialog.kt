package io.starsign.app.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.logging.DiagnosticLogSanitizer

/**
 * 启动后未设置诊断日志设备名称时的轻提示弹窗（累计最多提醒 3 次，不阻塞紧急签到）。
 */
@Composable
fun DiagnosticAliasPromptDialog(
    fallbackDisplayLabel: String,
    currentPromptNumber: Int,
    maxPromptCount: Int = DiagnosticLogSanitizer.DEFAULT_MAX_ALIAS_PROMPT_COUNT,
    onSaveAlias: (String) -> Unit,
    onSkip: () -> Unit
) {
    var inputAlias by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onSkip,
        title = { Text("请设置你的日志设备名") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "为了更快排查不同安卓版本和模拟器的崩溃与签到问题，建议填个好认的名字（如昵称 + 机型）。未设置时会自动使用脱敏名：$fallbackDisplayLabel。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                OutlinedTextField(
                    value = inputAlias,
                    onValueChange = { if (it.length <= 32) inputAlias = it },
                    singleLine = true,
                    label = { Text("设备名称（如：老王-云手机）") },
                    placeholder = { Text(fallbackDisplayLabel) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "急着签到可先跳过，后续随时可在「设置」修改（第 $currentPromptNumber/$maxPromptCount 次提醒，满 $maxPromptCount 次后不再打扰）。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                enabled = inputAlias.isNotBlank(),
                onClick = { onSaveAlias(inputAlias.trim()) }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onSkip) {
                Text("急着签到，先跳过")
            }
        }
    )
}
