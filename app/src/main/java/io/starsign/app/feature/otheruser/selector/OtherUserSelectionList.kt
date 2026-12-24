/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser.selector

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.starsign.app.R
import io.starsign.app.feature.otheruser.DeviceBadge
import io.starsign.app.ui.theme.Orange
import io.starsign.app.utilities.FaceRecognitionImageStatus
import io.starsign.app.utilities.LocalImageLoader

/** 仅包含展示值。第 0 行是自己，其余行的下标只用于向旧入口上报事件。 */
internal data class SelectionRow(
    val id: String?,
    val title: String,
    val subtitle: String,
    val isSelected: Boolean,
    val isSuccessful: Boolean,
    val isObsolete: Boolean,
    val isClone: Boolean,
    val faceIcon: FaceRecognitionImageStatus?,
    val hasFailedImage: Boolean,
    val deviceBadge: DeviceBadge?,
    val isCaptchaResolvedByModel: Boolean
)

@Composable
internal fun OtherUserSelectionList(
    rows: List<SelectionRow>,
    isEnabled: Boolean = true,
    onCheckedChange: (Int, Boolean) -> Unit,
    onPositioned: (Int, LayoutCoordinates) -> Unit,
    onInspect: ((Int) -> Unit)?,
    onInspectFailed: (Int) -> Unit,
    onRepair: (Int) -> Unit,
    avatarModel: @Composable (Int) -> Any?,
    resultContent: @Composable (Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    rows.forEachIndexed { index, row ->
        key(row.id) {
            fun toggle(checked: Boolean) {
                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                onCheckedChange(index, checked)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .onGloballyPositioned { onPositioned(index, it) }
            ) {
                val canSelect = isEnabled && !row.isSuccessful
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    Checkbox(
                        checked = row.isSelected && !row.isSuccessful,
                        enabled = canSelect,
                        onCheckedChange = ::toggle,
                        modifier = Modifier.padding(start = 3.dp, end = 14.dp, top = 11.dp, bottom = 11.dp)
                    )
                }
                Row(
                    modifier = Modifier.clickable(canSelect) { toggle(!row.isSelected) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = avatarModel(index),
                        imageLoader = LocalImageLoader.current,
                        contentDescription = "头像",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(30.dp).clip(RoundedCornerShape(5.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    SelectionLabel(
                        row = row,
                        onInspect = onInspect?.let { handler -> { handler(index) } },
                        onInspectFailed = { onInspectFailed(index) }
                    )
                    SelectionResult(row.isObsolete, isEnabled, { onRepair(index) }) { resultContent(index) }
                }
            }
        }
    }
}

@Composable
private fun SelectionLabel(row: SelectionRow, onInspect: (() -> Unit)?, onInspectFailed: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val icon = Modifier.padding(start = 4.dp).size(14.dp)
    val failedImageIcon = @Composable {
        Icon(
            painterResource(R.drawable.ic_user_square), "查看本次签到照片",
            tint = Color(0xFFF43E06),
            modifier = icon.clickable {
                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                onInspectFailed()
            }
        )
    }
    val isSelf = row.id == null
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.title,
                fontWeight = if (isSelf) FontWeight.Bold else null,
                color = if (row.isObsolete) Color(0xFFFCC307) else Color.Unspecified,
                textDecoration = if (row.isSuccessful) TextDecoration.LineThrough else TextDecoration.None
            )
            if (row.isClone) {
                Icon(painterResource(R.drawable.ic_square_stack), null, Modifier.padding(start = 4.dp).size(16.dp))
            }
            row.faceIcon?.let {
                Icon(
                    painterResource(it.resId), null,
                    modifier = if (onInspect != null) {
                        icon.clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onInspect()
                        }
                    } else {
                        icon
                    },
                    tint = it.color.takeOrElse { MaterialTheme.colorScheme.primary }
                )
            }
            if (isSelf && row.hasFailedImage) failedImageIcon()
            row.deviceBadge?.let { Icon(painterResource(it.icon), it.description, icon, it.tint) }
            if (row.isCaptchaResolvedByModel) {
                Icon(painterResource(R.drawable.ic_brain_circuit), "验证码由模型自动识别", icon, MaterialTheme.colorScheme.primary)
            }
        }
        if (!isSelf && row.hasFailedImage) failedImageIcon()
        Text(row.subtitle, color = Color.Gray, fontSize = 10.sp, lineHeight = 12.sp)
    }
}

/** 结果卡暂由入口通过插槽提供，展示层不持有可变的业务状态。 */
@Composable
private fun SelectionResult(
    isObsolete: Boolean,
    isRepairEnabled: Boolean,
    onRepair: () -> Unit,
    content: @Composable () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isObsolete) {
            IconButton(
                enabled = isRepairEnabled,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onRepair()
                }
            ) {
                Icon(painterResource(R.drawable.ic_triangle_alert), null, Modifier.size(24.dp), Orange)
            }
        }
        content()
    }
}
