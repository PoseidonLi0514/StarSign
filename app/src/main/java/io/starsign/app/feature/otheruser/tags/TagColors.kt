/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser.tags

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** 旧版数据以 -1 表示随主题显示，不把它当作固定白色。 */
internal const val TAG_COLOR_UNSPECIFIED = -1L

/**
 * 写入标签颜色时统一采用无符号 32 位 ARGB（0..0xFFFFFFFFL），
 * 避免纯白 Color.White.toArgb()（-1）符号扩展成 -1L 后与 [TAG_COLOR_UNSPECIFIED] 冲突。
 */
internal fun encodeTagColor(color: Color?): Long =
    color?.toArgb()?.toUInt()?.toLong() ?: TAG_COLOR_UNSPECIFIED

/**
 * 解析存储的标签颜色：-1L 随主题取浅灰/深灰，其余兼容历史负数与新版无符号 32 位 ARGB。
 */
internal fun resolveTagColor(value: Long, isDarkTheme: Boolean): Color = when {
    value != TAG_COLOR_UNSPECIFIED -> Color(value.toInt())
    isDarkTheme -> Color.LightGray
    else -> Color.DarkGray
}

@Composable
internal fun tagColor(value: Long): Color =
    resolveTagColor(value, isDarkTheme = isSystemInDarkTheme())
