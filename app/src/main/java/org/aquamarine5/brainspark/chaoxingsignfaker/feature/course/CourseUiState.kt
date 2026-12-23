/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.course

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingGroupSignActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.RecommendActivityEntity

/**
 * 课程列表页面的只读展示状态。
 */
data class CourseListUiState(
    val courses: List<ChaoxingCourseEntity> = emptyList(),
    val preferredClassIds: Set<Int> = emptySet(),
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val loadFailure: Throwable? = null,
    val lessonSignActivities: List<RecommendActivityEntity> = emptyList(),
    val imSignReminders: List<ChaoxingGroupSignActivityEntity> = emptyList(),
    val isCaptchaAutoResolveTipVisible: Boolean = false
)

/**
 * 供 rememberSaveable 跨配置变更和返回栈恢复使用的课程缓存快照。
 */
data class CourseListSavedState(
    val cacheKey: String = "",
    val courses: List<ChaoxingCourseEntity> = emptyList(),
    val preferredClassIds: Set<Int> = emptySet()
)

internal fun encodeCourseListSavedState(state: CourseListSavedState): List<Any?> = listOf(
    state.cacheKey,
    state.preferredClassIds.toList(),
    state.courses.map { course ->
        listOf(
            course.courseName,
            course.teacherName,
            course.courseId,
            course.classId,
            course.className,
            course.imageUrl,
            course.schools,
            course.isCloneSession
        )
    }
)

@Suppress("UNCHECKED_CAST")
internal fun decodeCourseListSavedState(raw: List<Any?>): CourseListSavedState {
    if (raw.size < 3) return CourseListSavedState()
    val cacheKey = raw[0] as? String ?: ""
    val preferredClassIds = (raw[1] as? List<*>)
        ?.filterIsInstance<Int>()
        ?.toSet()
        .orEmpty()
    val courses = (raw[2] as? List<*>)
        ?.mapNotNull { entry ->
            val fields = entry as? List<*> ?: return@mapNotNull null
            if (fields.size < 8) return@mapNotNull null
            ChaoxingCourseEntity(
                courseName = fields[0] as String,
                teacherName = fields[1] as String?,
                courseId = fields[2] as Long,
                classId = fields[3] as Int,
                className = fields[4] as String,
                imageUrl = fields[5] as String,
                schools = fields[6] as String?,
                isCloneSession = fields[7] as Boolean
            )
        }
        .orEmpty()
    return CourseListSavedState(
        cacheKey = cacheKey,
        courses = courses,
        preferredClassIds = preferredClassIds
    )
}

/**
 * 课程列表页面状态保存器，从 ChaoxingCourseEntity 迁至课程展示层，避免数据实体耦合 Compose Saveable。
 */
val CourseListSavedStateSaver: Saver<CourseListSavedState, Any> = listSaver(
    save = { encodeCourseListSavedState(it) },
    restore = { decodeCourseListSavedState(it) }
)
