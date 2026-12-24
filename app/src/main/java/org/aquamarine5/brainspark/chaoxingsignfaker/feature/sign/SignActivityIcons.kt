/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignActivityEntity

private val SIGN_ICON_RES_BY_OTHER_ID = mapOf(
    "0" to R.drawable.ic_square_mouse_pointer,
    "2" to R.drawable.ic_scan_qr_code,
    "3" to R.drawable.ic_pattern_locking,
    "4" to R.drawable.ic_map_pin,
    "5" to R.drawable.ic_binary
)

@DrawableRes
fun signActivityIconRes(otherId: String): Int =
    SIGN_ICON_RES_BY_OTHER_ID[otherId] ?: R.drawable.ic_clipboard_pen_line

@DrawableRes
fun predictedSignIconRes(title: String): Int = when (title) {
    "位置签到" -> R.drawable.ic_map_pin
    "二维码签到" -> R.drawable.ic_scan_qr_code
    "拍照签到" -> R.drawable.ic_square_mouse_pointer
    "手势签到" -> R.drawable.ic_pattern_locking
    "签到码签到" -> R.drawable.ic_binary
    else -> R.drawable.ic_clipboard_pen_line
}

@Composable
fun signActivityIconPainter(activity: ChaoxingSignActivityEntity): Painter =
    painterResource(id = signActivityIconRes(activity.otherId))

@Composable
fun predictedSignIconPainter(title: String): Painter =
    painterResource(id = predictedSignIconRes(title))
