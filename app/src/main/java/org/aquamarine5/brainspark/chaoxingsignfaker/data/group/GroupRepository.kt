/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.group

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.first
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore

/**
 * 统一封装群聊星标置顶（preferGroupId）的本地持久化读写。
 */
class GroupRepository(
    private val store: DataStore<ChaoxingSignFakerDataStore>
) {
    suspend fun readPreferredGroupIds(): List<String> {
        return store.data.first().preferGroupIdList
    }

    suspend fun setPreferredGroup(groupId: String, isPreferred: Boolean): List<String> {
        val updated = store.updateData { current ->
            val currentIds = current.preferGroupIdList
            if (isPreferred) {
                if (groupId in currentIds) {
                    current
                } else {
                    current.toBuilder().addPreferGroupId(groupId).build()
                }
            } else {
                if (groupId !in currentIds) {
                    current
                } else {
                    val remaining = currentIds.filterNot { it == groupId }
                    current.toBuilder()
                        .clearPreferGroupId()
                        .addAllPreferGroupId(remaining)
                        .build()
                }
            }
        }
        return updated.preferGroupIdList
    }
}
