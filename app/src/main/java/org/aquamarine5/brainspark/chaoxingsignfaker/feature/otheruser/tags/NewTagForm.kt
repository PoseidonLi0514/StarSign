/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.tags

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.skydoves.colorpicker.compose.HsvColorPicker
import com.github.skydoves.colorpicker.compose.rememberColorPickerController
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog

@Composable
internal fun NewTagForm(
    name: String,
    color: Color?,
    enabled: Boolean,
    onNameChange: (String) -> Unit,
    onPickColor: () -> Unit,
    onPickMembers: () -> Unit,
    onCreate: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    Card(
        onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            focusRequester.requestFocus()
        },
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        elevation = CardDefaults.cardElevation(4.dp)
    ) {
        Column {
            Text(
                "创建新标签",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(10.dp, 6.dp, 10.dp, 0.dp),
                fontWeight = FontWeight.Bold
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp, 0.dp)
            ) {
                IconButton(enabled = enabled, onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onPickColor()
                }) {
                    Icon(
                        painterResource(R.drawable.ic_palette),
                        null,
                        tint = if (color == null) {
                            if (isSystemInDarkTheme()) Color.LightGray else Color.DarkGray
                        } else color
                    )
                }
                BasicTextField(
                    enabled = enabled,
                    value = name,
                    onValueChange = { onNameChange(it) },
                    cursorBrush = SolidColor(if (isSystemInDarkTheme()) Color.White else MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions { onCreate() },
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            if (it.isFocused) keyboardController?.show()
                        }
                        .weight(1f)
                        .drawBehind {
                            val strokeWidth = 2.dp.toPx()
                            val y = size.height + 3.dp.toPx() - strokeWidth / 2
                            drawLine(
                                color = Color.Gray,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = strokeWidth
                            )
                        },
                    textStyle = TextStyle(
                        color = LocalContentColor.current,
                        lineHeight = 16.sp
                    ),
                    decorationBox = { innerTextField ->
                        Box(
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (name.isEmpty()) {
                                Text(
                                    "新标签名称",
                                    style = LocalTextStyle.current.copy(
                                        color = LocalContentColor.current.copy(alpha = 0.4f)
                                    )
                                )
                            }
                            innerTextField()
                        }
                    }
                )
                IconButton(enabled = enabled, onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onPickMembers()
                }) {
                    Icon(painterResource(R.drawable.ic_user_round_cog), null)
                }
                IconButton(enabled = enabled, onClick = {
                    onCreate()
                }) {
                    Icon(painterResource(R.drawable.ic_tag_plus_outline), null)
                }
            }
        }
    }
}

@Composable
internal fun TagColorDialog(newTagColor: Color?, onDismiss: () -> Unit, onSave: (Color?) -> Unit) {
    val hapticFeedback = LocalHapticFeedback.current
    var color by remember(newTagColor) { mutableStateOf(newTagColor) }
    SnackbarAlertDialog(onDismissRequest = {
        onDismiss()
    }, confirmButton = {
        Button(onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onSave(color)
        }) {
            Text("保存")
        }
    }, dismissButton = {
        OutlinedButton(onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onSave(null)
        }) {
            Text("恢复默认")
        }
    }, icon = {
        Icon(
            painterResource(R.drawable.ic_palette),
            null,
            modifier = Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.primary
        )
    }, title = {
        Text("设置标签颜色")
    }, text = {
        val controller = rememberColorPickerController()
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            HsvColorPicker(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
                controller = controller,
                onColorChanged = {
                    color = it.color
                })
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(
                        color ?: Color.Transparent,
                        shape = RoundedCornerShape(4.dp)
                    )
                    .border(
                        1.dp,
                        if (isSystemInDarkTheme()) Color.White else Color.Black,
                        RoundedCornerShape(4.dp)
                    )
            )
        }

    })
}
