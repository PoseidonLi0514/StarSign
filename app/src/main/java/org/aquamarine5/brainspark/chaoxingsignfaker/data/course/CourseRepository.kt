/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.course

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.first
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingClassSchedule
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore

data class CoursePreferencesSnapshot(
    val preferredClassIds: Set<Int>,
    val isCaptchaAutoResolveTipVisible: Boolean
)

/**
 * 封装课程列表相关的 DataStore 读写（星标班级与新功能提示已读标记），每次基于最新快照更新。
 */
class CourseRepository(
    private val store: DataStore<ChaoxingSignFakerDataStore>
) {
    suspend fun readClassSchedule(): ChaoxingClassSchedule =
        store.data.first().classSchedule

    suspend fun readPreferencesSnapshot(): CoursePreferencesSnapshot {
        val data = store.data.first()
        return CoursePreferencesSnapshot(
            preferredClassIds = data.preferClassIdList.toSet(),
            isCaptchaAutoResolveTipVisible = !data.learntTooltips.sliderCaptchaAutoResolveByModel
        )
    }

    suspend fun addPreferredClassIds(classIds: Collection<Int>): Set<Int> {
        val updated = store.updateData { current ->
            val existing = current.preferClassIdList.toSet()
            val toAdd = classIds.filterNot { it in existing }
            if (toAdd.isEmpty()) {
                current
            } else {
                current.toBuilder()
                    .addAllPreferClassId(toAdd)
                    .build()
            }
        }
        return updated.preferClassIdList.toSet()
    }

    suspend fun removePreferredClassIds(classIds: Collection<Int>): Set<Int> {
        val targetSet = classIds.toSet()
        val updated = store.updateData { current ->
            val filtered = current.preferClassIdList.filterNot { it in targetSet }
            if (filtered.size == current.preferClassIdCount) {
                current
            } else {
                current.toBuilder()
                    .clearPreferClassId()
                    .addAllPreferClassId(filtered)
                    .build()
            }
        }
        return updated.preferClassIdList.toSet()
    }

    suspend fun markCaptchaAutoResolveTipRead() {
        store.updateData { current ->
            if (current.learntTooltips.sliderCaptchaAutoResolveByModel) {
                current
            } else {
                current.toBuilder()
                    .setLearntTooltips(
                        current.learntTooltips.toBuilder()
                            .setSliderCaptchaAutoResolveByModel(true)
                            .build()
                    )
                    .build()
            }
        }
    }
}
