/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.starsign.app.R
import io.starsign.app.data.dorm.DormCrypto
import io.starsign.app.feature.otheruser.tags.tagColor
import io.starsign.app.ui.theme.LocalHasCustomBackground
import io.starsign.app.ui.theme.Orange
import sh.calvin.reorderable.ReorderableColumn

@Composable
internal fun OtherUserList(
    rows: List<OtherUserRow>,
    isDeviceBadgeHidden: Boolean,
    isReorderEnabled: Boolean,
    reorderResetVersion: Int,
    autoScroll: DragAutoScroll,
    onMove: (String, String) -> Unit,
    onSettings: (String) -> Unit,
    onRepair: (String) -> Unit,
    onOpen: (String) -> Unit,
    tips: @Composable () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val hasCustomBackground = LocalHasCustomBackground.current
    val latestOnMove by rememberUpdatedState(onMove)
    val latestAutoScroll by rememberUpdatedState(autoScroll)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp, 5.dp, 8.dp, 8.dp)
            .background(
                color = if (hasCustomBackground) {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)
                } else {
                    Color.Transparent
                },
                shape = RoundedCornerShape(8.dp)
            )
            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(8.dp)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            modifier = Modifier.fillMaxWidth().zIndex(2f),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Text(
                "已添加的用户", fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(8.dp).fillMaxWidth(), textAlign = TextAlign.Center
            )
        }
        if (rows.isEmpty()) {
            Text("暂无其他用户", Modifier.padding(vertical = 8.dp), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            return@Column
        }
        Spacer(Modifier.height(4.dp))
        tips()
        // 异步落盘失败或保存期间重入时自增版本，强制重置 ReorderableListState 偏移。
        key(reorderResetVersion) {
            ReorderableColumn(
                list = rows,
                onMove = { haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) },
                onSettle = { from, to ->
                    latestAutoScroll.stop()
                    if (from != to && from in rows.indices && to in rows.indices) {
                        latestOnMove(rows[from].id, rows[to].id)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { _, user, _ ->
                key(user.id) {
                    ReorderableItem {
                        val source = remember { MutableInteractionSource() }
                        Card(
                            onClick = {},
                            interactionSource = source,
                            modifier = Modifier.fillMaxWidth().padding(8.dp, 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            elevation = CardDefaults.cardElevation(4.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(17.dp, 2.dp, 6.dp, 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                                    UserLabel(user, isDeviceBadgeHidden)
                                }
                                IconButton(
                                    modifier = Modifier.width(40.dp),
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                        if (user.isObsoleteSession) onRepair(user.id) else onOpen(user.id)
                                    }
                                ) {
                                    if (user.isObsoleteSession) {
                                        Icon(painterResource(R.drawable.ic_triangle_alert), "修复", Modifier.size(24.dp), Orange)
                                    } else {
                                        Icon(painterResource(R.drawable.ic_user_left_arrow), "打开")
                                    }
                                }
                                IconButton(modifier = Modifier.width(40.dp), onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    onSettings(user.id)
                                }) { Icon(painterResource(R.drawable.ic_user_round_pen), "设置用户") }
                                var handleY by remember { mutableFloatStateOf(0f) }
                                val detector = remember(autoScroll) { autoScroll.detector { handleY } }
                                IconButton(
                                    enabled = isReorderEnabled,
                                    modifier = Modifier.width(40.dp)
                                        .onGloballyPositioned { handleY = it.positionInRoot().y }
                                        .draggableHandle(
                                            enabled = isReorderEnabled,
                                            interactionSource = source,
                                            onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) },
                                            onDragStopped = {
                                                latestAutoScroll.stop()
                                                haptic.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                            },
                                            dragGestureDetector = detector
                                        ),
                                    onClick = {}
                                ) { Icon(painterResource(R.drawable.ic_drag_handle_rounded), "拖拽排序", tint = Color.Gray) }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun UserLabel(user: OtherUserRow, isDeviceBadgeHidden: Boolean) {
    val badge = if (isDeviceBadgeHidden) null else DeviceBadge.forDisplay(
        user.isDeviceCodeDuplicatedSignBefore, user.isNotRandomizedDeviceCode, user.isEnhancedDeviceInformation
    )
    val secondary = if (isSystemInDarkTheme()) Color.Gray else Color.DarkGray
    val displayId = if (user.isFromDorm) DormCrypto.maskPhoneNumber(user.id) else user.id
    val primaryColor = MaterialTheme.colorScheme.primary
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = if (user.isObsoleteSession) Color(0xFFFCC307) else Color.Unspecified)) {
                append(user.name)
            }
            withStyle(SpanStyle(color = secondary, fontSize = 12.sp)) { append(" ($displayId)") }
            if (user.isFromDorm) {
                withStyle(SpanStyle(color = primaryColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)) {
                    append(" [寝室]")
                }
            }
            if (badge != null) appendInlineContent("deviceCodeStatus", "[设备码标识]")
        },
        inlineContent = if (badge == null) emptyMap() else mapOf(
            "deviceCodeStatus" to InlineTextContent(Placeholder(14.sp, 14.sp, PlaceholderVerticalAlign.Center)) {
                Icon(painterResource(badge.icon), badge.description, Modifier.padding(start = 2.dp).size(14.dp), badge.tint)
            }
        ),
        fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.fillMaxWidth()
    )
    if (user.tags.isNotEmpty()) {
        val colors = user.tags.map { tagColor(it.color) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
            Icon(painterResource(R.drawable.ic_tag), null)
            Spacer(Modifier.width(4.dp))
            Text(
                buildAnnotatedString {
                    user.tags.forEachIndexed { index, tag ->
                        if (index != 0) append(", ")
                        withStyle(SpanStyle(color = colors[index])) { append(tag.name) }
                    }
                },
                fontSize = 10.sp, lineHeight = 12.sp, modifier = Modifier.padding(vertical = 1.dp)
            )
        }
    }
}
