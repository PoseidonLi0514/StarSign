/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.entity

import kotlinx.serialization.Serializable

/**
 * 纯不可变课程数据实体：仅承载业务与序列化字段，不再混入 Compose 可变状态、Saver 或 NavType。
 */
@Serializable
data class ChaoxingCourseEntity(
    val courseName: String,
    val teacherName: String?,
    val courseId: Long,
    val classId: Int,
    val className: String,
    val imageUrl: String,
    val schools: String?,
    val isCloneSession: Boolean = false
)
