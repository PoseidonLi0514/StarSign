/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.tags.resolveUserTags

/** 使用与本地用户目录一致的唯一键。列表只接收展示字段，不持有完整账号记录。 */
internal data class OtherUserRow(
    val id: String,
    val name: String,
    val tags: List<OtherUserTagType>,
    val isObsoleteSession: Boolean,
    val isNotRandomizedDeviceCode: Boolean,
    val isDeviceCodeDuplicatedSignBefore: Boolean,
    val isEnhancedDeviceInformation: Boolean
)

internal sealed interface DialogState {
    data object Tags : DialogState
    data object Input : DialogState
    data object Link : DialogState
    data object Scan : DialogState
    data class ImportResult(val tips: String) : DialogState
    data object DeviceHelp : DialogState
    data class Repair(val id: String) : DialogState
    sealed interface PhotoSource : DialogState
    data object Photos : PhotoSource
    data class Settings(val id: String) : PhotoSource
    data class Camera(val returnTo: PhotoSource) : DialogState
}

internal data class OtherUserUiState(
    val rows: List<OtherUserRow> = emptyList(),
    val tags: List<OtherUserTagType> = emptyList(),
    val dialog: DialogState? = null,
    val isDeviceBadgeHidden: Boolean = false,
    val isDeviceTipVisible: Boolean = false,
    val isListTipVisible: Boolean = false,
    val sessionsById: Map<String, ChaoxingOtherUserSession> = emptyMap()
)

/** 持久化列表只有 DataStore 一个来源；弹窗和相机返回目标不随列表下标移动。 */
internal class OtherUserStateHolder {
    private val current = MutableStateFlow(OtherUserUiState())
    val uiState = current.asStateFlow()

    private var initialHiddenIds: Set<String>? = null

    fun refresh(data: ChaoxingSignFakerDataStore) {
        val tags = data.tagsLibraryList
        // 旧页面只在打开时裁掉前缀。若每次重排后都重新取下标，移到首行前的用户会消失。
        val hidden = initialHiddenIds ?: run {
            val start = data.otherUsersList.indexOfFirst { it.phoneNumber == data.loginSession.phoneNumber }
            data.otherUsersList.take(start.coerceAtLeast(0)).map { it.phoneNumber }.toSet()
                .also { initialHiddenIds = it }
        }
        val rows = ArrayList<OtherUserRow>(data.otherUsersList.size)
        val sessionsById = LinkedHashMap<String, ChaoxingOtherUserSession>(data.otherUsersList.size)
        data.otherUsersList.forEach { user ->
            if (user.phoneNumber in hidden) return@forEach
            if (user.phoneNumber !in sessionsById) {
                sessionsById[user.phoneNumber] = user
            }
            rows.add(
                OtherUserRow(
                    id = user.phoneNumber,
                    name = user.name,
                    tags = resolveUserTags(tags, user.tagsList),
                    isObsoleteSession = user.isObsoleteSession,
                    isNotRandomizedDeviceCode = user.isNotRandomizedDeviceCode,
                    isDeviceCodeDuplicatedSignBefore = user.isDeviceCodeDuplicatedSignBefore,
                    isEnhancedDeviceInformation = user.isEnhancedDeviceInformation
                )
            )
        }
        current.update { previous ->
            OtherUserUiState(
                rows = rows,
                tags = tags,
                dialog = previous.dialog?.takeIf { it.isAvailable(rows) },
                isDeviceBadgeHidden = data.preferences.isIgnoreAllConsistentDeviceCodeComponents,
                isDeviceTipVisible = !data.learntTooltips.supportConsistentDeviceCodeInOtherSession,
                isListTipVisible = !data.learntTooltips.supportCloneOtherUserSession,
                sessionsById = sessionsById
            )
        }
    }

    fun show(dialog: DialogState) {
        current.update { if (dialog.isAvailable(it.rows)) it.copy(dialog = dialog) else it }
    }

    fun completeScan(tips: String) {
        current.update { if (it.dialog == DialogState.Scan) it.copy(dialog = DialogState.ImportResult(tips)) else it }
    }

    /** 过期回调不能关闭之后打开的另一层；相机只回到它的发起者。 */
    fun dismiss(expected: DialogState) {
        current.update { state ->
            if (state.dialog != expected) state
            else state.copy(dialog = (expected as? DialogState.Camera)?.returnTo)
        }
    }

    private fun DialogState.isAvailable(rows: List<OtherUserRow>): Boolean = when (this) {
        is DialogState.Settings -> rows.any { it.id == id }
        is DialogState.Repair -> rows.any { it.id == id }
        is DialogState.Camera -> returnTo.isAvailable(rows)
        else -> true
    }
}
