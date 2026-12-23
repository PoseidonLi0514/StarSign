/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aquamarine5.brainspark.chaoxingsignfaker.R

private data class Action(val label: String, val icon: Int, val target: DialogState)

private val manageActions = listOf(
    Action("管理用户标签", R.drawable.ic_tags, DialogState.Tags),
    Action("管理人脸照片", R.drawable.ic_scan_face, DialogState.Photos)
)
private val addActions = listOf(
    Action("扫码添加", R.drawable.ic_scan_qr_code, DialogState.Scan),
    Action("链接添加", R.drawable.ic_share, DialogState.Link),
    Action("账密添加", R.drawable.ic_text_cursor_input, DialogState.Input)
)

@Composable
internal fun OtherUserActions(onOpen: (DialogState) -> Unit) {
    Spacer(Modifier.height(3.dp))
    ActionRow(manageActions, true, onOpen)
    Spacer(Modifier.height(3.dp))
    ActionRow(addActions, false, onOpen)
}

@Composable
private fun ActionRow(actions: List<Action>, isPrimary: Boolean, onOpen: (DialogState) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val colors = if (isPrimary) SegmentedButtonDefaults.colors(
        activeContainerColor = scheme.primary,
        inactiveContainerColor = scheme.primary,
        activeContentColor = scheme.onPrimary,
        inactiveContentColor = scheme.onPrimary,
        activeBorderColor = scheme.primary,
        inactiveBorderColor = scheme.primary
    ) else SegmentedButtonDefaults.colors(inactiveContainerColor = scheme.secondaryContainer)
    SingleChoiceSegmentedButtonRow(
        Modifier.fillMaxWidth().then(if (isPrimary) Modifier.padding(4.dp, 0.dp) else Modifier.padding(5.dp, 2.dp))
    ) {
        actions.forEachIndexed { index, action ->
            val shape = SegmentedButtonDefaults.itemShape(index, actions.size)
            SegmentedButton(
                selected = false,
                shape = shape,
                colors = colors,
                modifier = if (isPrimary) Modifier.shadow(4.dp, shape) else Modifier,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onOpen(action.target)
                }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = if (isPrimary) Modifier.fillMaxWidth().padding(4.dp) else Modifier
                ) {
                    Icon(
                        painterResource(action.icon), null,
                        modifier = Modifier.size(if (isPrimary) 24.dp else 22.dp),
                        tint = if (isPrimary) scheme.onPrimary else scheme.primary
                    )
                    Spacer(Modifier.width(if (isPrimary) 8.dp else 4.dp))
                    Text(
                        action.label,
                        fontWeight = if (isPrimary) FontWeight.W500 else null,
                        autoSize = TextAutoSize.StepBased(8.sp, if (isPrimary) 16.sp else 14.sp, 0.5.sp),
                        maxLines = 1
                    )
                }
            }
        }
    }
}
