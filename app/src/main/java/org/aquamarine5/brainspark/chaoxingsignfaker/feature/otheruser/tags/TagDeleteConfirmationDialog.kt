/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.tags

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState

@Composable
internal fun TagDeleteConfirmationDialog(
    tagName: String,
    isSaving: Boolean,
    onDismissRequest: () -> Unit,
    onConfirm: (SnackbarHostState) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    SnackbarAlertDialog(
        onDismissRequest = { if (!isSaving) onDismissRequest() },
        confirmButton = {
            val host = LocalSnackbarHostState.current
            Button(enabled = !isSaving, onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onConfirm(host)
            }) { Text("删除") }
        },
        dismissButton = {
            OutlinedButton(enabled = !isSaving, onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onDismissRequest()
            }) { Text("取消") }
        },
        title = { Text("确认删除标签$tagName？") },
        text = { Text("删除标签会同样将该标签从所有用户中移除，此操作不可撤销。") },
        icon = {
            Icon(
                painterResource(R.drawable.ic_delete),
                null,
                tint = Color.Red,
                modifier = Modifier.size(40.dp)
            )
        }
    )
}
