/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.tags.tagColor

/** 标签快捷筛选只渲染快照并上报事件，不直接修改父级的用户选择列表。 */
@Composable
internal fun OtherUserTagFilterBar(
    filters: List<TagFilter>,
    selections: List<Boolean>,
    selectedEmptyTags: Set<Int>,
    isAllSelected: Boolean,
    isEnabled: Boolean = true,
    onSelectAll: () -> Unit,
    onToggleTag: (TagFilter, Boolean) -> Unit,
    onAddTags: () -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy((-8).dp)
    ) {
        FilterChip(
            selected = isAllSelected,
            enabled = isEnabled,
            onClick = onSelectAll,
            label = { Text("全选") },
            leadingIcon = {
                Icon(
                    painterResource(R.drawable.ic_list_checks),
                    null,
                    tint = Color.Gray,
                    modifier = Modifier.size(16.dp)
                )
            },
            border = BorderStroke(1.5.dp, Color.Gray)
        )
        if (filters.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistChip(
                    enabled = isEnabled,
                    onClick = onAddTags,
                    label = { Text("点击跳转添加标签...") },
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_tag_plus_outline),
                            null,
                            modifier = Modifier.size(16.dp),
                            tint = Color.Gray
                        )
                    },
                    border = BorderStroke(1.5.dp, Color.Gray)
                )
            }
        } else {
            filters.forEach { filter ->
                key(filter.tag.id) {
                    val tag = filter.tag
                    val isSelected = filter.isSelected(selections, selectedEmptyTags)
                    FilterChip(
                        selected = isSelected,
                        enabled = isEnabled,
                        onClick = { onToggleTag(filter, !isSelected) },
                        label = { Text(tag.name) },
                        leadingIcon = {
                            Icon(
                                painterResource(R.drawable.ic_tag),
                                null,
                                tint = tagColor(tag.color),
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        border = BorderStroke(1.5.dp, Color.Gray)
                    )
                }
            }
        }
    }
}
