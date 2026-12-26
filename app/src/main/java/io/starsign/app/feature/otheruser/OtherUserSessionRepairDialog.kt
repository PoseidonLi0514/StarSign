/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.starsign.app.R
import io.starsign.app.api.ChaoxingOtherUserHelper
import io.starsign.app.components.SnackbarAlertDialog
import io.starsign.app.data.dorm.DormCrypto
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.utilities.getThisOrCauseNetworkExceptionMessage
import io.starsign.app.utilities.logUnexpectedError

@Composable
internal fun OtherUserSessionRepairDialog(
    sessionIndex: Int,
    session: ChaoxingOtherUserSession,
    pendingRetrySession: ChaoxingOtherUserSession?,
    onDismissRequest: () -> Unit,
    onRepairSuccess: (index: Int, session: ChaoxingOtherUserSession) -> Unit,
    onRetryRequest: (index: Int, session: ChaoxingOtherUserSession) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    SnackbarAlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("修复用户 ${session.name} 的登录状态") },
        icon = {
            Icon(
                painterResource(R.drawable.ic_wrench),
                null,
                tint = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
        },
        text = { _ ->
            Column {
                val retrySession = pendingRetrySession
                if (retrySession != null) {
                    Text("用户 ${retrySession.name} 已成功修复，点击重试可重新发起签到。")
                    TextButton(
                        onClick = {
                            onDismissRequest()
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onRetryRequest(sessionIndex, retrySession)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("重试") }
                } else {
                    Text("在最近一次的签到过程中检测到用户 ${session.name} 的登录状态异常，重新登录后可修复此问题。")
                    var password by remember { mutableStateOf("") }
                    OutlinedTextField(
                        value = if (session.isFromDorm) {
                            DormCrypto.maskPhoneNumber(session.phoneNumber)
                        } else {
                            session.phoneNumber
                        },
                        onValueChange = {},
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        enabled = false,
                        label = { Text("手机号") }
                    )
                    var isPasswordVisible by remember { mutableStateOf(false) }
                    var errorMessage by remember { mutableStateOf("") }
                    var isRepairing by remember { mutableStateOf(false) }
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("密码") },
                        visualTransformation = if (isPasswordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            Row {
                                IconButton(onClick = {
                                    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                                    val result = if (clip != null && clip.itemCount > 0) {
                                        clip.getItemAt(0).text
                                    } else null
                                    if (result.isNullOrEmpty()) {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                                        android.widget.Toast.makeText(
                                            context,
                                            "读取剪切板失败",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                        password = result.toString()
                                        isPasswordVisible = true
                                    }
                                }) {
                                    Icon(painterResource(R.drawable.ic_clipboard_copy), null)
                                }
                                IconButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                                    Icon(
                                        if (isPasswordVisible) painterResource(R.drawable.ic_eye)
                                        else painterResource(R.drawable.ic_eye_closed),
                                        null
                                    )
                                }
                            }
                        }
                    )
                    if (errorMessage.isNotBlank()) {
                        Text(
                            errorMessage,
                            color = Color(0xFFF1441D),
                            modifier = Modifier.padding(0.dp, 4.dp)
                        )
                    }
                    Button(
                        onClick = {
                            if (isRepairing) return@Button
                            isRepairing = true
                            coroutineScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            ChaoxingOtherUserHelper.repairOtherUserSession(
                                                context,
                                                session,
                                                password
                                            )
                                        }
                                    }.onSuccess { repairedSession ->
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                        // 由外层页面级 SnackbarHost 提示修复结果，避免弹窗关闭后 host 被立即销毁
                                        onRepairSuccess(sessionIndex, repairedSession)
                                    }.onFailure {
                                        if (it is CancellationException) throw it
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                                        it.logUnexpectedError()
                                        errorMessage = "登录失败：" +
                                            (it.getThisOrCauseNetworkExceptionMessage()
                                                ?: it.message
                                                ?: "未知错误")
                                    }
                                } finally {
                                    isRepairing = false
                                }
                            }
                        },
                        enabled = !isRepairing,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isRepairing) "登录中..." else "重新登录") }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onDismissRequest()
            }) { Text("关闭") }
        }
    )
}
