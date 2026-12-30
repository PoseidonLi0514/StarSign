/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.skydoves.colorpicker.compose.BrightnessSlider
import com.github.skydoves.colorpicker.compose.HsvColorPicker
import com.github.skydoves.colorpicker.compose.rememberColorPickerController
import io.starsign.app.R
import io.starsign.app.components.SnackbarAlertDialog
import io.starsign.app.ui.theme.buildCustomColorScheme
import io.starsign.app.ui.theme.formatHexColor
import io.starsign.app.ui.theme.parseHexColorOrNull

/**
 * 自定义主题色取色弹窗：提供 HSV 色盘、明度滑块、Hex 精确输入与 Material 3 实时主题预览。
 */
@Composable
internal fun CustomThemeColorDialog(
    initialColor: Color,
    onDismiss: () -> Unit,
    onResetDefault: () -> Unit,
    onConfirmColor: (Color) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val isDark = isSystemInDarkTheme()
    val controller = rememberColorPickerController()
    var selectedColor by remember(initialColor) { mutableStateOf(initialColor) }
    var hexInput by remember(initialColor) {
        mutableStateOf(formatHexColor(initialColor.toArgb()).removePrefix("#"))
    }
    var isHexInvalid by remember { mutableStateOf(false) }
    val previewScheme = remember(selectedColor, isDark) {
        buildCustomColorScheme(selectedColor.toArgb(), isDark)
    }

    SnackbarAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_palette),
                contentDescription = null,
                tint = previewScheme.primary,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text("自定义主题色", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HsvColorPicker(
                    modifier = Modifier.size(196.dp),
                    controller = controller,
                    initialColor = initialColor,
                    onColorChanged = { envelope ->
                        if (envelope.fromUser) {
                            selectedColor = envelope.color
                            hexInput = formatHexColor(envelope.color.toArgb()).removePrefix("#")
                            isHexInvalid = false
                        }
                    }
                )

                BrightnessSlider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp),
                    controller = controller,
                    borderRadius = 14.dp,
                    initialColor = initialColor,
                    onColorChanged = { envelope ->
                        if (envelope.fromUser) {
                            selectedColor = envelope.color
                            hexInput = formatHexColor(envelope.color.toArgb()).removePrefix("#")
                            isHexInvalid = false
                        }
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(selectedColor)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(10.dp)
                            )
                    )
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { raw ->
                            val filtered = raw
                                .removePrefix("#")
                                .uppercase()
                                .filter { it in '0'..'9' || it in 'A'..'F' }
                                .take(6)
                            hexInput = filtered
                            val parsed = parseHexColorOrNull(filtered)
                            if (parsed != null) {
                                isHexInvalid = false
                                val parsedColor = Color(parsed)
                                selectedColor = parsedColor
                                controller.selectByColor(parsedColor, fromUser = false)
                            } else {
                                isHexInvalid = filtered.isNotEmpty()
                            }
                        },
                        prefix = { Text("#", fontFamily = FontFamily.Monospace) },
                        label = { Text("色值 (HEX)") },
                        isError = isHexInvalid,
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                // 实时展示派生后的 Material 3 主色、容器色与点缀色，避免用户盲选
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = previewScheme.surfaceContainer,
                    border = BorderStroke(1.dp, previewScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "主题配色预览",
                            fontSize = 11.sp,
                            color = previewScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = previewScheme.primary,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "主色",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = previewScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = previewScheme.primaryContainer,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "容器",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = previewScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = previewScheme.tertiaryContainer,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "点缀",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = previewScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                TextButton(
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onResetDefault()
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("恢复默认星空金紫")
                }
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onDismiss()
                }
            ) {
                Text("取消")
            }
        },
        confirmButton = {
            Button(
                enabled = !isHexInvalid,
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onConfirmColor(selectedColor)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = previewScheme.primary,
                    contentColor = previewScheme.onPrimary
                )
            ) {
                Text("应用主题色")
            }
        }
    )
}
