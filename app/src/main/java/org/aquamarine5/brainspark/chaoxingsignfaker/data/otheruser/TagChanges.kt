/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.otheruser

import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.checkPredictable
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.requirePredictable

/** 按当前快照添加标签，并维护其初始用户关联。 */
internal fun addTag(
    dataStore: ChaoxingSignFakerDataStore,
    tag: OtherUserTagType,
    selectedPhoneNumbers: Set<String>
): ChaoxingSignFakerDataStore {
    requirePredictable(tag.name.isNotBlank()) { "标签名称不能为空" }
    requirePredictable(dataStore.tagsLibraryList.none { it.id == tag.id }) {
        "标签标识已存在，请重新创建"
    }
    requirePredictable(dataStore.tagsLibraryList.none { it.name == tag.name }) {
        "标签名称已存在"
    }

    return dataStore.toBuilder().apply {
        addTagsLibrary(0, tag)
        dataStore.otherUsersList.forEachIndexed { index, session ->
            if (session.phoneNumber in selectedPhoneNumbers && tag.id !in session.tagsList) {
                setOtherUsers(index, session.withTag(tag.id))
            }
        }
    }.build()
}

/** 一次性移除标签目录项和所有账号中的关联。 */
internal fun removeTag(
    dataStore: ChaoxingSignFakerDataStore,
    tagId: Int
): ChaoxingSignFakerDataStore {
    val tagIndex = dataStore.tagsLibraryList.indexOfFirst { it.id == tagId }
    checkPredictable(tagIndex >= 0) { "该标签已不存在" }

    return dataStore.toBuilder().apply {
        removeTagsLibrary(tagIndex)
        dataStore.otherUsersList.forEachIndexed { index, session ->
            if (tagId in session.tagsList) {
                setOtherUsers(index, session.withoutTag(tagId))
            }
        }
    }.build()
}

/** 按稳定手机号更新当前页面可见账号，保留其他记录和无关字段。 */
internal fun setTagUsers(
    dataStore: ChaoxingSignFakerDataStore,
    tagId: Int,
    visiblePhoneNumbers: Set<String>,
    selectedPhoneNumbers: Set<String>
): ChaoxingSignFakerDataStore {
    checkPredictable(dataStore.tagsLibraryList.any { it.id == tagId }) { "该标签已不存在" }

    return dataStore.toBuilder().apply {
        dataStore.otherUsersList.forEachIndexed { index, session ->
            if (session.phoneNumber !in visiblePhoneNumbers) return@forEachIndexed

            val isSelected = session.phoneNumber in selectedPhoneNumbers
            val isAssigned = tagId in session.tagsList
            if (isSelected && !isAssigned) {
                setOtherUsers(index, session.withTag(tagId))
            } else if (!isSelected && isAssigned) {
                setOtherUsers(index, session.withoutTag(tagId))
            }
        }
    }.build()
}

/** 只替换一个账号的标签 ID，其他账号及字段保持不变。 */
internal fun replaceUserTags(
    dataStore: ChaoxingSignFakerDataStore,
    phoneNumber: String,
    tagIds: List<Int>
): ChaoxingSignFakerDataStore {
    val userIndex = dataStore.otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
    checkPredictable(userIndex >= 0) { "该用户已不存在" }
    val available = dataStore.tagsLibraryList.map { it.id }.toSet()
    checkPredictable(tagIds.all { it in available }) { "标签已变化，请重新选择" }

    val session = dataStore.getOtherUsers(userIndex)
    if (session.tagsList == tagIds) return dataStore

    return dataStore.toBuilder()
        .setOtherUsers(userIndex, session.toBuilder().clearTags().addAllTags(tagIds))
        .build()
}

/** 按标签 ID 移动目录项，避免弹窗打开期间使用过期行号。 */
internal fun moveTag(
    dataStore: ChaoxingSignFakerDataStore,
    tagId: Int,
    toIndex: Int
): ChaoxingSignFakerDataStore {
    val fromIndex = dataStore.tagsLibraryList.indexOfFirst { it.id == tagId }
    val tagCount = dataStore.tagsLibraryCount
    checkPredictable(fromIndex >= 0 && toIndex in 0 until tagCount) { "标签已变化，请重新排序" }
    if (fromIndex == toIndex) return dataStore

    val reorderedTags = dataStore.tagsLibraryList.toMutableList().apply {
        add(toIndex, removeAt(fromIndex))
    }
    return dataStore.toBuilder().clearTagsLibrary().addAllTagsLibrary(reorderedTags).build()
}

private fun ChaoxingOtherUserSession.withTag(tagId: Int): ChaoxingOtherUserSession =
    toBuilder().addTags(tagId).build()

private fun ChaoxingOtherUserSession.withoutTag(tagId: Int): ChaoxingOtherUserSession =
    toBuilder().clearTags().addAllTags(tagsList.filterNot { it == tagId }).build()
