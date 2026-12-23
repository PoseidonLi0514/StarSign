/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.course

import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseOrderTest {
    private fun course(
        classId: Int,
        courseId: Long = classId.toLong(),
        name: String = "课程$classId",
        teacher: String? = "教师$classId",
        school: String? = "学院$classId"
    ) = ChaoxingCourseEntity(
        courseName = name,
        teacherName = teacher,
        courseId = courseId,
        classId = classId,
        className = name,
        imageUrl = "https://example.com/$classId.png",
        schools = school,
        isCloneSession = false
    )

    @Test
    fun initialOrderPlacesSinglePreferredCourseFirstAndPreservesRelativeOrder() {
        val a = course(1, name = "A")
        val b = course(2, name = "B")
        val c = course(3, name = "C")

        val ordered = CourseOrder.orderInitialCourses(listOf(a, b, c), preferredClassIds = setOf(2))

        assertEquals(listOf(2, 1, 3), ordered.map { it.classId })
    }

    @Test
    fun initialOrderKeepsSamePriorityRelativeOrderAcrossMultiplePreferredAndCommonCourses() {
        val list = listOf(
            course(1, name = "A"),
            course(2, name = "B"),
            course(3, name = "C"),
            course(4, name = "D"),
            course(5, name = "E")
        )

        val ordered = CourseOrder.orderInitialCourses(list, preferredClassIds = setOf(4, 2))

        assertEquals(listOf(2, 4, 1, 3, 5), ordered.map { it.classId })
    }

    @Test
    fun pinPreferredGroupMovesTargetToTopAheadOfExistingPreferredCourses() {
        val initial = listOf(
            course(2, name = "B"),
            course(4, name = "D"),
            course(1, name = "A"),
            course(3, name = "C"),
            course(5, name = "E")
        )

        val pinned = CourseOrder.pinPreferredGroup(
            courses = initial,
            targetClassIds = setOf(3),
            preferredClassIds = setOf(2, 4)
        )

        assertEquals(listOf(3, 2, 4, 1, 5), pinned.map { it.classId })
    }

    @Test
    fun pinPreferredGroupKeepsMergedClassesTogetherAndInOrder() {
        val initial = listOf(
            course(10, courseId = 100L, name = "已星标"),
            course(20, courseId = 200L, name = "高等数学"),
            course(30, courseId = 300L, name = "大学物理"),
            course(21, courseId = 200L, name = "高等数学")
        )

        val pinned = CourseOrder.pinPreferredGroup(
            courses = initial,
            targetClassIds = setOf(20, 21),
            preferredClassIds = setOf(10)
        )

        assertEquals(listOf(20, 21, 10, 30), pinned.map { it.classId })
    }

    @Test
    fun unstarGroupPlacesUnstarredAfterRemainingPreferredAndBeforeOtherCommonCourses() {
        val current = listOf(
            course(3, name = "C"),
            course(2, name = "B"),
            course(4, name = "D"),
            course(1, name = "A"),
            course(5, name = "E")
        )

        val afterUnstar = CourseOrder.unstarGroup(
            courses = current,
            targetClassIds = setOf(3),
            remainingPreferredClassIds = setOf(2, 4)
        )

        // 其余星标(2, 4)仍在最前，刚取消星标的(3)位于其后，普通课程(1, 5)保持原相对顺序。
        assertEquals(listOf(2, 4, 3, 1, 5), afterUnstar.map { it.classId })
    }

    @Test
    fun filterAndGroupCoursesMergesSameNameAndCourseIdAndDerivesPreferredState() {
        val courses = listOf(
            course(11, courseId = 100L, name = "数据结构", teacher = "张老师", school = "计算机学院"),
            course(22, courseId = 200L, name = "操作系统", teacher = "李老师", school = "软件学院"),
            course(12, courseId = 100L, name = "数据结构", teacher = "张老师", school = "计算机学院")
        )

        val allGroups = CourseOrder.filterAndGroupCourses(
            courses = courses,
            preferredClassIds = setOf(12),
            query = "   "
        )
        assertEquals(2, allGroups.size)
        assertEquals(listOf(11, 12), allGroups[0].classIds)
        assertEquals(2, allGroups[0].mergedCount)
        assertTrue(allGroups[0].isPreferred)
        assertEquals(listOf(22), allGroups[1].classIds)
        assertFalse(allGroups[1].isPreferred)

        val byTeacher = CourseOrder.filterAndGroupCourses(
            courses = courses,
            preferredClassIds = setOf(12),
            query = "李老师"
        )
        assertEquals(1, byTeacher.size)
        assertEquals(200L, byTeacher[0].primary.courseId)

        val bySchoolIgnoreCase = CourseOrder.filterAndGroupCourses(
            courses = listOf(course(33, courseId = 300L, name = "English", school = "Xidian")),
            preferredClassIds = emptySet(),
            query = "XIDIAN"
        )
        assertEquals(1, bySchoolIgnoreCase.size)
    }
}
