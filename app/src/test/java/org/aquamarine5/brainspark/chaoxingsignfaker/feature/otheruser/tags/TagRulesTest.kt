/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.tags

import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import org.junit.Assert.assertEquals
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

    private fun tag(id: Int, name: String): OtherUserTagType =
        OtherUserTagType.newBuilder().setId(id).setName(name).build()
}
