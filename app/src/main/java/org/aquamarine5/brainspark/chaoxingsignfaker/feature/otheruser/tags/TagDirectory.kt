/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.tags

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import sh.calvin.reorderable.ReorderableColumn

@Composable
internal fun TagDirectory(
    tags: List<OtherUserTagType>,
    users: List<TagMember>,
    enabled: Boolean,
    reorderResetVersion: Int = 0,
    onEdit: (Int) -> Unit,
    onDelete: (Int) -> Unit,
    onMove: (Int, Int) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val latestOnMove by rememberUpdatedState(onMove)
    // 异步保存失败或被拒时外部自增版本，强制重建 ReorderableListState 以归零视觉偏移。
    key(reorderResetVersion) {
        ReorderableColumn(list = tags, onMove = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }, onSettle = { from, to ->
            if (from != to) tags.getOrNull(from)?.let { latestOnMove(it.id, to) }
        }) { _, tagEntity, _ ->
            key(tagEntity.id) {
                ReorderableItem {
                    val interactionSource = remember { MutableInteractionSource() }
                    Card(
                        onClick = {},
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(0.dp, 4.dp),
                        shape = RoundedCornerShape(8.dp),
                        elevation = CardDefaults.cardElevation(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(3.dp)
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_tag_outline),
                                null,
                                tint = tagColor(tagEntity.color),
                                modifier = Modifier.padding(3.dp, 0.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tagEntity.name)
                                val members = users.filter { tagEntity.id in it.tagIds }
                                val usageText = buildAnnotatedString {
                                    if (members.isEmpty()) {
                                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append("未被使用") }
                                    } else append(members.joinToString { it.name })
                                }
                                Text(
                                    usageText,
                                    fontSize = 12.sp,
                                    lineHeight = 14.sp,
                                    color = if (isSystemInDarkTheme()) Color.Gray else Color.DarkGray
                                )
                            }
                            Row {
                                IconButton(enabled = enabled, onClick = {
                                    onEdit(tagEntity.id)
                                }) {
                                    Icon(
                                        painterResource(R.drawable.ic_user_round_cog),
                                        null
                                    )
                                }
                                IconButton(enabled = enabled, onClick = {
                                    onDelete(tagEntity.id)
                                }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_delete),
                                        contentDescription = "Delete",
                                        tint = Color(0xFFF1441D)
                                    )
                                }
                                IconButton(
                                    enabled = enabled,
                                    modifier = Modifier.draggableHandle(
                                        enabled = enabled,
                                        interactionSource = interactionSource,
                                        onDragStarted = {
                                            hapticFeedback.performHapticFeedback(
                                                HapticFeedbackType.GestureThresholdActivate
                                            )
                                        }, onDragStopped = {
                                            hapticFeedback.performHapticFeedback(
                                                HapticFeedbackType.GestureEnd
                                            )
                                        }
                                    ), onClick = {}) {
                                    Icon(
                                        painterResource(R.drawable.ic_drag_handle_rounded),
                                        "",
                                        tint = Color.Gray
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
