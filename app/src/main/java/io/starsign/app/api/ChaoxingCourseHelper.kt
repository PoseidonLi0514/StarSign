/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.api

import android.content.Context
import com.alibaba.fastjson2.JSONArray
import com.alibaba.fastjson2.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import io.starsign.app.entity.ChaoxingCourseEntity
import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.logging.DiagnosticLogger
import io.starsign.app.utilities.ChaoxingParseDataException
import io.starsign.app.utilities.OnlyAppDevelopedMode
import io.starsign.app.utilities.checkResponseThrowException
import io.starsign.app.utilities.logUnexpectedError

/**
 * 课程列表拉取结果：将“需要重新登录”与错误提示交由 UI 层呈现和导航，避免 api 层弹出 Toast 或驱动路由。
 */
sealed interface CourseListFetchResult {
    data class Success(val courses: List<ChaoxingCourseEntity>) : CourseListFetchResult
    data class SessionExpired(
        val message: String,
        val isLongNotice: Boolean = false
    ) : CourseListFetchResult
}

object ChaoxingCourseHelper {
    private val URL_COURSE_LIST =
        "https://mooc1-api.chaoxing.com/mycourse/backclazzdata?view=json&rss=1".toHttpUrl()

    private val URL_COURSE_QUERY_NAME =
        "https://mooc1-api.chaoxing.com/gas/clazz?fields=name&view=json".toHttpUrl()

    private val URL_CLASS_METADATA =
        "https://mooc1-api.chaoxing.com/gas/clazz?fields=id,name,courseid,chatid&view=json".toHttpUrl()

    private val URL_SQUARE_COURSE_INFO =
        "https://mooc1-api.chaoxing.com/course/phone/square-course-info?clazzNameFlag=true".toHttpUrl()

    data class ClassClazzMetadata(
        val classId: Int,
        val courseId: Long?,
        val chatId: Long?,
        val name: String?
    )

    internal fun parseClassMetadataResponse(
        responseBody: String,
        expectedClassId: Int
    ): ClassClazzMetadata? {
        val root = runCatching { JSONObject.parseObject(responseBody) }.getOrNull() ?: return null
        val item = runCatching { root.getJSONArray("data")?.getJSONObject(0) }.getOrNull()
            ?: return null
        val returnedId = runCatching { item.getInteger("id") }.getOrNull()
        if (returnedId != null && returnedId > 0 && returnedId != expectedClassId) return null
        val courseId = (runCatching { item.getLong("courseid") }.getOrNull()
            ?: runCatching { item.getLong("courseId") }.getOrNull()
            ?: item.getString("courseid")?.trim()?.toLongOrNull())
            ?.takeIf { it > 0L }
        val chatId = (item.getString("chatid")?.trim()?.toLongOrNull()
            ?: runCatching { item.getLong("chatid") }.getOrNull()
            ?: item.getString("chatId")?.trim()?.toLongOrNull())
            ?.takeIf { it > 0L }
        val name = item.getString("name")?.takeUnless { it.isBlank() }
        if (courseId == null && chatId == null && name == null) return null
        return ClassClazzMetadata(
            classId = expectedClassId,
            courseId = courseId,
            chatId = chatId,
            name = name
        )
    }

    /**
     * 按 classId 反查班级元数据（含 courseid / chatid）：仅需超星 Cookie，且对普通课程、自定义班级及非本班扫码账号均可用。
     */
    suspend fun queryClassMetadata(
        client: ChaoxingHttpRequester,
        classId: Int
    ): ClassClazzMetadata? = withContext(Dispatchers.IO) {
        if (classId <= 0) return@withContext null
        val startMs = System.currentTimeMillis()
        runCatching {
            client.newCall(
                Request.Builder().get().url(
                    URL_CLASS_METADATA.newBuilder()
                        .addQueryParameter("id", classId.toString())
                        .build()
                ).build()
            ).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    DiagnosticLogger.logFetch(
                        subCategory = "fetch.class_metadata",
                        message = "gas/clazz 反查失败: code=${response.code}",
                        level = DiagnosticLevel.WARN,
                        fields = mapOf(
                            "classId" to classId,
                            "httpCode" to response.code,
                            "costMs" to (System.currentTimeMillis() - startMs)
                        )
                    )
                    return@use null
                }
                val metadata = parseClassMetadataResponse(body, classId)
                DiagnosticLogger.logFetch(
                    subCategory = "fetch.class_metadata",
                    message = "gas/clazz 反查完成 (classId=$classId, courseId=${metadata?.courseId})",
                    fields = mapOf(
                        "classId" to classId,
                        "courseId" to (metadata?.courseId ?: 0L),
                        "chatId" to (metadata?.chatId ?: 0L),
                        "costMs" to (System.currentTimeMillis() - startMs)
                    )
                )
                metadata
            }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
            DiagnosticLogger.logFetch(
                subCategory = "fetch.class_metadata",
                message = "gas/clazz 反查异常: ${throwable.message}",
                level = DiagnosticLevel.WARN,
                fields = mapOf(
                    "classId" to classId,
                    "costMs" to (System.currentTimeMillis() - startMs)
                )
            )
        }.getOrNull()
    }

    internal fun parseSquareCourseMembershipResult(
        responseBody: String,
        expectedClassId: Int
    ): Boolean? {
        val jsonResult = runCatching { JSONObject.parseObject(responseBody) }.getOrNull()
            ?: return null
        return when (jsonResult.getInteger("result")) {
            1 -> {
                val data = jsonResult.getJSONObject("data") ?: return null
                val returnedClassId = data.getInteger("classId") ?: data.getInteger("clazzId")
                returnedClassId == null || returnedClassId == expectedClassId
            }

            0 -> {
                val message = jsonResult.getString("msg").orEmpty()
                // 参数缺失或未登录时无法确定是否在班，返回 null 避免误拦截
                if (message.contains("课程为空") || message.contains("登录")) {
                    null
                } else {
                    false
                }
            }

            else -> null
        }
    }

    /**
     * 只读成员资格校验：用于覆盖不在 backclazzdata 中的自定义班级（groupType=104）。
     * 仅依赖当前账号的超星 Cookie，无写入副作用。
     */
    suspend fun checkSquareCourseMembership(
        client: ChaoxingHttpRequester,
        courseId: Long,
        classId: Int
    ): Boolean? = withContext(Dispatchers.IO) {
        if (courseId <= 0L || classId <= 0) return@withContext null
        val startMs = System.currentTimeMillis()
        runCatching {
            client.newCall(
                Request.Builder().get().url(
                    URL_SQUARE_COURSE_INFO.newBuilder()
                        .addQueryParameter("courseId", courseId.toString())
                        .addQueryParameter("classId", classId.toString())
                        .build()
                ).build()
            ).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    DiagnosticLogger.logFetch(
                        subCategory = "fetch.custom_class_check",
                        message = "square-course-info 校验 HTTP 失败: code=${response.code}",
                        level = DiagnosticLevel.WARN,
                        fields = mapOf(
                            "courseId" to courseId,
                            "classId" to classId,
                            "httpCode" to response.code,
                            "costMs" to (System.currentTimeMillis() - startMs)
                        )
                    )
                    return@use null
                }
                val isMember = parseSquareCourseMembershipResult(body, classId)
                DiagnosticLogger.logFetch(
                    subCategory = "fetch.custom_class_check",
                    message = "square-course-info 校验完成 -> $isMember (courseId=$courseId, classId=$classId)",
                    level = if (isMember == null) DiagnosticLevel.WARN else DiagnosticLevel.INFO,
                    fields = mapOf(
                        "courseId" to courseId,
                        "classId" to classId,
                        "isMember" to (isMember?.toString() ?: "unknown"),
                        "costMs" to (System.currentTimeMillis() - startMs)
                    )
                )
                isMember
            }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
            DiagnosticLogger.logFetch(
                subCategory = "fetch.custom_class_check",
                message = "square-course-info 校验异常: ${throwable.message}",
                level = DiagnosticLevel.WARN,
                fields = mapOf(
                    "courseId" to courseId,
                    "classId" to classId,
                    "costMs" to (System.currentTimeMillis() - startMs)
                )
            )
        }.getOrNull()
    }

    suspend fun queryClassName(client: ChaoxingHttpRequester, classId: Int): String = withContext(
        Dispatchers.IO
    ) {
        client.newCall(
            Request.Builder().get().url(
                URL_COURSE_QUERY_NAME.newBuilder()
                    .addQueryParameter("id", classId.toString()).build()
            ).build()
        ).execute().use {
            return@use JSONObject.parseObject(it.body.string()).getJSONArray("data")
                .getJSONObject(0).getString("name")
        }
    }

    suspend fun checkClassValid(
        client: ChaoxingHttpRequester,
        classId: Int,
        courseId: Long = 0L,
    ): Boolean? = withContext(Dispatchers.IO) {
        val isInCourseList = client.newCall(Request.Builder().get().url(URL_COURSE_LIST).build())
            .execute().use {
                val jsonResult = JSONObject.parseObject(it.body.string())
                val channelList = jsonResult.getJSONArray("channelList")
                if (jsonResult.getInteger("result") == 0 || channelList == null) {
                    return@use null
                }
                for (i in channelList.indices) {
                    if (channelList.getJSONObject(i).getJSONObject("content")
                            .getInteger("id") == classId
                    )
                        return@use true
                }
                return@use false
            }
        if (isInCourseList != false) return@withContext isInCourseList
        // 普通课程列表不包含自定义班级（groupType=104），已知 courseId 时改走只读兜底校验
        if (courseId > 0L && classId > 0) {
            return@withContext checkSquareCourseMembership(client, courseId, classId)
        }
        return@withContext false
    }

    suspend fun getClassIdFromCourseId(
        client: ChaoxingHttpRequester,
        courseId: Long
    ): Result<Int?> = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(Request.Builder().get().url(URL_COURSE_LIST).build()).execute()
                .use { rawResponse ->
                    val jsonResult = JSONObject.parseObject(rawResponse.body.string())
                    val channelList = jsonResult.getJSONArray("channelList")
                    for (i in channelList.indices) {
                        val course = channelList.getJSONObject(i)
                        val content = course.getJSONObject("content")
                        if (!content.containsKey("course")) continue
                        if (!course.containsKey("cataName")) continue
                        val courseContent =
                            content.getJSONObject("course").getJSONArray("data").getJSONObject(0)
                        if (courseContent.getLong("id") == courseId)
                            return@runCatching content.getInteger("id")
                    }
                    return@runCatching null
                }
        }.onFailure {
            if (it is CancellationException) throw it
        }
    }

    suspend fun getCourseIdFromClassId(
        client: ChaoxingHttpRequester,
        classId: Int
    ): Result<Long?> = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(Request.Builder().get().url(URL_COURSE_LIST).build()).execute()
                .use { rawResponse ->
                    val jsonResult = JSONObject.parseObject(rawResponse.body.string())
                    val channelList = jsonResult.getJSONArray("channelList")
                    for (i in channelList.indices) {
                        val course = channelList.getJSONObject(i)
                        val content = course.getJSONObject("content")
                        if (!content.containsKey("course")) continue
                        if (content.getIntValue("id") != classId) continue
                        val courseContent =
                            content.getJSONObject("course").getJSONArray("data").getJSONObject(0)
                        return@runCatching courseContent.getLong("id")
                    }
                    return@runCatching null
                }
        }.onFailure {
            if (it is CancellationException) throw it
        }
    }

    private fun MutableList<ChaoxingCourseEntity>.parseCourseListData(
        channelList: JSONArray,
        isCloneSession: Boolean
    ) {
        for (i in channelList.indices) {
            val course = channelList.getJSONObject(i)
            val content = course.getJSONObject("content")
            if (!content.containsKey("course")) continue
            if (!course.containsKey("cataName")) continue
            val courseContent =
                content.getJSONObject("course").getJSONArray("data").getJSONObject(0)
            runCatching {
                add(
                    ChaoxingCourseEntity(
                        courseContent.getString("name"),
                        courseContent.getString("teacherfactor"),
                        courseContent.getLong("id"),
                        content.getInteger("id"),
                        courseContent.getString("name"),
                        courseContent.getString("imageurl")
                            ?: "https://p.ananas.chaoxing.com/star3/270_160c/669ca80d6a0c5f74835bb936a41aabca.jpg",
                        courseContent.getString("schools"),
                        isCloneSession = isCloneSession
                    )
                )
            }.getOrElse {
                ChaoxingParseDataException(
                    "课程数据解析失败: ${it.message}",
                    it,
                    course.toJSONString()
                ).logUnexpectedError("ChaoxingCourseHelper")
            }
        }
    }

    @OnlyAppDevelopedMode
    suspend fun getAllCourse(client: ChaoxingHttpClient): List<ChaoxingCourseEntity> =
        withContext(Dispatchers.IO) {
            buildList {
                client.newCall(Request.Builder().get().url(URL_COURSE_LIST).build()).execute()
                    .use { rawResponse ->
                        rawResponse.checkResponseThrowException()
                        val jsonResult = JSONObject.parseObject(rawResponse.body.string())
                        val channelList = jsonResult.getJSONArray("channelList")
                        parseCourseListData(channelList, isCloneSession = false)
                    }
            }
        }

    private fun Response.httpFailureMessageOrNull(): String? =
        if (isSuccessful) {
            null
        } else {
            when (code) {
                403 -> "网络异常，访问被拒绝"
                404 -> "网络异常，资源未找到"
                500 -> "网络异常，服务器内部错误"
                else -> "网络异常，错误码：$code"
            }
        }

    suspend fun fetchCoursesWithRelogin(
        client: ChaoxingHttpClient,
        context: Context,
        isCloneSession: Boolean
    ): CourseListFetchResult =
        withContext(Dispatchers.IO) {
            val traceId = DiagnosticLogger.newTraceId("course")
            val startMs = System.currentTimeMillis()
            var isReloginTriggered = false
            client.newCall(Request.Builder().get().url(URL_COURSE_LIST).build()).execute()
                .use { rawResponse ->
                    rawResponse.httpFailureMessageOrNull()?.let { errorMessage ->
                        DiagnosticLogger.logFetch(
                            subCategory = "fetch.courses",
                            message = "拉取课程列表 HTTP 失败: $errorMessage",
                            level = DiagnosticLevel.WARN,
                            traceId = traceId,
                            fields = mapOf(
                                "status" to rawResponse.code,
                                "isCloneSession" to isCloneSession,
                                "costMs" to (System.currentTimeMillis() - startMs)
                            )
                        )
                        return@withContext CourseListFetchResult.SessionExpired(
                            message = errorMessage,
                            isLongNotice = true
                        )
                    }
                    var jsonResult = JSONObject.parseObject(rawResponse.body.string())
                    var channelList = jsonResult.getJSONArray("channelList")
                    if (jsonResult.getInteger("result") == 0 || channelList == null) {
                        isReloginTriggered = true
                        DiagnosticLogger.logFetch(
                            subCategory = "fetch.courses",
                            message = "课程列表返回空或会话失效，尝试自动重登",
                            level = DiagnosticLevel.WARN,
                            traceId = traceId,
                            fields = mapOf(
                                "result" to jsonResult.getInteger("result"),
                                "isCloneSession" to isCloneSession
                            )
                        )
                        if (client.reLogin(context).not()) {
                            DiagnosticLogger.logFetch(
                                subCategory = "fetch.courses",
                                message = "自动重登失败，提示登录已过期",
                                level = DiagnosticLevel.ERROR,
                                traceId = traceId,
                                fields = mapOf("costMs" to (System.currentTimeMillis() - startMs))
                            )
                            return@withContext CourseListFetchResult.SessionExpired(
                                message = "登录信息已过期，请重新登录"
                            )
                        }
                        client.newCall(Request.Builder().get().url(URL_COURSE_LIST).build())
                            .execute().use { retryResponse ->
                                retryResponse.httpFailureMessageOrNull()?.let { errorMessage ->
                                    DiagnosticLogger.logFetch(
                                        subCategory = "fetch.courses",
                                        message = "重登后拉取课程列表 HTTP 失败: $errorMessage",
                                        level = DiagnosticLevel.WARN,
                                        traceId = traceId,
                                        fields = mapOf(
                                            "status" to retryResponse.code,
                                            "costMs" to (System.currentTimeMillis() - startMs)
                                        )
                                    )
                                    return@withContext CourseListFetchResult.SessionExpired(
                                        message = errorMessage,
                                        isLongNotice = true
                                    )
                                }
                                jsonResult = JSONObject.parseObject(retryResponse.body.string())
                                channelList = jsonResult.getJSONArray("channelList")
                                if (jsonResult.getInteger("result") == 0 || channelList == null) {
                                    DiagnosticLogger.logFetch(
                                        subCategory = "fetch.courses",
                                        message = "重登后课程列表依然无效，判定会话过期",
                                        level = DiagnosticLevel.ERROR,
                                        traceId = traceId,
                                        fields = mapOf(
                                            "result" to jsonResult.getInteger("result"),
                                            "costMs" to (System.currentTimeMillis() - startMs)
                                        )
                                    )
                                    return@withContext CourseListFetchResult.SessionExpired(
                                        message = "登录信息已过期，请重新登录"
                                    )
                                }
                            }
                    }
                    val courses = buildList {
                        parseCourseListData(channelList, isCloneSession)
                    }
                    DiagnosticLogger.logFetch(
                        subCategory = "fetch.courses",
                        message = "拉取课程列表成功，共 ${courses.size} 门课程",
                        traceId = traceId,
                        fields = mapOf(
                            "courseCount" to courses.size,
                            "isCloneSession" to isCloneSession,
                            "isReloginTriggered" to isReloginTriggered,
                            "costMs" to (System.currentTimeMillis() - startMs)
                        )
                    )
                    CourseListFetchResult.Success(courses)
                }
        }
}