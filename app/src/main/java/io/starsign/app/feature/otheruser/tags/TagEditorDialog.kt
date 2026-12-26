/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser.tags

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.components.SnackbarAlertDialog
import io.starsign.app.data.dorm.DormCrypto
import io.starsign.app.datastore.OtherUserTagType
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.snackbarReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class TagMember(
    val id: String,
    val name: String,
    val tagIds: List<Int>,
    val isFromDorm: Boolean = false
)

private data class TagDraft(
    val name: String = "",
    val color: Color? = null,
    val memberIds: Set<String> = emptySet()
)

private sealed interface TagDialog {
    data object Palette : TagDialog
    data class Members(val tagId: Int?) : TagDialog
    data class Delete(val tagId: Int) : TagDialog
}

/** 草稿不写回传入的目录或用户；只有提交成功才能清空草稿或关闭确认框。 */
@Composable
internal fun TagEditorDialog(
    tags: List<OtherUserTagType>,
    users: List<TagMember>,
    onDismiss: () -> Unit,
    onCreate: suspend (String, Long, Set<String>) -> Unit,
    onRemove: suspend (Int) -> Unit,
    onMove: suspend (Int, Int) -> Unit,
    onSetUsers: suspend (Int, Set<String>, Set<String>) -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var draft by remember { mutableStateOf(TagDraft()) }
    var dialog by remember { mutableStateOf<TagDialog?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var reorderResetVersion by remember { mutableIntStateOf(0) }

    fun save(
        host: SnackbarHostState,
        message: String,
        onRejectedOrFailed: () -> Unit = {},
        action: suspend () -> Unit
    ) {
        if (isSaving) {
            onRejectedOrFailed()
            return
        }
        isSaving = true
        scope.launch {
            try {
                runCatching { action() }.onFailure {
                    if (it !is CancellationException) onRejectedOrFailed()
                    it.snackbarReport(host, scope, message, haptic)
                }
            } finally {
                isSaving = false
            }
        }
    }

    fun dismiss() {
        if (!isSaving) onDismiss()
    }

    SnackbarAlertDialog(
        onDismissRequest = ::dismiss,
        confirmButton = {
            OutlinedButton(enabled = !isSaving, onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                dismiss()
            }) { Text("关闭") }
        },
        icon = { Icon(painterResource(R.drawable.ic_tags), null, Modifier.size(40.dp), MaterialTheme.colorScheme.primary) },
        title = { Text("管理标签") },
        text = { host ->
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                NewTagForm(
                    name = draft.name,
                    color = draft.color,
                    enabled = !isSaving,
                    onNameChange = { draft = draft.copy(name = it) },
                    onPickColor = { dialog = TagDialog.Palette },
                    onPickMembers = { dialog = TagDialog.Members(null) },
                    onCreate = {
                        val submitted = draft
                        save(host, "创建标签失败") {
                            onCreate(submitted.name, encodeTagColor(submitted.color), submitted.memberIds)
                            draft = TagDraft()
                        }
                    }
                )
                TagDirectory(
                    tags = tags,
                    users = users,
                    enabled = !isSaving,
                    reorderResetVersion = reorderResetVersion,
                    onEdit = { dialog = TagDialog.Members(it) },
                    onDelete = { dialog = TagDialog.Delete(it) },
                    onMove = { id, to ->
                        save(
                            host = host,
                            message = "保存标签顺序失败",
                            onRejectedOrFailed = { reorderResetVersion++ }
                        ) {
                            onMove(id, to)
                            host.displaySnackbar("新顺序已保存", scope)
                        }
                    }
                )
            }
        }
    )

    when (val child = dialog) {
        null -> Unit
        TagDialog.Palette -> TagColorDialog(draft.color, onDismiss = { dialog = null }) {
            draft = draft.copy(color = it)
            dialog = null
        }
        is TagDialog.Delete -> tags.firstOrNull { it.id == child.tagId }?.let { tag ->
            TagDeleteConfirmationDialog(tag.name, isSaving, onDismissRequest = { dialog = null }) { host ->
                save(host, "删除标签失败") {
                    onRemove(tag.id)
                    dialog = null
                }
            }
        }
        is TagDialog.Members -> key(child.tagId) {
            val tag = tags.firstOrNull { it.id == child.tagId }
            if (child.tagId == null || tag != null) {
                TagMembersDialog(
                    users = users,
                    title = tag?.let { "修改 ${it.name} 标签的用户" } ?: "为新标签选择用户",
                    initial = tag?.let { users.filter { user -> it.id in user.tagIds }.map { user -> user.id }.toSet() }
                        ?: draft.memberIds,
                    isSaving = isSaving,
                    onDismiss = { dialog = null },
                    onConfirm = { host, memberIds ->
                        if (tag == null) {
                            draft = draft.copy(memberIds = memberIds)
                            dialog = null
                        } else {
                            save(host, "保存标签关联失败") {
                                onSetUsers(tag.id, users.map { it.id }.toSet(), memberIds)
                                dialog = null
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun TagMembersDialog(
    users: List<TagMember>,
    title: String,
    initial: Set<String>,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (SnackbarHostState, Set<String>) -> Unit
) {
    // 按用户标识保留本次修改；重排和 LazyColumn 回收不会改变勾选目标。
    var selected by remember { mutableStateOf(initial) }
    val haptic = LocalHapticFeedback.current
    SnackbarAlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(title) },
        icon = { Icon(painterResource(R.drawable.ic_user_round_cog), null, Modifier.size(40.dp), MaterialTheme.colorScheme.primary) },
        confirmButton = {
            val host = LocalSnackbarHostState.current
            Button(enabled = !isSaving, onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                onConfirm(host, selected)
            }) { Text(if (isSaving) "保存中" else "保存") }
        },
        dismissButton = {
            OutlinedButton(enabled = !isSaving, onClick = onDismiss) { Text("不保存退出") }
        },
        text = {
            LazyColumn {
                items(users, key = { it.id }) { user ->
                    val checked = user.id in selected
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(!isSaving) {
                            haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                            selected = if (checked) selected - user.id else selected + user.id
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked, onCheckedChange = null, enabled = !isSaving)
                        val displayPhone = if (user.isFromDorm) DormCrypto.maskPhoneNumber(user.id) else user.id
                        Text("${user.name} ($displayPhone)", fontSize = 14.sp, lineHeight = 16.sp)
                    }
                }
            }
        }
    )
}
