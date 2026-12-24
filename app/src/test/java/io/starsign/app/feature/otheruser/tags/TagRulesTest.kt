/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser.tags

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.starsign.app.datastore.OtherUserTagType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TagRulesTest {
    @Test
    fun resolvesEmptyDirectory() {
        assertEquals(emptyList<OtherUserTagType>(), resolveUserTags(emptyList(), listOf(1, 2)))
    }

    @Test
    fun resolvesEmptyAssignments() {
        val directory = listOf(tag(1, "课程"), tag(2, "考试"))

        assertEquals(emptyList<OtherUserTagType>(), resolveUserTags(directory, emptyList()))
    }

    @Test
    fun skipsUnknownIdsAndKeepsAssignmentOrder() {
        val course = tag(1, "课程")
        val exam = tag(2, "考试")

        assertEquals(
            listOf(exam, course, exam),
            resolveUserTags(listOf(course, exam), listOf(2, 99, 1, 2))
        )
    }

    @Test
    fun preservesRepeatedAssignmentsAndUsesFirstMatchingDirectoryEntry() {
        val firstCourseTag = tag(1, "课程")
        val duplicateCourseTag = tag(1, "另一个课程")
        val exam = tag(2, "考试")

        assertEquals(
            listOf(exam, firstCourseTag, firstCourseTag),
            resolveUserTags(listOf(firstCourseTag, duplicateCourseTag, exam), listOf(2, 1, 1))
        )
    }

    @Test
    fun pureWhiteTagColorDoesNotCollideWithUnspecifiedAndRemainsCompatibleWithLegacyNegativeArgb() {
        val whiteEncoded = encodeTagColor(Color.White)
        assertNotEquals(TAG_COLOR_UNSPECIFIED, whiteEncoded)
        assertEquals(0xFFFFFFFFL, whiteEncoded)
        assertEquals(Color.White, resolveTagColor(whiteEncoded, isDarkTheme = false))
        assertEquals(Color.White, resolveTagColor(whiteEncoded, isDarkTheme = true))

        assertEquals(TAG_COLOR_UNSPECIFIED, encodeTagColor(null))
        assertEquals(Color.DarkGray, resolveTagColor(TAG_COLOR_UNSPECIFIED, isDarkTheme = false))
        assertEquals(Color.LightGray, resolveTagColor(TAG_COLOR_UNSPECIFIED, isDarkTheme = true))

        // 兼容历史写入的有符号负数 ARGB 与新版无符号 32 位 ARGB
        val legacyRed = Color.Red.toArgb().toLong()
        assertEquals(Color.Red, resolveTagColor(legacyRed, isDarkTheme = false))
        val newBlue = encodeTagColor(Color.Blue)
        assertEquals(Color.Blue, resolveTagColor(newBlue, isDarkTheme = true))
    }

    private fun tag(id: Int, name: String): OtherUserTagType =
        OtherUserTagType.newBuilder().setId(id).setName(name).build()
}
