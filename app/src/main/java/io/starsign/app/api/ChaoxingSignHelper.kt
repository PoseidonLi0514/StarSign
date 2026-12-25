/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.api

import android.content.Context
import com.alibaba.fastjson2.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import io.starsign.app.entity.ChaoxingQRCodeParseResult
import io.starsign.app.entity.ChaoxingSignActivityEntity
import io.starsign.app.entity.ChaoxingSignInput
import io.starsign.app.entity.ChaoxingSignTarget
import io.starsign.app.entity.ChaoxingSignType
import io.starsign.app.signer.ChaoxingGestureSigner
import io.starsign.app.signer.ChaoxingLocationSigner
import io.starsign.app.signer.ChaoxingPasswordSigner
import io.starsign.app.signer.ChaoxingPhotoSigner
import io.starsign.app.signer.ChaoxingQRCodeSigner
import io.starsign.app.signer.ChaoxingSigner
import io.starsign.app.utilities.ChaoxingParseDataException
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.OnlyAppDevelopedMode
import io.starsign.app.utilities.checkResponseThrowException
import io.starsign.app.utilities.requirePredictable
import kotlin.time.Duration.Companion.milliseconds

/**
 * 签到活动类型识别、远程签到目标解析与底层 Signer 工厂。
 * 图标资源映射与页面导航 Destination 构造已分别迁出至 UI 与 navigation 层。
 */
object ChaoxingSignHelper {
    val TIMEOUT_SHOW_SPONSOR_AFTER_ALL_SIGNED = 250.milliseconds

    class ChaoxingUnsupportedSignTypeException(throwable: Throwable? = null) :
        ChaoxingParseDataException("不支持此签到类型", throwable)

    fun resolveSignTypeByOtherId(otherId: String?): ChaoxingSignType? = when (otherId) {
        "0" -> ChaoxingSignType.PHOTO
        "2" -> ChaoxingSignType.QRCODE
        "3" -> ChaoxingSignType.GESTURE
        "4" -> ChaoxingSignType.LOCATION
        "5" -> ChaoxingSignType.PASSWORD
        else -> null
    }

    fun resolveSignTypeByOtherId(otherId: Int?): ChaoxingSignType? = when (otherId) {
        0 -> ChaoxingSignType.PHOTO
        2 -> ChaoxingSignType.QRCODE
        3 -> ChaoxingSignType.GESTURE
        4 -> ChaoxingSignType.LOCATION
        5 -> ChaoxingSignType.PASSWORD
        else -> null
    }

    fun resolveSignTypeByActivityName(atypeName: String): ChaoxingSignType? = when (atypeName) {
        "密码签到" -> ChaoxingSignType.PASSWORD
        "位置签到" -> ChaoxingSignType.LOCATION
        "二维码签到" -> ChaoxingSignType.QRCODE
        "拍照签到" -> ChaoxingSignType.PHOTO
        "手势签到" -> ChaoxingSignType.GESTURE
        else -> null
    }

    fun buildSignInput(
        activity: ChaoxingSignActivityEntity,
        isLate: Boolean = false,
        isCloneSession: Boolean = false
    ): ChaoxingSignInput = ChaoxingSignInput(
        activeId = activity.id,
        classId = activity.course.classId,
        courseId = activity.course.courseId,
        extContent = activity.ext,
        startTime = activity.startTime,
        endTime = activity.endTime,
        isLate = isLate,
        isCloneSession = isCloneSession
    )

    fun buildSignTarget(
        activity: ChaoxingSignActivityEntity,
        isLate: Boolean = false,
        isCloneSession: Boolean = false
    ): ChaoxingSignTarget? {
        val type = resolveSignTypeByOtherId(activity.otherId) ?: return null
        return ChaoxingSignTarget(
            type = type,
            input = buildSignInput(activity, isLate, isCloneSession)
        )
    }

    @OnlyAppDevelopedMode
    fun getSigner(
        client: ChaoxingHttpRequester,
        activity: ChaoxingSignActivityEntity,
        isLate: Boolean = false,
        isCloneSession: Boolean = false
    ): ChaoxingSigner {
        val target = buildSignTarget(activity, isLate, isCloneSession)
            ?: throw ChaoxingUnsupportedSignTypeException()
        return when (target.type) {
            ChaoxingSignType.PASSWORD -> ChaoxingPasswordSigner(client, target.input)
            ChaoxingSignType.LOCATION -> ChaoxingLocationSigner(client, target.input)
            ChaoxingSignType.QRCODE -> ChaoxingQRCodeSigner(client, target.input)
            ChaoxingSignType.PHOTO -> ChaoxingPhotoSigner(client, target.input)
            ChaoxingSignType.GESTURE -> ChaoxingGestureSigner(client, target.input)
        }
    }

    suspend fun resolveIMSignTarget(
        atypeName: String,
        activeId: Long,
        classId: Int,
        courseId: Long,
        isCloneSession: Boolean = false
    ): ChaoxingSignTarget {
        val directType = resolveSignTypeByActivityName(atypeName)
        if (directType != null) {
            return ChaoxingSignTarget(
                type = directType,
                input = ChaoxingSignInput(
                    activeId = activeId,
                    classId = classId,
                    courseId = courseId,
                    isCloneSession = isCloneSession
                )
            )
        }
        return resolveRedirectTarget(activeId, classId, courseId, isCloneSession)
    }

    suspend fun resolveLegacyIMSignTarget(
        activeId: Long,
        chatId: Long?,
        isCloneSession: Boolean = false
    ): ChaoxingSignTarget =
        withContext(Dispatchers.IO) {
            val client = ChaoxingHttpClient.getClientInstanceOrClone(isCloneSession)!!
            val activityInfo = runCatching {
                fetchScannedSignActivityInfo(client, activeId)
            }.onFailure {
                if (it is CancellationException) throw it
            }.getOrNull()
            val classId = activityInfo?.getIntValue("clazzid") ?: 0
            val (courseId, resolvedChatId) = resolveCourseAndChatIdForActivity(
                client = client,
                context = null,
                rawCourseId = activityInfo?.getLong("courseId"),
                classId = classId,
                rawChatId = chatId ?: extractChatIdFromActivityInfo(activityInfo),
                isCloneSession = isCloneSession
            )
            val pageBody = client.newCall(
                Request.Builder().get().url(
                    ChaoxingSigner.buildOldPreSignUrl(
                        activeId,
                        resolvedChatId,
                        client.puid,
                        classId,
                        courseId
                    )
                ).build()
            ).execute().use {
                it.checkResponseThrowException()
                it.body.string()
            }
            val type = when {
                pageBody.contains("拍照") -> ChaoxingSignType.PHOTO
                pageBody.contains("位置") -> ChaoxingSignType.LOCATION
                pageBody.contains("二维码") -> ChaoxingSignType.QRCODE
                else -> ChaoxingSignType.GESTURE
            }
            ChaoxingSignTarget(
                type = type,
                input = ChaoxingSignInput(
                    activeId = activeId,
                    classId = classId,
                    courseId = courseId,
                    isCloneSession = isCloneSession,
                    isOldSignVersion = true,
                    chatId = resolvedChatId
                )
            )
        }

    suspend fun resolveRedirectTarget(
        activeId: Long,
        classId: Int,
        courseId: Long,
        isCloneSession: Boolean = false
    ): ChaoxingSignTarget =
        withContext(Dispatchers.IO) {
            ChaoxingHttpClient.getClientInstanceOrClone(isCloneSession)!!.newCall(
                Request.Builder().get().url(
                    ChaoxingSigner.URL_SIGN_INFO.newBuilder()
                        .addQueryParameter("activeId", activeId.toString())
                        .build()
                ).build()
            ).execute().use {
                it.checkResponseThrowException()
                val result = JSONObject.parseObject(it.body.string()).getJSONObject("data")
                val endTime = result.getLong("endtime") ?: result.getLong("endTime")
                val type = resolveSignTypeByOtherId(result.getInteger("otherId"))
                    ?: throw ChaoxingUnsupportedSignTypeException()
                ChaoxingSignTarget(
                    type = type,
                    input = ChaoxingSignInput(
                        activeId = activeId,
                        classId = classId,
                        courseId = courseId,
                        startTime = result.getLong("starttime"),
                        endTime = endTime,
                        isLate = endTime != null && System.currentTimeMillis() > endTime,
                        isCloneSession = isCloneSession
                    )
                )
            }
        }

    private suspend fun fetchScannedSignActivityInfo(
        client: ChaoxingHttpRequester,
        activeId: Long
    ): JSONObject? = withContext(Dispatchers.IO) {
        client.newCall(
            Request.Builder().get().url(
                ChaoxingSigner.URL_SIGN_INFO.newBuilder()
                    .addQueryParameter("activeId", activeId.toString())
                    .build()
            ).build()
        ).execute().use {
            it.checkResponseThrowException()
            JSONObject.parseObject(it.body.string()).getJSONObject("data")
        }
    }

    internal fun extractChatIdFromActivityInfo(activityInfo: JSONObject?): Long? {
        if (activityInfo == null) return null
        // 超星 getPPTActiveInfo / signDetail 返回的群聊 ID 字段拼写为 chartid / chartId
        val keys = arrayOf("chartid", "chartId", "chatid", "chatId")
        for (key in keys) {
            val raw = activityInfo.getString(key)?.trim()?.toLongOrNull()
                ?: runCatching { activityInfo.getLong(key) }.getOrNull()
            if (raw != null && raw > 0L) return raw
        }
        return null
    }

    private suspend fun resolveCourseAndChatIdForActivity(
        client: ChaoxingHttpRequester,
        context: Context?,
        rawCourseId: Long?,
        classId: Int,
        rawChatId: Long?,
        isCloneSession: Boolean
    ): Pair<Long, Long?> {
        var resolvedChatId = rawChatId?.takeIf { it > 0L }
        if (rawCourseId != null && rawCourseId > 0L) return rawCourseId to resolvedChatId
        if (classId > 0) {
            ChaoxingCourseHelper.getCourseIdFromClassId(client, classId)
                .getOrNull()
                ?.takeIf { it > 0L }
                ?.let { return it to resolvedChatId }
            // 优先通过 gas/clazz 反查：纯超星 Cookie 即可命中普通课、自定义班级及非本班扫码账号
            ChaoxingCourseHelper.queryClassMetadata(client, classId)?.let { metadata ->
                if (resolvedChatId == null && metadata.chatId != null) {
                    resolvedChatId = metadata.chatId
                }
                metadata.courseId?.takeIf { it > 0L }?.let { return it to resolvedChatId }
            }
        }
        // 二级兜底：借助当前账号（含克隆账号）的环信群元数据补齐 courseId
        if (client is ChaoxingHttpClient && (classId > 0 || resolvedChatId != null)) {
            ChaoxingIMHelper.resolveCourseIdFromIM(
                httpClient = client,
                context = context,
                classId = classId,
                chatId = resolvedChatId,
                isCloneSession = isCloneSession
            )?.takeIf { it > 0L }?.let { return it to resolvedChatId }
        }
        return 0L to resolvedChatId
    }

    suspend fun resolveScannedQRCodeTarget(
        client: ChaoxingHttpRequester,
        parseResult: ChaoxingQRCodeParseResult,
        isCloneSession: Boolean,
        context: Context? = null
    ): ChaoxingSignTarget = withContext(Dispatchers.IO) {
        val activeId = parseResult.aid
        requirePredictable(activeId != null) { "二维码中未包含签到活动 ID" }
        val result = fetchScannedSignActivityInfo(client, activeId)
            ?: throw ChaoxingPredictableException("获取签到活动信息失败，请确认二维码是否为有效的签到二维码")
        val classId = result.getIntValue("clazzid")
        val (courseId, chatId) = resolveCourseAndChatIdForActivity(
            client = client,
            context = context,
            rawCourseId = result.getLong("courseId"),
            classId = classId,
            rawChatId = extractChatIdFromActivityInfo(result),
            isCloneSession = isCloneSession
        )
        val startTime = result.getLong("starttime")
        val endTime = result.getLong("endtime")
        val isLate = endTime != null && System.currentTimeMillis() > endTime
        if (parseResult.isStaticQRCode) {
            return@withContext ChaoxingSignTarget(
                type = ChaoxingSignType.QRCODE,
                input = ChaoxingSignInput(
                    activeId = activeId,
                    classId = classId,
                    courseId = courseId,
                    startTime = startTime,
                    endTime = endTime,
                    isLate = isLate,
                    isCloneSession = isCloneSession,
                    chatId = chatId,
                    staticQRCode = parseResult.code
                )
            )
        }
        val type = resolveSignTypeByOtherId(result.getInteger("otherId"))
            ?: throw ChaoxingUnsupportedSignTypeException()
        ChaoxingSignTarget(
            type = type,
            input = ChaoxingSignInput(
                activeId = activeId,
                classId = classId,
                courseId = courseId,
                startTime = startTime,
                endTime = endTime,
                isLate = isLate,
                isCloneSession = isCloneSession,
                chatId = chatId
            )
        )
    }
}
