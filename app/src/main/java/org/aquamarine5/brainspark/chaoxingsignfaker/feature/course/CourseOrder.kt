/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.course

import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity

/**
 * 课程列表页面展示用的合并课程组（将同名同 courseId 的多个班级折叠为一张卡片）。
 */
data class CourseGroupItem(
    val courses: List<ChaoxingCourseEntity>,
    val isPreferred: Boolean
) {
    val primary: ChaoxingCourseEntity
        get() = courses.first()

    val key: String
        get() = "${primary.courseId}_${primary.courseName}"

    val mergedCount: Int
        get() = courses.size

    val classIds: List<Int>
        get() = courses.map { it.classId }

    val classIdSet: Set<Int>
        get() = classIds.toSet()
}

/**
 * 课程星标排序、搜索过滤与分组的纯 Kotlin 规则，不依赖 Android 或 Compose 运行时。
 */
object CourseOrder {
    private const val SORT_TOP = 100
    private const val SORT_STAR = 10
    private const val SORT_UNFAVOURED = 5
    private const val SORT_COMMON = 0

    /**
     * 初次加载或刷新时：星标课程排在前，普通课程排在后，同优先级保持接口返回的相对顺序。
     */
    fun orderInitialCourses(
        courses: List<ChaoxingCourseEntity>,
        preferredClassIds: Set<Int>
    ): List<ChaoxingCourseEntity> {
        if (courses.isEmpty() || preferredClassIds.isEmpty()) return courses
        val preferred = courses.filter { it.classId in preferredClassIds }
        val common = courses.filterNot { it.classId in preferredClassIds }
        return preferred + common
    }

    /**
     * 星标置顶：刚星标的目标组排至首位，其余已星标紧随其后，普通课程在最后；同优先级保序。
     */
    fun pinPreferredGroup(
        courses: List<ChaoxingCourseEntity>,
        targetClassIds: Set<Int>,
        preferredClassIds: Set<Int>
    ): List<ChaoxingCourseEntity> {
        val updatedPreferred = preferredClassIds + targetClassIds
        return courses.sortedByDescending { course ->
            when {
                course.classId in targetClassIds -> SORT_TOP
                course.classId in updatedPreferred -> SORT_STAR
                else -> SORT_COMMON
            }
        }
    }

    /**
     * 取消星标：仍保留星标的课程在前，刚取消星标的目标组落在星标区下方首位，其余普通课程在后；同优先级保序。
     */
    fun unstarGroup(
        courses: List<ChaoxingCourseEntity>,
        targetClassIds: Set<Int>,
        remainingPreferredClassIds: Set<Int>
    ): List<ChaoxingCourseEntity> {
        val remaining = remainingPreferredClassIds - targetClassIds
        return courses.sortedByDescending { course ->
            when {
                course.classId in targetClassIds -> SORT_UNFAVOURED
                course.classId in remaining -> SORT_STAR
                else -> SORT_COMMON
            }
        }
    }

    /**
     * 按搜索关键词过滤并按 (courseName, courseId) 合并分组，同时派生各组的只读星标状态。
     */
    fun filterAndGroupCourses(
        courses: List<ChaoxingCourseEntity>,
        preferredClassIds: Set<Int>,
        query: String
    ): List<CourseGroupItem> {
        val filtered = if (query.isBlank()) {
            courses
        } else {
            courses.filter { course ->
                course.courseName.contains(query, ignoreCase = true) ||
                    course.teacherName?.contains(query, ignoreCase = true) == true ||
                    course.schools?.contains(query, ignoreCase = true) == true
            }
        }
        return filtered
            .groupBy { it.courseName to it.courseId }
            .values
            .map { group ->
                CourseGroupItem(
                    courses = group,
                    isPreferred = group.any { it.classId in preferredClassIds }
                )
            }
    }
}
