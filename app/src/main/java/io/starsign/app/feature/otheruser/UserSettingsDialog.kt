/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import io.starsign.app.R
import io.starsign.app.components.SnackbarAlertDialog
import io.starsign.app.datastore.OtherUserTagType
import io.starsign.app.feature.otheruser.tags.tagColor
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.snackbarReport

internal data class SchoolChoices(val items: List<Pair<Int, String>>, val selectedFid: Int?)

private enum class SettingsChild { Delete, DeviceHelp }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UserSettingsDialog(
    user: OtherUserRow,
    tags: List<OtherUserTagType>,
    isDeviceBadgeHidden: Boolean,
    onDeviceBadgeHiddenChange: (Boolean) -> Unit,
    onLoadSchools: suspend () -> SchoolChoices,
    onLoadPreview: suspend () -> Bitmap?,
    onSaveSchool: suspend (Int) -> Unit,
    onSaveTags: suspend (List<Int>) -> Unit,
    onDelete: suspend () -> Unit,
    onDismiss: () -> Unit,
    photoContent: @Composable (enabled: Boolean) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val settingsPhoneNumber = user.id
    var schoolChoices by remember(settingsPhoneNumber) { mutableStateOf<SchoolChoices?>(null) }
    var selectedFid by remember(settingsPhoneNumber) { mutableStateOf<Int?>(null) }
    var isSchoolSectionExpanded by remember(settingsPhoneNumber) { mutableStateOf(false) }
    var isLoadingSchools by remember(settingsPhoneNumber) { mutableStateOf(false) }
    var schoolLoadAttempt by remember(settingsPhoneNumber) { mutableIntStateOf(0) }
    var isTagsSectionExpanded by remember(settingsPhoneNumber) { mutableStateOf(false) }
    var isFacePhotoSectionExpanded by remember(settingsPhoneNumber) { mutableStateOf(false) }
    var isShareOtherUserExpanded by remember(settingsPhoneNumber) { mutableStateOf(false) }
    var shareOtherUserQrCode by remember(settingsPhoneNumber) { mutableStateOf<Bitmap?>(null) }
    val settingsLazyListState = rememberLazyListState()

    var child by remember(settingsPhoneNumber) { mutableStateOf<SettingsChild?>(null) }
    var isSavingDatastore by remember { mutableStateOf(false) }
    val initialTags = remember(user.id) { user.tags.map { it.id }.toSet() }
    var selectedTags by remember(user.id) { mutableStateOf(initialTags) }

    fun submit(host: SnackbarHostState, message: String, action: suspend () -> Unit) {
        if (isSavingDatastore) return
        isSavingDatastore = true
        coroutineScope.launch {
            try {
                runCatching { action() }.onSuccess { onDismiss() }
                    .onFailure { it.snackbarReport(host, coroutineScope, message, hapticFeedback) }
            } finally {
                isSavingDatastore = false
            }
        }
    }

    SnackbarAlertDialog(
        onDismissRequest = {
            if (!isSavingDatastore) onDismiss()
        },
        icon = {
            Icon(
                painterResource(R.drawable.ic_user_round_pen),
                null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
        }, confirmButton = {
            val dialogSnackbarHost = LocalSnackbarHostState.current
            Button(onClick = {
                if (isSavingDatastore) return@Button
                val fidToSave = selectedFid?.takeIf { fid -> fid != schoolChoices?.selectedFid }
                val tagIds = if (initialTags == selectedTags) null else tags.mapNotNull { tag ->
                    tag.id.takeIf { it in selectedTags }
                }
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                isSavingDatastore = true
                coroutineScope.launch {
                    try {
                        var isSchoolSaved = false
                        if (fidToSave != null) {
                            val schoolResult = runCatching { onSaveSchool(fidToSave) }
                            val schoolFailure = schoolResult.exceptionOrNull()
                            if (schoolFailure != null) {
                                schoolFailure.snackbarReport(
                                    dialogSnackbarHost,
                                    coroutineScope,
                                    "保存学校单位失败",
                                    hapticFeedback
                                )
                                return@launch
                            }
                            schoolChoices = schoolChoices?.copy(selectedFid = fidToSave)
                            isSchoolSaved = true
                        }
                        if (tagIds != null) {
                            val tagFailure = runCatching { onSaveTags(tagIds) }.exceptionOrNull()
                            if (tagFailure != null) {
                                // 学校单位与标签分两次落盘，局部失败时明确提示已保存项并保留弹窗供重试。
                                val prefix = if (isSchoolSaved) {
                                    "学校单位已保存，但保存用户标签失败"
                                } else {
                                    "保存用户标签失败"
                                }
                                tagFailure.snackbarReport(
                                    dialogSnackbarHost,
                                    coroutineScope,
                                    prefix,
                                    hapticFeedback
                                )
                                return@launch
                            }
                        }
                        onDismiss()
                    } finally {
                        isSavingDatastore = false
                    }
                }
            }, enabled = !isSavingDatastore) {
                Text(if (isSavingDatastore) "保存中" else "保存")
            }
        }, dismissButton = {
            Button(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    child = SettingsChild.Delete
                },
                enabled = !isSavingDatastore,
                colors = ButtonDefaults.buttonColors(Color(0xFFF1441D))
            ) {
                Text("删除用户", color = Color.White)
            }
        }, title = {
            Text("设置${user.name}用户")
        }, text = { dialogSnackbarHost ->
            LaunchedEffect(settingsPhoneNumber, isSchoolSectionExpanded, schoolLoadAttempt) {
                if (!isSchoolSectionExpanded || schoolChoices != null) return@LaunchedEffect
                isLoadingSchools = true
                val result = runCatching { onLoadSchools() }
                isLoadingSchools = false
                result.onSuccess {
                    schoolChoices = it
                    selectedFid = it.selectedFid
                }.onFailure {
                    it.snackbarReport(
                        dialogSnackbarHost,
                        coroutineScope,
                        "加载学校单位失败",
                        hapticFeedback
                    )
                }
            }
            LaunchedEffect(settingsPhoneNumber, isShareOtherUserExpanded) {
                if (!isShareOtherUserExpanded) return@LaunchedEffect
                if (shareOtherUserQrCode != null) return@LaunchedEffect
                shareOtherUserQrCode = runCatching { onLoadPreview() }.onFailure {
                    it.snackbarReport(
                        dialogSnackbarHost,
                        coroutineScope,
                        "生成二维码失败",
                        hapticFeedback
                    )
                }.getOrNull()
            }
            Column {
                LazyColumn(state = settingsLazyListState) {
                    item {
                        UserDeviceLabel(user) { child = SettingsChild.DeviceHelp }
                    }
                    item {
                        CollapsibleSettingsSection(
                            title = "修改用户标签",
                            expanded = isTagsSectionExpanded,
                            enabled = !isSavingDatastore,
                            onToggle = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                isTagsSectionExpanded = !isTagsSectionExpanded
                            }
                        ) {
                            if (tags.isEmpty()) {
                                Text(
                                    "暂无可用标签，设置用户标签前请先创建标签。",
                                    fontStyle = FontStyle.Italic,
                                    color = Color.Gray,
                                    modifier = Modifier.padding(6.dp)
                                )
                            } else
                                tags.forEach { tag ->
                                    key(tag.id) {
                                        val checked = tag.id in selectedTags
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp)
                                                .clickable(!isSavingDatastore) {
                                                    selectedTags = if (checked) selectedTags - tag.id else selectedTags + tag.id
                                                }
                                        ) {
                                            Checkbox(checked, onCheckedChange = null, enabled = !isSavingDatastore)
                                            Icon(painterResource(R.drawable.ic_tag), null, Modifier.size(24.dp), tagColor(tag.color))
                                            Spacer(Modifier.width(4.dp))
                                            Text(tag.name)
                                        }
                                    }
                                }
                        }
                    }
                    item {
                        Spacer(modifier = Modifier.height(12.dp))
                        CollapsibleSettingsSection(
                            title = "设置用户人脸识别照片",
                            expanded = isFacePhotoSectionExpanded,
                            enabled = !isSavingDatastore,
                            onToggle = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                isFacePhotoSectionExpanded = !isFacePhotoSectionExpanded
                            }
                        ) {
                            photoContent(!isSavingDatastore)
                        }
                    }
                    item {
                        Spacer(modifier = Modifier.height(12.dp))
                        CollapsibleSettingsSection(
                            title = "设置用户学校机构",
                            expanded = isSchoolSectionExpanded,
                            enabled = !isSavingDatastore,
                            onToggle = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                isSchoolSectionExpanded = !isSchoolSectionExpanded
                            }
                        ) {
                            SchoolPicker(
                                schools = schoolChoices?.items.orEmpty(),
                                selectedFid = selectedFid,
                                isSavingDatastore = isSavingDatastore,
                                isLoadingSchools = isLoadingSchools,
                                hasLoaded = schoolChoices != null,
                                onSelect = { selectedFid = it },
                                onRetry = { schoolLoadAttempt++ }
                            )
                        }
                    }
                    item {
                        Spacer(modifier = Modifier.height(12.dp))
                        if (user.isFromDorm) {
                            Text(
                                "该账号通过寝室自动同步，为保护室友账号安全，不支持二次分享导出。",
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = Color.Gray,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)
                            )
                        } else {
                            CollapsibleSettingsSection(
                                title = "分享此代签用户",
                                expanded = isShareOtherUserExpanded,
                                enabled = !isSavingDatastore,
                                onToggle = {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    isShareOtherUserExpanded = !isShareOtherUserExpanded
                                }
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .border(
                                                BorderStroke(
                                                    2.dp,
                                                    MaterialTheme.colorScheme.primary
                                                ),
                                                shape = RoundedCornerShape(9.dp)
                                            )
                                            .padding(9.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Crossfade(shareOtherUserQrCode) { v ->
                                            if (v != null) {
                                                Image(
                                                    bitmap = v.asImageBitmap(),
                                                    contentDescription = "QR Code",
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        "使用其他设备打开 StarSign 扫描二维码以添加该代签用户",
                                        fontSize = 12.sp,
                                        lineHeight = 14.sp,
                                        textAlign = TextAlign.Center,
                                        color = Color.Gray
                                    )
                                }
                            }
                        }
                    }
                }
            }
        })

    when (child) {
        SettingsChild.DeviceHelp -> ConsistentDeviceCodeHelpDialog(
            isIgnoreAllConsistentDeviceCodeComponents = isDeviceBadgeHidden,
            onIgnoreAllConsistentDeviceCodeComponentsChange = onDeviceBadgeHiddenChange,
            onDismissRequest = { child = null }
        )
        SettingsChild.Delete -> SnackbarAlertDialog(
            onDismissRequest = { if (!isSavingDatastore) child = null },
            icon = { Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(40.dp), Color.Red) },
            title = { Text("删除用户") },
            text = {
                Text(
                    if (user.isFromDorm) {
                        "确定要删除此寝室同步成员吗？删除后仅从本地代签列表暂时移除，下次寝室同步时会自动恢复；如需彻底解除同步，请前往“寝室”页退出寝室。"
                    } else {
                        "确定要删除此用户吗？此操作不可撤销。"
                    }
                )
            },
            confirmButton = {
                val host = LocalSnackbarHostState.current
                Button(enabled = !isSavingDatastore, onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    submit(host, "删除用户失败", onDelete)
                }) { Text("删除") }
            },
            dismissButton = {
                OutlinedButton(enabled = !isSavingDatastore, onClick = { child = null }) { Text("取消") }
            }
        )
        null -> Unit
    }
}
