/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import androidx.compose.ui.graphics.Color
import org.aquamarine5.brainspark.chaoxingsignfaker.R

/** 管理列表与选择列表共用相同的图标和说明。 */
internal enum class DeviceBadge(val icon: Int, val description: String, val tint: Color) {
    Duplicate(R.drawable.ic_tablet_smartphone_warning, "设备码重复签到后已回退为随机设备码", Color(0xFFFF9800)),
    Outdated(R.drawable.ic_tablet_smartphone_info, "设备信息未同步，需要重新导入此用户以更新", Color(0xFFC08EAF)),
    Bound(R.drawable.ic_tablet_smartphone_check, "已绑定统一设备码", Color(0xFF4CAF50)),
    Random(R.drawable.ic_tablet_smartphone_x, "使用固定随机设备码", Color(0xFFFF9800));

    companion object {
        fun forDisplay(isDuplicated: Boolean, isBound: Boolean, isEnhanced: Boolean): DeviceBadge = when {
            isDuplicated -> Duplicate
            !isBound -> Random
            !isEnhanced -> Outdated
            else -> Bound
        }
    }
}
