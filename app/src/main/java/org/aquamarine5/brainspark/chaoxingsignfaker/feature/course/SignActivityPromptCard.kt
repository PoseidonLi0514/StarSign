/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.course

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignTarget
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.navigation.toSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.FontGilroy
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport

internal data class SignActivityPromptItem(
    val className: String,
    val timeText: String,
    val activityName: String,
    val iconRes: Int?,
    val target: Deferred<ChaoxingSignTarget>
)

/**
 * 课程页签到提醒卡片：供 IM 实时提醒与当前课表推断签到事件复用。
 */
@Composable
internal fun SignActivityPromptCard(
    title: String,
    items: List<SignActivityPromptItem>,
    onNavigateToSignActivity: (SignDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val hapticFeedback = LocalHapticFeedback.current
    val snackbarHost = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()
    Card(
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEach { item ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp, 8.dp)
                ) {
                    Icon(
                        item.iconRes?.let { painterResource(it) }
                            ?: painterResource(R.drawable.ic_lightbulb),
                        null,
                        modifier = Modifier
                            .size(36.dp)
                            .padding(2.dp)
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp)
                    ) {
                        Text(
                            title,
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            buildAnnotatedString {
                                withStyle(
                                    SpanStyle(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                ) {
                                    append(item.className)
                                }
                                append(" 在 ")
                                withStyle(SpanStyle(fontFamily = FontGilroy)) {
                                    append(item.timeText)
                                }
                                append(" 的 ")
                                withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) {
                                    append(item.activityName)
                                }
                            },
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                            style = TextStyle.Default.copy(
                                lineBreak = LineBreak(
                                    strategy = LineBreak.Strategy.HighQuality,
                                    strictness = LineBreak.Strictness.Strict,
                                    wordBreak = LineBreak.WordBreak.Default
                                )
                            )
                        )
                        Button(
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                coroutineScope.launch {
                                    runCatching { item.target.await().toSignDestination() }
                                        .onSuccess { onNavigateToSignActivity(it) }
                                        .onFailure {
                                            if (it is CancellationException) throw it
                                            it.snackbarReport(
                                                snackbarHost,
                                                coroutineScope,
                                                "获取签到活动信息失败",
                                                hapticFeedback
                                            )
                                        }
                                }
                            },
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_clipboard_pen_line),
                                    null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("前往签到")
                            }
                        }
                    }
                }
            }
        }
    }
}
