package io.starsign.app.feature.dorm

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.components.SignStatSnapshot
import io.starsign.app.components.SignStatsExplanationDialog
import io.starsign.app.data.dorm.DormMeStateResponse
import io.starsign.app.ui.theme.Bronze
import io.starsign.app.ui.theme.BronzeDark
import io.starsign.app.ui.theme.FontGilroy
import io.starsign.app.ui.theme.Gold
import io.starsign.app.ui.theme.GoldDark
import io.starsign.app.ui.theme.Silver
import io.starsign.app.ui.theme.SilverDark

/**
 * 寝室代签排行榜卡片：
 * - 以“给别人代签次数（otherUserSign）”为主要排名依据；
 * - 默认仅展示 Top 3（若本人不在前三，额外附带一行“我的排名”），支持一键展开全部 / 收起，避免多成员寝室过度拉长页面；
 * - 每行默认紧凑展示排名、昵称、总签到与代签次数，点击已同步成员行可展开查看全部 6 种签到方式明细；
 * - 提供清晰的统计说明弹窗入口，帮助室友理解代签叠加规则与各图标含义。
 */
@Composable
internal fun DormSignLeaderboardCard(
    uiState: DormUiState,
    remoteState: DormMeStateResponse
) {
    val dormId = remoteState.dorm?.dormId.orEmpty()
    var isShowExplanation by remember { mutableStateOf(false) }
    var isListExpanded by remember(dormId) { mutableStateOf(false) }
    var expandedDetailMemberIds by remember(dormId) { mutableStateOf(emptySet<String>()) }

    val entries = remember(
        remoteState.members,
        uiState.myMemberId,
        uiState.localSignStats,
        uiState.isAccountMismatch
    ) {
        buildDormLeaderboardEntries(
            members = remoteState.members,
            myMemberId = uiState.myMemberId,
            localSignStats = uiState.localSignStats,
            isAccountMismatch = uiState.isAccountMismatch
        )
    }
    val displayModel = remember(entries, isListExpanded) {
        buildDormLeaderboardDisplayModel(
            entries = entries,
            isExpanded = isListExpanded
        )
    }
    val unclaimedCount = remember(remoteState.accounts) {
        remoteState.accounts.count { it.ownerMemberId == null }
    }
    val onToggleMemberDetail: (String) -> Unit = { memberId ->
        expandedDetailMemberIds = if (memberId in expandedDetailMemberIds) {
            expandedDetailMemberIds - memberId
        } else {
            expandedDetailMemberIds + memberId
        }
    }

    if (isShowExplanation) {
        SignStatsExplanationDialog(
            isDormLeaderboardContext = true,
            onDismiss = { isShowExplanation = false }
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chart_column),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "代签排行榜",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = { isShowExplanation = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_circle_help),
                        contentDescription = "统计说明",
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("说明", fontSize = 13.sp)
                }
            }

            Text(
                text = "按帮他人代签成功人次排行 · 点击成员展开签到明细",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(10.dp))

            if (entries.isEmpty()) {
                Text(
                    text = "暂无成员统计数据",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    displayModel.primaryEntries.forEach { entry ->
                        key(entry.member.memberId) {
                            DormLeaderboardRow(
                                entry = entry,
                                isDetailExpanded = entry.member.memberId in expandedDetailMemberIds,
                                onToggleDetail = { onToggleMemberDetail(entry.member.memberId) }
                            )
                        }
                    }

                    val pinnedSelf = displayModel.pinnedSelfEntry
                    if (pinnedSelf != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                            )
                            Text(
                                text = "我的排名",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                            )
                        }
                        key(pinnedSelf.member.memberId) {
                            DormLeaderboardRow(
                                entry = pinnedSelf,
                                isDetailExpanded = pinnedSelf.member.memberId in expandedDetailMemberIds,
                                onToggleDetail = { onToggleMemberDetail(pinnedSelf.member.memberId) }
                            )
                        }
                    }
                }

                if (displayModel.isCollapsible) {
                    Spacer(Modifier.height(4.dp))
                    val toggleArrowRotation by animateFloatAsState(
                        targetValue = if (isListExpanded) 180f else 0f,
                        label = "leaderboardListExpandArrow"
                    )
                    TextButton(
                        onClick = { isListExpanded = !isListExpanded },
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        Text(
                            text = if (isListExpanded) {
                                "收起排行"
                            } else {
                                "展开全部（共 ${displayModel.totalCount} 人）"
                            },
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_down),
                            contentDescription = if (isListExpanded) "收起排行" else "展开全部",
                            modifier = Modifier
                                .size(16.dp)
                                .rotate(toggleArrowRotation)
                        )
                    }
                }
            }

            if (unclaimedCount > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "另有 $unclaimedCount 位未加入寝室的托管室友，本人加入后将自动参与排行。",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DormLeaderboardRow(
    entry: DormLeaderboardEntry,
    isDetailExpanded: Boolean,
    onToggleDetail: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val stats = entry.stats
    val snapshot = remember(stats) {
        stats?.let {
            SignStatSnapshot(
                otherUserSign = it.otherUserSign,
                photoSign = it.photoSign,
                locationSign = it.locationSign,
                qrcodeSign = it.qrcodeSign,
                clickSign = it.clickSign,
                gestureSign = it.gestureSign,
                passwordSign = it.passwordSign
            )
        }
    }
    val isExpandable = snapshot != null
    val isChampion = entry.rank == 1 && (stats?.otherUserSign ?: 0) > 0
    val containerColor = when {
        isChampion -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        entry.isSelf -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val detailArrowRotation by animateFloatAsState(
        targetValue = if (isDetailExpanded) 180f else 0f,
        label = "leaderboardRowDetailArrow"
    )

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = isExpandable, onClick = onToggleDetail)
                .padding(horizontal = 11.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    RankBadge(
                        rank = entry.rank,
                        isZeroScore = (stats?.otherUserSign ?: 0) == 0,
                        isDark = isDark
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = entry.member.displayName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (entry.isSelf) {
                                LeaderboardTagBadge(text = "本人")
                            }
                            if (entry.isLocalFallback) {
                                LeaderboardTagBadge(text = "本机")
                            }
                        }
                        Text(
                            text = if (snapshot != null) {
                                "总签到 ${snapshot.totalSignCount} 次"
                            } else {
                                "更新并打开应用后自动同步"
                            },
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                if (stats != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (isChampion) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        ) {
                            val badgeContentColor = if (isChampion) {
                                MaterialTheme.colorScheme.onTertiary
                            } else {
                                MaterialTheme.colorScheme.onPrimary
                            }
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_users_round),
                                    contentDescription = "代签次数",
                                    modifier = Modifier.size(13.dp),
                                    tint = badgeContentColor
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "代签",
                                    fontSize = 11.sp,
                                    color = badgeContentColor.copy(alpha = 0.9f)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stats.otherUserSign.toString(),
                                    fontFamily = FontGilroy,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = badgeContentColor
                                )
                            }
                        }
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_down),
                            contentDescription = if (isDetailExpanded) "收起签到明细" else "展开签到明细",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(16.dp)
                                .rotate(detailArrowRotation)
                        )
                    }
                } else {
                    Text(
                        text = "未同步",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(
                visible = snapshot != null && isDetailExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                if (snapshot != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )
                        Text(
                            text = "各类签到明细（总计 ${snapshot.totalSignCount} 次，含自己与代签）",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            snapshot.toTypeItems().forEach { item ->
                                val isNonZero = item.count > 0
                                val contentColor = if (isNonZero) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isNonZero) {
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                                    } else {
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.48f)
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            painter = painterResource(item.iconRes),
                                            contentDescription = item.label,
                                            modifier = Modifier.size(12.dp),
                                            tint = contentColor
                                        )
                                        Spacer(Modifier.width(3.dp))
                                        Text(
                                            text = item.label,
                                            fontSize = 11.sp,
                                            color = contentColor
                                        )
                                        Spacer(Modifier.width(3.dp))
                                        Text(
                                            text = item.count.toString(),
                                            fontFamily = FontGilroy,
                                            fontWeight = if (isNonZero) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = 12.sp,
                                            color = contentColor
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
}

@Composable
private fun RankBadge(
    rank: Int?,
    isZeroScore: Boolean,
    isDark: Boolean
) {
    val bgColor: Color
    val textColor: Color
    when {
        rank == null -> {
            bgColor = MaterialTheme.colorScheme.surfaceVariant
            textColor = MaterialTheme.colorScheme.onSurfaceVariant
        }

        rank == 1 && !isZeroScore -> {
            bgColor = if (isDark) GoldDark else Gold
            textColor = Color(0xFF2B1D00)
        }

        rank == 2 && !isZeroScore -> {
            bgColor = if (isDark) SilverDark else Silver
            textColor = if (isDark) Color(0xFF1F1F1F) else Color.White
        }

        rank == 3 && !isZeroScore -> {
            bgColor = if (isDark) BronzeDark else Bronze
            textColor = if (isDark) Color(0xFF2B1700) else Color.White
        }

        else -> {
            bgColor = MaterialTheme.colorScheme.secondaryContainer
            textColor = MaterialTheme.colorScheme.onSecondaryContainer
        }
    }

    Surface(
        shape = CircleShape,
        color = bgColor,
        modifier = Modifier.size(26.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = rank?.toString() ?: "—",
                fontFamily = FontGilroy,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = textColor
            )
        }
    }
}

@Composable
private fun LeaderboardTagBadge(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}
