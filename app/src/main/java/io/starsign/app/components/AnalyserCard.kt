/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.ui.theme.FontGilroy
import io.starsign.app.ui.theme.LocalStarSignCardPalette
import io.starsign.app.utilities.ChaoxingAnalyser

/**
 * 纯本地签到次数统计卡片（已剥离远程排行榜上传与查询功能）。
 * 清晰展示总签到次数、代签人次、6 种签到方式中文明细及统计口径说明入口。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalyserCard() {
    val context = LocalContext.current
    val analyser = rememberSaveable(saver = ChaoxingAnalyser.MutableStateAnalyser.Saver) {
        ChaoxingAnalyser.createStateAnalyser()
    }
    var isShowExplanation by remember { mutableStateOf(false) }

    LaunchedEffect(analyser.isLoaded.value) {
        if (!analyser.isLoaded.value) {
            ChaoxingAnalyser.setupStateAnalyser(context)
        }
    }

    if (isShowExplanation) {
        SignStatsExplanationDialog(
            isDormLeaderboardContext = false,
            onDismiss = { isShowExplanation = false }
        )
    }

    val cardPalette = LocalStarSignCardPalette.current
    val analyserContentColor = cardPalette.analyserContent
    val snapshot = SignStatSnapshot(
        otherUserSign = analyser.otherUserSignCount.value,
        photoSign = analyser.photoSignCount.value,
        locationSign = analyser.locationSignCount.value,
        qrcodeSign = analyser.qrcodeSignCount.value,
        clickSign = analyser.clickSignCount.value,
        gestureSign = analyser.gestureSignCount.value,
        passwordSign = analyser.passwordSignCount.value
    )

    Card(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = cardPalette.analyserContainer,
            contentColor = analyserContentColor
        )
    ) {
        CompositionLocalProvider(LocalContentColor provides analyserContentColor) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painterResource(R.drawable.ic_chart_column),
                            contentDescription = "签到次数统计",
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "签到次数统计",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            lineHeight = 18.sp
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = analyserContentColor.copy(alpha = 0.14f),
                        modifier = Modifier.clickable { isShowExplanation = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_circle_help),
                                contentDescription = "统计说明",
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "说明",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = analyser.isLoaded.value,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = analyserContentColor.copy(alpha = 0.12f),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(
                                        text = "总签到（含代签）",
                                        fontSize = 11.sp,
                                        color = analyserContentColor.copy(alpha = 0.8f)
                                    )
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            text = snapshot.totalSignCount.toString(),
                                            fontFamily = FontGilroy,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 20.sp
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = "次",
                                            fontSize = 11.sp,
                                            color = analyserContentColor.copy(alpha = 0.8f),
                                            modifier = Modifier.padding(bottom = 2.dp)
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = analyserContentColor.copy(alpha = 0.2f),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_users_round),
                                            contentDescription = null,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "其中代签他人",
                                            fontSize = 11.sp,
                                            color = analyserContentColor.copy(alpha = 0.88f)
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            text = snapshot.otherUserSign.toString(),
                                            fontFamily = FontGilroy,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 20.sp
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = "人次",
                                            fontSize = 11.sp,
                                            color = analyserContentColor.copy(alpha = 0.88f),
                                            modifier = Modifier.padding(bottom = 2.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            snapshot.toTypeItems().forEach { item ->
                                val itemAlpha = if (item.count > 0) 1f else 0.58f
                                Surface(
                                    shape = RoundedCornerShape(9.dp),
                                    color = analyserContentColor.copy(alpha = if (item.count > 0) 0.14f else 0.08f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            painter = painterResource(item.iconRes),
                                            contentDescription = item.label,
                                            modifier = Modifier.size(14.dp),
                                            tint = analyserContentColor.copy(alpha = itemAlpha)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = item.label,
                                            fontSize = 12.sp,
                                            color = analyserContentColor.copy(alpha = itemAlpha)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = item.count.toString(),
                                            fontFamily = FontGilroy,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = analyserContentColor.copy(alpha = itemAlpha)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "按签到成功次数累计，代签已叠加计入对应签到方式 · 登出不清空",
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = analyserContentColor.copy(alpha = 0.72f)
                        )
                    }
                }
            }
        }
    }
}
