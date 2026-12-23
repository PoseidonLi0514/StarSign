/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.launch
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CurrentDataStoreDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.OnlyAppDevelopedMode
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar

/**
 * 开发选项区块：统一管理开发模式开关、调试日志导出/清空、提示重置与 DataStore 查看弹窗。
 */
@Composable
internal fun DeveloperSection(
    isDevelopedMode: Boolean,
    onDevelopedModeChange: (Boolean) -> Unit,
    onResetLearntTooltips: () -> Unit,
    onExportRouteLogs: () -> Unit,
    onClearRouteLogs: () -> Unit,
    onExportUaLogs: () -> Unit,
    onClearUaLogs: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current

    SettingToggleRow(
        iconRes = R.drawable.ic_wrench,
        title = "启用开发模式",
        checked = isDevelopedMode,
        onCheckedChange = { checked ->
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onDevelopedModeChange(checked)
        }
    )

    @OnlyAppDevelopedMode AnimatedVisibility(
        visible = isDevelopedMode,
        enter = slideInVertically(),
        exit = slideOutVertically()
    ) {
        Column {
            var isDataStoreDialogVisible by remember { mutableStateOf(false) }
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onResetLearntTooltips()
            }) {
                Text("ResetAllStoredLearntTooltips")
            }
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                isDataStoreDialogVisible = true
            }) {
                Text("LoadCurrentDataStore")
            }
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onExportRouteLogs()
            }) {
                Text("导出路由与连接日志到 Download")
            }
            OutlinedButton(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClearRouteLogs()
            }) {
                Text("清空路由与连接日志")
            }
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onExportUaLogs()
            }) {
                Text("导出 UA 与请求头日志到 Download")
            }
            OutlinedButton(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClearUaLogs()
            }) {
                Text("清空 UA 与请求头日志")
            }
            if (isDataStoreDialogVisible) {
                CurrentDataStoreDialog(onDismissRequest = {
                    isDataStoreDialogVisible = false
                })
            }
        }
    }
}

@Composable
internal fun DebugCommandDialog(
    onDismiss: () -> Unit,
    onExecuteCommand: suspend (SettingsDebugCommand) -> String
) {
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    var inputCommand by remember { mutableStateOf("") }

    SnackbarAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("输入调试命令：") },
        text = {
            TextField(
                value = inputCommand,
                onValueChange = { inputCommand = it },
                label = { Text("命令") }
            )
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
            val dialogSnackbarHost = LocalSnackbarHostState.current
            Button(onClick = {
                val parsedCommand = parseSettingsDebugCommand(inputCommand)
                if (parsedCommand == null) {
                    dialogSnackbarHost.displaySnackbar("未知命令", coroutineScope)
                    return@Button
                }
                coroutineScope.launch {
                    val feedbackMessage = onExecuteCommand(parsedCommand)
                    dialogSnackbarHost.displaySnackbar(feedbackMessage, coroutineScope)
                }
            }) {
                Text("确认")
            }
        }
    )
}
