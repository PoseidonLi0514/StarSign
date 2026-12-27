package io.starsign.app.feature.dorm

import io.starsign.app.components.SignStatSnapshot
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormSignStatsDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DormLeaderboardLogicTest {

    @Test
    fun `ranks members primarily by otherUserSign desc with tie-breaking and competition ranks`() {
        val members = listOf(
            DormMemberDto(
                memberId = "m_unsynced",
                displayName = "未同步室友",
                joinedAtMs = 1L,
                signStats = null
            ),
            DormMemberDto(
                memberId = "m_third",
                displayName = "老三",
                joinedAtMs = 2L,
                signStats = DormSignStatsDto(otherUserSign = 5, locationSign = 20)
            ),
            DormMemberDto(
                memberId = "m_tie_less_total",
                displayName = "并列少总签",
                joinedAtMs = 3L,
                signStats = DormSignStatsDto(otherUserSign = 10, locationSign = 10, qrcodeSign = 2)
            ),
            DormMemberDto(
                memberId = "m_tie_more_total",
                displayName = "并列多总签",
                joinedAtMs = 4L,
                signStats = DormSignStatsDto(otherUserSign = 10, locationSign = 12, qrcodeSign = 5, photoSign = 3)
            )
        )

        val entries = buildDormLeaderboardEntries(
            members = members,
            myMemberId = "m_third",
            localSignStats = null,
            isAccountMismatch = false
        )

        assertEquals(
            listOf("m_tie_more_total", "m_tie_less_total", "m_third", "m_unsynced"),
            entries.map { it.member.memberId }
        )
        assertEquals(listOf(1, 1, 3, null), entries.map { it.rank })
        assertFalse(entries[0].isSelf)
        assertTrue(entries[2].isSelf)
        assertNull(entries[3].stats)
    }

    @Test
    fun `uses localSignStats fallback for self only when server stats missing and account matches`() {
        val selfMember = DormMemberDto(
            memberId = "m_self",
            role = DormRules.ROLE_OWNER,
            displayName = "本人",
            joinedAtMs = 10L,
            signStats = null
        )
        val localStats = DormSignStatsDto(
            otherUserSign = 7,
            locationSign = 8,
            qrcodeSign = 3
        )

        val normalEntries = buildDormLeaderboardEntries(
            members = listOf(selfMember),
            myMemberId = "m_self",
            localSignStats = localStats,
            isAccountMismatch = false
        )
        assertEquals(1, normalEntries.single().rank)
        assertEquals(7, normalEntries.single().stats?.otherUserSign)
        assertTrue(normalEntries.single().isLocalFallback)

        val mismatchEntries = buildDormLeaderboardEntries(
            members = listOf(selfMember),
            myMemberId = "m_self",
            localSignStats = localStats,
            isAccountMismatch = true
        )
        assertNull(mismatchEntries.single().rank)
        assertNull(mismatchEntries.single().stats)
        assertFalse(mismatchEntries.single().isLocalFallback)
    }

    @Test
    fun `SignStatSnapshot computes totalSignCount from 6 sign types excluding overlapping otherUserSign`() {
        val snapshot = SignStatSnapshot(
            otherUserSign = 9,
            photoSign = 2,
            locationSign = 6,
            qrcodeSign = 4,
            clickSign = 3,
            gestureSign = 1,
            passwordSign = 5
        )
        assertEquals(21, snapshot.totalSignCount)
        assertEquals(
            listOf("位置", "二维码", "拍照", "点击", "手势", "签到码"),
            snapshot.toTypeItems().map { it.label }
        )
        assertEquals(listOf(6, 4, 2, 3, 1, 5), snapshot.toTypeItems().map { it.count })
    }
}
