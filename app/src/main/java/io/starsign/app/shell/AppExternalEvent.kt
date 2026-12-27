/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.shell

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import io.starsign.app.ExternalSignEntry
import io.starsign.app.ExternalSignRequest
import io.starsign.app.api.ChaoxingCourseHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.data.dorm.DormSuperLink
import io.starsign.app.entity.ChaoxingCourseEntity
import io.starsign.app.entity.SignDestination
import io.starsign.app.isOpenSettingToAllowExternalQueryPermission
import io.starsign.app.parseExternalSignRequest
import io.starsign.app.screen.CourseDetailDestination
import io.starsign.app.utilities.requirePredictable

/**
 * 外部 Intent 转换后的待处理事件，由冷启动 onCreate 与热启动 onNewIntent 统一入队消费。
 */
@Serializable
sealed interface AppExternalEvent {
    val id: Long

    @Serializable
    data class OpenSign(
        override val id: Long,
        val request: ExternalSignRequest
    ) : AppExternalEvent

    @Serializable
    data class OpenExternalQuerySetting(
        override val id: Long
    ) : AppExternalEvent

    @Serializable
    data class OpenDormInvite(
        override val id: Long,
        val rawInviteUrl: String
    ) : AppExternalEvent
}

private val externalEventQueueJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * 不可变外部事件队列：用递增序号区分重复到达的同类事件，消费后立即移除，确保单次生效；
 * 支持随 Activity 实例状态保存/恢复，防止配置变更或进程重建时重复消费启动 Intent 或丢失待处理事件。
 */
@Serializable
data class ExternalEventQueue(
    val pendingEvents: List<AppExternalEvent> = emptyList(),
    private val nextEventId: Long = 1L
) {
    fun enqueueOpenSign(request: ExternalSignRequest): ExternalEventQueue = copy(
        pendingEvents = pendingEvents + AppExternalEvent.OpenSign(nextEventId, request),
        nextEventId = nextEventId + 1L
    )

    fun enqueueOpenExternalQuerySetting(): ExternalEventQueue = copy(
        pendingEvents = pendingEvents + AppExternalEvent.OpenExternalQuerySetting(nextEventId),
        nextEventId = nextEventId + 1L
    )

    fun enqueueOpenDormInvite(rawInviteUrl: String): ExternalEventQueue = copy(
        pendingEvents = pendingEvents + AppExternalEvent.OpenDormInvite(nextEventId, rawInviteUrl),
        nextEventId = nextEventId + 1L
    )

    fun consume(eventId: Long): ExternalEventQueue = copy(
        pendingEvents = pendingEvents.filterNot { it.id == eventId }
    )

    fun encodeToJson(): String = externalEventQueueJson.encodeToString(this)

    companion object {
        fun decodeFromJson(raw: String?): ExternalEventQueue? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                externalEventQueueJson.decodeFromString<ExternalEventQueue>(raw)
            }.getOrNull()
        }
    }
}

/**
 * 根据是否存在已保存的 Activity 状态决定恢复队列还是解析首次启动 Intent：
 * - 首次创建（[hasSavedState] == false）：入队启动 Intent；
 * - 状态恢复（[hasSavedState] == true）：恢复未消费事件与递增序号，不再重放已消费的启动 Intent。
 */
internal fun restoreOrInitializeExternalEventQueue(
    hasSavedState: Boolean,
    savedQueueJson: String?,
    enqueueInitialIntent: ExternalEventQueue.() -> ExternalEventQueue
): ExternalEventQueue = if (hasSavedState) {
    ExternalEventQueue.decodeFromJson(savedQueueJson) ?: ExternalEventQueue()
} else {
    ExternalEventQueue().enqueueInitialIntent()
}

fun ExternalEventQueue.enqueueIntent(intent: Intent?): ExternalEventQueue {
    if (intent == null) return this
    var updated = this
    intent.parseExternalSignRequest()?.let { request ->
        updated = updated.enqueueOpenSign(request)
    }
    if (intent.isOpenSettingToAllowExternalQueryPermission()) {
        updated = updated.enqueueOpenExternalQuerySetting()
    }
    if (intent.action == Intent.ACTION_VIEW) {
        val rawUrl = intent.dataString
        if (!rawUrl.isNullOrBlank() && DormSuperLink.isSupportedDeepLink(rawUrl)) {
            updated = updated.enqueueOpenDormInvite(rawUrl)
        }
    }
    return updated
}

internal sealed interface ValidatedExternalSignTarget {
    val fid: Int

    data class SignActivity(
        override val fid: Int,
        val destination: SignDestination
    ) : ValidatedExternalSignTarget

    data class CourseDetail(
        override val fid: Int,
        val classId: Int,
        val courseId: Long,
        val courseName: String?
    ) : ValidatedExternalSignTarget
}

/**
 * 校验外部签到/课程跳转请求参数，纯逻辑独立便于单元测试。
 */
internal fun validateExternalSignRequest(
    request: ExternalSignRequest,
    isLoggedIn: Boolean,
    resolveDestination: (Long, Int, Long, String) -> SignDestination? = ExternalSignEntry::destinationOf
): ValidatedExternalSignTarget {
    requirePredictable(isLoggedIn) {
        "请先登录 StarSign"
    }
    val classId = request.classId
    requirePredictable(classId != null && classId > 0) {
        "跳转签到列表必须传递 classId"
    }
    val courseId = request.courseId
    requirePredictable(courseId != null && courseId > 0) {
        "跳转签到列表必须传递 courseId"
    }
    val fid = request.fid
    requirePredictable(fid != null && fid > 0) {
        "跳转签到列表必须传递 fid"
    }
    val activeId = request.activeId
    val signType = request.signType
    requirePredictable((activeId == null) == (signType == null)) {
        "跳转签到事件必须同时传递 signType 和 activeId"
    }
    if (activeId != null && signType != null) {
        val signDestination = resolveDestination(activeId, classId, courseId, signType)
        requirePredictable(signDestination != null) {
            "不支持的 signType: $signType"
        }
        return ValidatedExternalSignTarget.SignActivity(
            fid = fid,
            destination = signDestination
        )
    }
    return ValidatedExternalSignTarget.CourseDetail(
        fid = fid,
        classId = classId,
        courseId = courseId,
        courseName = request.courseName
    )
}

/**
 * 解析外部跳转请求的最终导航目标，并在必要时同步 configuredFid 与补查课程名。
 */
internal suspend fun resolveExternalSignNavigationTarget(
    applicationContext: Context,
    request: ExternalSignRequest
): Any {
    val client = ChaoxingHttpClient.instance
    val validated = validateExternalSignRequest(
        request = request,
        isLoggedIn = client != null
    )
    val activeClient = requireNotNull(client)
    if (activeClient.configuredFid != validated.fid) {
        activeClient.updateConfiguredFid(applicationContext, validated.fid)
    }
    return when (validated) {
        is ValidatedExternalSignTarget.SignActivity -> validated.destination
        is ValidatedExternalSignTarget.CourseDetail -> {
            val courseName = validated.courseName
                ?: runCatching {
                    ChaoxingCourseHelper.queryClassName(activeClient, validated.classId)
                }.getOrElse { throwable ->
                    if (throwable is CancellationException) throw throwable
                    ""
                }
            val course = ChaoxingCourseEntity(
                courseName = courseName,
                teacherName = null,
                courseId = validated.courseId,
                classId = validated.classId,
                className = courseName,
                imageUrl = "",
                schools = null,
                isCloneSession = false
            )
            CourseDetailDestination(listOf(course))
        }
    }
}

/**
 * 串行消费队首外部事件：在完成跳转、鉴权拦截或明确失败后再出队，避免提前出队导致重组取消挂起中的解析任务。
 */
internal suspend fun handleExternalEvent(
    event: AppExternalEvent,
    isBlockedByAuthScreen: Boolean,
    onBlockedByAuth: () -> Unit,
    onOpenExternalQuerySetting: (Long) -> Unit,
    onOpenDormInvite: (String) -> Unit = {},
    resolveSignDestination: suspend (ExternalSignRequest) -> Any,
    onNavigateToSignDestination: (Any) -> Unit,
    onSignResolveFailure: (Throwable) -> Unit,
    onConsumeEvent: (Long) -> Unit
) {
    if (isBlockedByAuthScreen) {
        onBlockedByAuth()
        onConsumeEvent(event.id)
        return
    }
    when (event) {
        is AppExternalEvent.OpenExternalQuerySetting -> {
            onOpenExternalQuerySetting(event.id)
            onConsumeEvent(event.id)
        }

        is AppExternalEvent.OpenDormInvite -> {
            onOpenDormInvite(event.rawInviteUrl)
            onConsumeEvent(event.id)
        }

        is AppExternalEvent.OpenSign -> {
            runCatching {
                val targetDestination = resolveSignDestination(event.request)
                onNavigateToSignDestination(targetDestination)
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                onSignResolveFailure(throwable)
            }
            onConsumeEvent(event.id)
        }
    }
}
