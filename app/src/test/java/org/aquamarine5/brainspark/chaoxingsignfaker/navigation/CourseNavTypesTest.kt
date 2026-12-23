/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.navigation

import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class CourseNavTypesTest {
    @Test
    fun roundTripsCourseListJsonWithSpecialCharactersAndNullableFields() {
        val courses = listOf(
            ChaoxingCourseEntity(
                courseName = "数据结构 & 算法 / 2026",
                teacherName = "张老师",
                courseId = 240123456L,
                classId = 98765,
                className = "2401班",
                imageUrl = "https://p.ananas.chaoxing.com/star3/270_160c/demo.jpg?a=1&b=2",
                schools = "计算机科学与技术学院",
                isCloneSession = false
            ),
            ChaoxingCourseEntity(
                courseName = "克隆会话课程",
                teacherName = null,
                courseId = 240123457L,
                classId = 98766,
                className = "克隆班",
                imageUrl = "",
                schools = null,
                isCloneSession = true
            )
        )

        val encoded = encodeCourseListJson(courses)
        val decoded = decodeCourseListJson(encoded)

        assertEquals(courses, decoded)
    }

    @Test
    fun roundTripsEmptyCourseList() {
        val encoded = encodeCourseListJson(emptyList())
        assertEquals(emptyList<ChaoxingCourseEntity>(), decodeCourseListJson(encoded))
    }
}
