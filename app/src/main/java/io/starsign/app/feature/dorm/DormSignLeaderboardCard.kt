package io.starsign.app.feature.dorm

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
 * - 同时展示每位成员的总签到次数及全部 6 种签到方式明细（带中文名称与图标）；
 * - 提供清晰的统计说明弹窗入口，帮助室友理解代签叠加规则与各图标含义。
 */
@Composable
internal fun DormSignLeaderboardCard(
    uiState: DormUiState,
    remoteState: DormMeStateResponse
) {
    var isShowExplanation by remember { mutableStateOf(false) }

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
    val unclaimedCount = remember(remoteState.accounts) {
        remoteState.accounts.count { it.ownerMemberId == null }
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
                text = "按帮他人代签成功人次排行 · 同步展示总计与各类签到明细",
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    entries.forEach { entry ->
                        key(entry.member.memberId) {
                            DormLeaderboardRow(entry = entry)
                        }
                    }
                }
            }

            if (unclaimedCount > 0) {
                Spacer(Modifier.height(8.dp))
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
private fun DormLeaderboardRow(entry: DormLeaderboardEntry) {
    val isDark = isSystemInDarkTheme()
    val stats = entry.stats
    val isChampion = entry.rank == 1 && (stats?.otherUserSign ?: 0) > 0
    val containerColor = when {
        isChampion -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        entry.isSelf -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.weight(1f)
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
                }

                Spacer(Modifier.width(8.dp))

                if (stats != null) {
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
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
                } else {
                    Text(
                        text = "未同步",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (stats != null) {
                val snapshot = SignStatSnapshot(
                    otherUserSign = stats.otherUserSign,
                    photoSign = stats.photoSign,
                    locationSign = stats.locationSign,
                    qrcodeSign = stats.qrcodeSign,
                    clickSign = stats.clickSign,
                    gestureSign = stats.gestureSign,
                    passwordSign = stats.passwordSign
                )
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "总签到 ${snapshot.totalSignCount} 次（含自己与代签）",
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
            } else {
                Text(
                    text = "该室友更新并打开应用后将自动同步签到统计",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
