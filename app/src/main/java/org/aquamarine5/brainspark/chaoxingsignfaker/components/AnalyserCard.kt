/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.FontGilroy
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.LocalStarSignCardPalette
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingAnalyser

/**
 * 纯本地签到次数统计卡片（已剥离远程排行榜上传与查询功能）。
 */
@Composable
fun AnalyserCard() {
    val context = LocalContext.current
    val analyser = rememberSaveable(saver = ChaoxingAnalyser.MutableStateAnalyser.Saver) {
        ChaoxingAnalyser.createStateAnalyser()
    }
    LaunchedEffect(analyser.isLoaded.value) {
        if (!analyser.isLoaded.value) {
            ChaoxingAnalyser.setupStateAnalyser(context)
        }
    }
    val cardPalette = LocalStarSignCardPalette.current
    Card(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = cardPalette.analyserContainer,
            contentColor = cardPalette.analyserContent
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp, 12.dp)
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val analyserContentColor = cardPalette.analyserContent
            CompositionLocalProvider(LocalContentColor provides analyserContentColor) {
                Icon(
                    painterResource(R.drawable.ic_chart_column),
                    contentDescription = "analyser"
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            AnimatedVisibility(
                visible = analyser.isLoaded.value,
                modifier = Modifier.weight(1f),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                CompositionLocalProvider(LocalContentColor provides analyserContentColor) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "使用次数统计",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            lineHeight = 18.sp
                        )
                        with(analyser) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                listOf(
                                    photoSignCount to painterResource(R.drawable.ic_camera),
                                    locationSignCount to painterResource(R.drawable.ic_map_pin),
                                    qrcodeSignCount to painterResource(R.drawable.ic_scan_qr_code),
                                    clickSignCount to painterResource(R.drawable.ic_square_mouse_pointer),
                                    gestureSignCount to painterResource(R.drawable.ic_pattern_locking),
                                    passwordSignCount to painterResource(R.drawable.ic_binary),
                                    otherUserSignCount to painterResource(R.drawable.ic_users_round)
                                ).forEach {
                                    Row(
                                        modifier = Modifier.padding(0.dp, 0.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(it.second, null, modifier = Modifier.size(20.dp))
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            it.first.value.toString(),
                                            fontFamily = FontGilroy,
                                            fontSize = 16.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
