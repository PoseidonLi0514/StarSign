/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.navigation

import android.net.Uri
import android.os.Bundle
import androidx.navigation.NavType
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity

private val courseListSerializer = ListSerializer(ChaoxingCourseEntity.serializer())

internal fun encodeCourseListJson(courses: List<ChaoxingCourseEntity>): String =
    Json.encodeToString(courseListSerializer, courses)

internal fun decodeCourseListJson(rawJson: String): List<ChaoxingCourseEntity> =
    Json.decodeFromString(courseListSerializer, rawJson)

/**
 * 课程列表路由参数 NavType，供 CourseDetailDestination 传递合并后的班级列表。
 */
object CourseEntityListNavType : NavType<List<ChaoxingCourseEntity>>(isNullableAllowed = false) {
    override fun get(bundle: Bundle, key: String): List<ChaoxingCourseEntity>? {
        val raw = bundle.getString(key) ?: return null
        return decodeCourseListJson(raw)
    }

    override fun parseValue(value: String): List<ChaoxingCourseEntity> =
        decodeCourseListJson(Uri.decode(value))

    override fun serializeAsValue(value: List<ChaoxingCourseEntity>): String =
        Uri.encode(encodeCourseListJson(value))

    override fun put(bundle: Bundle, key: String, value: List<ChaoxingCourseEntity>) {
        bundle.putString(key, encodeCourseListJson(value))
    }
}
