/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.otheruser

import androidx.datastore.core.DataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import kotlin.random.Random

/** 按 Proto DataStore 的最新快照原子更新标签目录和账号关联。 */
internal class TagRepository(
    private val dataStore: DataStore<ChaoxingSignFakerDataStore>
) {
    suspend fun add(
        name: String,
        color: Long,
        selectedPhoneNumbers: Set<String>
    ): ChaoxingSignFakerDataStore = dataStore.updateData { current ->
        val tag = OtherUserTagType.newBuilder()
            .setId(Random.nextInt(21_20061215))
            .setName(name)
            .setColor(color)
            .build()
        addTag(current, tag, selectedPhoneNumbers)
    }

    suspend fun remove(tagId: Int): ChaoxingSignFakerDataStore =
        dataStore.updateData { current -> removeTag(current, tagId) }

    suspend fun setUsers(
        tagId: Int,
        visiblePhoneNumbers: Set<String>,
        selectedPhoneNumbers: Set<String>
    ): ChaoxingSignFakerDataStore = dataStore.updateData { current ->
        setTagUsers(current, tagId, visiblePhoneNumbers, selectedPhoneNumbers)
    }

    suspend fun replaceUserTags(
        phoneNumber: String,
        tagIds: List<Int>
    ): ChaoxingSignFakerDataStore =
        dataStore.updateData { current -> replaceUserTags(current, phoneNumber, tagIds) }

    suspend fun move(tagId: Int, toIndex: Int): ChaoxingSignFakerDataStore =
        dataStore.updateData { current -> moveTag(current, tagId, toIndex) }
}
