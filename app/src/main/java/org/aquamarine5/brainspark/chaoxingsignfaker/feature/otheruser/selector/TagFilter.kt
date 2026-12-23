/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector

import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType

/** 筛选项和成员始终来自同一份显示顺序，避免标签目录和选中状态按下标错配。 */
internal data class TagFilter(val tag: OtherUserTagType, val members: Set<Int>) {
    fun isSelected(selections: List<Boolean>, emptyTags: Set<Int>): Boolean =
        if (members.isEmpty()) tag.id in emptyTags else members.all { selections.getOrNull(it) == true }
}

internal fun tagFilters(tags: List<OtherUserTagType>, rowTagIds: List<List<Int>>): List<TagFilter> {
    val membership = mutableMapOf<Int, MutableSet<Int>>()
    rowTagIds.forEachIndexed { index, ids ->
        // 旧页面约定下标 0 为本人，不在标签成员中。
        ids.forEach { id -> membership.getOrPut(id) { mutableSetOf() }.add(index + 1) }
    }
    return tags.map { TagFilter(it, membership[it.id].orEmpty()) }
}
