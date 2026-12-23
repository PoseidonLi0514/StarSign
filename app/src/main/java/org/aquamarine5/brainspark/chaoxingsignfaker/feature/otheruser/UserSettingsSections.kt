/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.LocalAppPreferences

@Composable
internal fun CollapsibleSettingsSection(
    title: String,
    expanded: Boolean,
    enabled: Boolean = true,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "collapsibleSettingsSectionArrow"
    )
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, role = Role.Button, onClick = onToggle)
                .padding(vertical = 6.dp)
        ) {
            Icon(
                painterResource(R.drawable.ic_arrow_down),
                contentDescription = if (expanded) "收起" else "展开",
                modifier = Modifier
                    .size(18.dp)
                    .rotate(arrowRotation)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
    AnimatedVisibility(
        visible = expanded,
        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut()
    ) {
        Column { content() }
    }
}

@Composable
internal fun ConsistentDeviceCodeHelpDialog(
    isIgnoreAllConsistentDeviceCodeComponents: Boolean,
    onIgnoreAllConsistentDeviceCodeComponentsChange: (Boolean) -> Unit,
    onDismissRequest: () -> Unit
) {
    val checkIconId = "deviceCodeCheckIcon"
    val crossIconId = "deviceCodeCrossIcon"
    SnackbarAlertDialog(onDismissRequest = onDismissRequest, icon = {
        Icon(
            painterResource(R.drawable.ic_sparkles),
            null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(40.dp)
        )
    }, title = {
        Text("设备码说明")
    }, text = {
        Column {
            Column(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .verticalScroll(rememberScrollState())
                    .zIndex(1f)
            ) {
                Text(
                    buildAnnotatedString {
                        append("▪ 为了给代签用户绑定统一的设备码，请让代签用户更新到 StarSign 最新版本，然后此机去重新扫描 StarSign 的用户页二维码或重新根据链接导入以绑定设备码。绑定设备码后，无论是在机主的学习通应用上、机主的 StarSign 上和已经绑定过设备码的 StarSign 进行代签上都会被学习通认为是同一台设备，不会在教师端检测出\"更换了签到设备\"。\n")
                        append("▪ 没有绑定设备码的用户在使用 StarSign 代签时，会在之后的所有签到上固定每个用户不同的随机设备码。随机设备码只能保证每次都使用 StarSign 时不出现\"更换了签到设备\"，但如果代签用户在自己的学习通应用上、或其他 StarSign 用户为此用户签到过一次，则还是会出现\"更换了签到设备\"的异常。\n")
                        append("▪ 已绑定设备码的代签用户会有")
                        appendInlineContent(checkIconId, "[已绑定统一设备码标识]")
                        append("的标识，没有绑定统一设备码而是使用固定的随机设备码的用户会用")
                        appendInlineContent(crossIconId, "[固定随机设备码标识]")
                        append("的标识。")
                    },
                    inlineContent = mapOf(
                        checkIconId to InlineTextContent(
                            Placeholder(
                                width = 16.sp,
                                height = 16.sp,
                                placeholderVerticalAlign = PlaceholderVerticalAlign.Center
                            )
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_tablet_smartphone_check),
                                contentDescription = "已绑定统一设备码",
                                tint = Color(0xFF4CAF50)
                            )
                        },
                        crossIconId to InlineTextContent(
                            Placeholder(
                                width = 16.sp,
                                height = 16.sp,
                                placeholderVerticalAlign = PlaceholderVerticalAlign.Center
                            )
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_tablet_smartphone_x),
                                contentDescription = "固定随机设备码",
                                tint = Color(0xFFFF9800)
                            )
                        }
                    )
                )
                HorizontalDivider(modifier = Modifier.padding(0.dp, 8.dp))
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append("学习通检测前后签到设备的机制并不是在所有学校都启用，如果你确定你的学校没有此机制且不想看见代签用户后面的关于设备码的图标，可以点击下方的按钮关闭，你可以随时在设置页修改此选项。")
                        }
                    }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = isIgnoreAllConsistentDeviceCodeComponents,
                        onCheckedChange = onIgnoreAllConsistentDeviceCodeComponentsChange
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("关闭设备码提示图标")
                }
            }
        }
    }, confirmButton = {
        Button(onClick = onDismissRequest) {
            Text("关闭")
        }
    })
}

@Composable
internal fun UserDeviceLabel(user: OtherUserRow, onHelp: () -> Unit) {
    val hapticFeedback = LocalHapticFeedback.current
    val isDeviceCodeConsistent = user.isNotRandomizedDeviceCode
    val isDeviceCodeDuplicated = user.isDeviceCodeDuplicatedSignBefore
    val isDeviceInformationOutdated =
        user.isNotRandomizedDeviceCode && !user.isEnhancedDeviceInformation
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(
            painterResource(
                if (isDeviceCodeDuplicated) R.drawable.ic_tablet_smartphone_warning
                else if (isDeviceInformationOutdated) R.drawable.ic_tablet_smartphone_info
                else if (isDeviceCodeConsistent) R.drawable.ic_tablet_smartphone_check
                else R.drawable.ic_tablet_smartphone_x
            ),
            contentDescription = null,
            tint = when {
                isDeviceCodeDuplicated -> Color(0xFFFF9800)
                isDeviceInformationOutdated -> Color(0xFFC08EAF)
                isDeviceCodeConsistent -> Color(0xFF4CAF50)
                else -> Color(0xFFFF9800)
            },
            modifier = Modifier
                .size(28.dp)
                .padding(end = 3.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            when {
                isDeviceCodeDuplicated -> "此用户之前设置了设备码，但签到时仍然出现了同一个设备码重复签到的情况，为避免后续签到失败，已回退此用户的设备码为随机设备码。"
                isDeviceInformationOutdated -> "在 StarSign 版本更新后，支持同步了更多的设备信息，需要重新导入此用户以更新。"
                isDeviceCodeConsistent -> "此用户已设置统一的设备码。"
                else -> "此用户还没有设置统一的设备码，可能签到时在老师端会显示\"更改了签到设备\"。"
            },
            fontSize = 13.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = {
                hapticFeedback.performHapticFeedback(
                    HapticFeedbackType.ContextClick
                )
                onHelp()
            }, modifier = Modifier.size(32.dp)
        ) {
            Icon(
                painterResource(R.drawable.ic_circle_question_mark),
                contentDescription = "设备码说明",
                tint = Color.Gray,
                modifier = Modifier.size(24.dp)
            )
        }
    }
    HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SchoolPicker(
    schools: List<Pair<Int, String>>,
    selectedFid: Int?,
    isSavingDatastore: Boolean,
    isLoadingSchools: Boolean,
    hasLoaded: Boolean,
    onSelect: (Int) -> Unit,
    onRetry: () -> Unit
) {
    val isDevelopedMode = LocalAppPreferences.current.isDevelopedMode
    var isSchoolExpanded by remember { mutableStateOf(false) }
    Text("学校单位", fontWeight = FontWeight.Bold)
    ExposedDropdownMenuBox(
        expanded = isSchoolExpanded,
        onExpandedChange = {
            if (!isSavingDatastore && schools.isNotEmpty())
                isSchoolExpanded = it
        }
    ) {
        OutlinedTextField(
            value = schools.firstOrNull { it.first == selectedFid }?.second
                ?: if (isLoadingSchools) "正在加载学校单位…" else "未能加载学校单位",
            onValueChange = {},
            readOnly = true,
            enabled = !isSavingDatastore && schools.isNotEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(
                    ExposedDropdownMenuAnchorType.PrimaryNotEditable
                ),
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(
                    isSchoolExpanded
                )
            },
            supportingText = if (isDevelopedMode && selectedFid != null) {
                {
                    Text(
                        "fid=$selectedFid",
                        color = Color.Gray,
                        fontSize = 11.sp
                    )
                }
            } else null
        )
        ExposedDropdownMenu(
            expanded = isSchoolExpanded,
            onDismissRequest = { isSchoolExpanded = false }
        ) {
            schools.forEach { (fid, name) ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(name)
                            if (isDevelopedMode) {
                                Text(
                                    "fid=$fid",
                                    color = Color.Gray,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    },
                    onClick = {
                        onSelect(fid)
                        isSchoolExpanded = false
                    },
                    enabled = !isSavingDatastore,
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                )
            }
        }
    }
    if (!isLoadingSchools && !hasLoaded) {
        TextButton(
            onClick = { onRetry() },
            enabled = !isSavingDatastore
        ) {
            Text("重新加载学校单位")
        }
    }
}
