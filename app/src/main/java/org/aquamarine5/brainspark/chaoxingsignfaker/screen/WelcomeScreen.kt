/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.baidu.location.LocationClient
import com.baidu.mapapi.SDKInitializer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.aquamarine5.brainspark.chaoxingsignfaker.MainActivity
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.SettingsRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.toastReport

@Serializable
object WelcomeDestination

@Composable
fun WelcomeScreen(
    navToLoginDestination: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineContext = rememberCoroutineScope()
    Column(
        modifier = Modifier
            .padding(16.dp)
            .fillMaxWidth()
    ) {
        Text(
            "欢迎使用 StarSign",
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Spacer(
            modifier = Modifier
                .height(16.dp)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                buildAnnotatedString {
                    append(
                        """StarSign 是一个用于超星学习通的辅助应用，使用本应用前请您仔细阅读以下内容：

"""
                    )
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append("StarSign 仅作为交流学习使用，通过本项目加深前端设计、接口调用、数据库使用、网络通信安全等方面知识的理解，请勿将此项目用作商业用途，任何使用项目中功能或代码进行的任何违法违规行为与本人无关，作者不承担任何因使用本应用而导致的任何责任。")
                    }
                    append(
                        """

StarSign 基于开源项目 ChaoxingSignFaker（@aquamarine5）重构，依据 AGPL-3.0 协议开源。本应用不主动收集或上报您的统计与遥测信息，相关账号及签到数据仅保存在本地设备并用于向超星学习通发起请求，您的密码不会被公开。

"""
                    )
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp)) {
                        append("第三方信息共享清单：\n")
                    }
                    append(
                        """

使用SDK名称：百度地图SDK
服务类型：使用地图服务获取签到位置
收集个人信息类型：地理位置信息
隐私权政策链接：https://lbs.baidu.com/index.php?title=openprivacy""".trimIndent()
                    )
                }
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val settingsRepository = remember(context) {
                SettingsRepository(context.applicationContext.chaoxingDataStore)
            }
            var isSubmitting by remember { mutableStateOf(false) }
            OutlinedButton(
                enabled = !isSubmitting,
                onClick = {
                    if (isSubmitting) return@OutlinedButton
                    isSubmitting = true
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    // 等待协议同意状态落盘后再导航，避免 popUpTo 销毁页面取消挂起的写入。
                    coroutineContext.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                settingsRepository.setTermsAgreed(true)
                            }
                        }.onSuccess {
                            SDKInitializer.setAgreePrivacy(context, true)
                            LocationClient.setAgreePrivacy(true)
                            navToLoginDestination()
                        }.onFailure { throwable ->
                            if (throwable is CancellationException) throw throwable
                            isSubmitting = false
                            throwable.toastReport(
                                context = context,
                                prefixTips = "保存协议同意状态失败",
                                hapticFeedback = hapticFeedback
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "允许协议并进入应用",
                    fontSize = 16.sp
                )
            }
            Button(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                    context.startActivity(Intent().apply {
                        setClass(context, MainActivity::class.java)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        putExtra(MainActivity.INTENT_EXTRA_EXIT_FLAG, true)
                    })
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFD32F2F),
                    contentColor = Color.White
                ),
                modifier = Modifier.fillMaxWidth()
            ) { Text("退出应用", fontSize = 16.sp) }
        }

    }
}

@Preview
@Composable
fun WelcomeScreenPreview() {
    WelcomeScreen {}
}