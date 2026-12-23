/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.tags

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 旧版数据以 -1 表示随主题显示，不把它当作固定白色。 */
internal const val TAG_COLOR_UNSPECIFIED = -1L

@Composable
internal fun tagColor(value: Long): Color = when {
    value != TAG_COLOR_UNSPECIFIED -> Color(value)
    isSystemInDarkTheme() -> Color.LightGray
    else -> Color.DarkGray
}
