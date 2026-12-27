package io.starsign.app.feature.dorm

import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormSignStatsDto

internal data class DormLeaderboardEntry(
    val member: DormMemberDto,
    val rank: Int?,
    val stats: DormSignStatsDto?,
    val isSelf: Boolean,
    val isLocalFallback: Boolean = false
)

/**
 * 构建寝室代签排行榜条目：
 * 1. 已同步统计的成员排在未同步成员前面；
 * 2. 主排序依据为给别人代签次数（otherUserSign）降序；
 * 3. 代签次数相同时按总签到次数（totalSignCount）降序、入寝时间升序、memberId 升序稳定排序；
 * 4. 名次采用标准竞赛排名（同代签次数并列同一名次，未同步成员不参与排名）。
 */
internal fun buildDormLeaderboardEntries(
    members: List<DormMemberDto>,
    myMemberId: String,
    localSignStats: DormSignStatsDto?,
    isAccountMismatch: Boolean
): List<DormLeaderboardEntry> {
    data class ResolvedMember(
        val member: DormMemberDto,
        val stats: DormSignStatsDto?,
        val isSelf: Boolean,
        val isLocalFallback: Boolean
    )

    val resolved = members.map { member ->
        val isSelf = member.memberId == myMemberId
        val serverStats = member.signStats
        val effectiveStats = when {
            serverStats != null -> serverStats
            isSelf && !isAccountMismatch && localSignStats != null -> localSignStats
            else -> null
        }
        ResolvedMember(
            member = member,
            stats = effectiveStats,
            isSelf = isSelf,
            isLocalFallback = serverStats == null && effectiveStats != null
        )
    }.sortedWith(
        compareBy<ResolvedMember>(
            { it.stats == null },
            { -(it.stats?.otherUserSign ?: Int.MIN_VALUE) },
            { -(it.stats?.totalSignCount ?: Int.MIN_VALUE) },
            { it.member.joinedAtMs },
            { it.member.memberId }
        )
    )

    var rankedSeen = 0
    var lastOtherUserSign: Int? = null
    var lastRank = 0

    return resolved.map { item ->
        val stats = item.stats
        val rank = if (stats == null) {
            null
        } else {
            rankedSeen += 1
            if (lastOtherUserSign == null || stats.otherUserSign != lastOtherUserSign) {
                lastRank = rankedSeen
                lastOtherUserSign = stats.otherUserSign
            }
            lastRank
        }
        DormLeaderboardEntry(
            member = item.member,
            rank = rank,
            stats = stats,
            isSelf = item.isSelf,
            isLocalFallback = item.isLocalFallback
        )
    }
}
