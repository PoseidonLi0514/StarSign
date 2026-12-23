/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.course

import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class CourseListSaverTest {
    @Test
    fun roundTripsCourseListSavedStateWithPreferredClassIdsAndNullableFields() {
        val original = CourseListSavedState(
            cacheKey = "13800000000:1234",
            preferredClassIds = setOf(10, 20),
            courses = listOf(
                ChaoxingCourseEntity(
                    courseName = "编译原理",
                    teacherName = "王老师",
                    courseId = 1001L,
                    classId = 10,
                    className = "一班",
                    imageUrl = "https://example.com/a.jpg",
                    schools = "软件学院",
                    isCloneSession = false
                ),
                ChaoxingCourseEntity(
                    courseName = "无教师课程",
                    teacherName = null,
                    courseId = 1002L,
                    classId = 20,
                    className = "二班",
                    imageUrl = "",
                    schools = null,
                    isCloneSession = true
                )
            )
        )

        val encoded = encodeCourseListSavedState(original)
        val restored = decodeCourseListSavedState(encoded)

        assertEquals(original, restored)
    }

    @Test
    fun recoversGracefullyFromTruncatedSavedList() {
        assertEquals(CourseListSavedState(), decodeCourseListSavedState(emptyList()))
    }
}
