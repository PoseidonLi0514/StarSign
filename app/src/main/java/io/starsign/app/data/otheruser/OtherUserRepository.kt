/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.data.otheruser

import androidx.datastore.core.DataStore
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.utilities.checkPredictable

/** 页面可能只显示目录的一部分，不能把可见列表的下标直接写进存储。 */
internal class OtherUserRepository(private val store: DataStore<ChaoxingSignFakerDataStore>) {
    suspend fun move(id: String, targetId: String) {
        store.updateData { moveUser(it, id, targetId) }
    }

    suspend fun remove(id: String) {
        store.updateData { removeUser(it, id) }
    }

    suspend fun setDeviceBadgeHidden(hidden: Boolean) {
        store.updateData { data ->
            data.toBuilder().setPreferences(
                data.preferences.toBuilder().setIsIgnoreAllConsistentDeviceCodeComponents(hidden)
            ).build()
        }
    }

    suspend fun markDeviceTipRead() {
        store.updateData { data ->
            data.toBuilder().setLearntTooltips(
                data.learntTooltips.toBuilder().setSupportConsistentDeviceCodeInOtherSession(true)
            ).build()
        }
    }

    suspend fun markListTipRead() {
        store.updateData { data ->
            data.toBuilder().setLearntTooltips(
                data.learntTooltips.toBuilder().setSupportCloneOtherUserSession(true)
            ).build()
        }
    }
}

private fun ChaoxingSignFakerDataStore.userIndex(id: String): Int {
    val index = otherUsersList.indexOfFirst { it.phoneNumber == id }
    checkPredictable(index >= 0) { "该用户已不存在" }
    return index
}

internal fun moveUser(data: ChaoxingSignFakerDataStore, id: String, targetId: String): ChaoxingSignFakerDataStore {
    val from = data.userIndex(id)
    val to = data.userIndex(targetId)
    if (from == to) return data
    return data.toBuilder().removeOtherUsers(from).addOtherUsers(to, data.getOtherUsers(from)).build()
}

internal fun removeUser(data: ChaoxingSignFakerDataStore, id: String): ChaoxingSignFakerDataStore {
    val index = data.userIndex(id)
    val removed = data.getOtherUsers(index)
    val builder = data.toBuilder().removeOtherUsers(index)
    // 若删除的是寝室导入成员，清零本地 membershipEpoch 使下次静默同步拉取全量以恢复（与删除确认弹窗提示一致）
    if (removed.isFromDorm && data.dormState.membershipEpoch > 0L) {
        builder.setDormState(data.dormState.toBuilder().setMembershipEpoch(0L).build())
    }
    return builder.build()
}
