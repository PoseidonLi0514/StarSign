/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.tags

import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType

/** 保留用户配置的标签顺序；跳过失效 ID，且不合并重复关联。 */
fun resolveUserTags(
    tagDirectory: List<OtherUserTagType>,
    orderedTagIds: Iterable<Int>
): List<OtherUserTagType> = orderedTagIds.mapNotNull { tagId ->
    tagDirectory.firstOrNull { it.id == tagId }
}
