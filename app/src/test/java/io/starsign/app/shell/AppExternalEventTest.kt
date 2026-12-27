/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.shell

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import io.starsign.app.ExternalSignRequest
import io.starsign.app.screen.QRCodeSignDestination
import io.starsign.app.utilities.ChaoxingPredictableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppExternalEventTest {
    @Test
    fun queueAssignsDistinctIdsAndConsumesEachEventOnce() {
        val initial = ExternalEventQueue()
        val withFirstSetting = initial.enqueueOpenExternalQuerySetting()
        val withSecondSetting = withFirstSetting.enqueueOpenExternalQuerySetting()
        assertEquals(2, withSecondSetting.pendingEvents.size)
        assertNotEquals(
            withSecondSetting.pendingEvents[0].id,
            withSecondSetting.pendingEvents[1].id
        )

        val afterFirstConsume = withSecondSetting.consume(withSecondSetting.pendingEvents[0].id)
        assertEquals(1, afterFirstConsume.pendingEvents.size)
        assertEquals(
            withSecondSetting.pendingEvents[1].id,
            afterFirstConsume.pendingEvents.single().id
        )

        val afterAllConsumed = afterFirstConsume.consume(afterFirstConsume.pendingEvents.single().id)
        assertTrue(afterAllConsumed.pendingEvents.isEmpty())
    }

    @Test
    fun validatesSignActivityAndCourseDetailRequests() {
        val signTarget = validateExternalSignRequest(
            request = ExternalSignRequest(
                classId = 101,
                courseId = 202L,
                fid = 303,
                activeId = 404L,
                signType = "qrcode",
                courseName = null
            ),
            isLoggedIn = true
        )
        assertTrue(signTarget is ValidatedExternalSignTarget.SignActivity)
        val signActivity = signTarget as ValidatedExternalSignTarget.SignActivity
        assertEquals(303, signActivity.fid)
        assertTrue(signActivity.destination is QRCodeSignDestination)

        val courseTarget = validateExternalSignRequest(
            request = ExternalSignRequest(
                classId = 101,
                courseId = 202L,
                fid = 303,
                activeId = null,
                signType = null,
                courseName = "数据结构"
            ),
            isLoggedIn = true
        )
        assertEquals(
            ValidatedExternalSignTarget.CourseDetail(
                fid = 303,
                classId = 101,
                courseId = 202L,
                courseName = "数据结构"
            ),
            courseTarget
        )
    }

    @Test
    fun rejectsInvalidExternalSignRequestsWithPredictableException() {
        val invalidRequests = listOf(
            ExternalSignRequest(101, 202L, 303, null, null, null) to false,
            ExternalSignRequest(null, 202L, 303, null, null, null) to true,
            ExternalSignRequest(101, 0L, 303, null, null, null) to true,
            ExternalSignRequest(101, 202L, 0, null, null, null) to true,
            ExternalSignRequest(101, 202L, 303, 404L, null, null) to true,
            ExternalSignRequest(101, 202L, 303, null, "qrcode", null) to true,
            ExternalSignRequest(101, 202L, 303, 404L, "unknown", null) to true
        )
        invalidRequests.forEach { (request, isLoggedIn) ->
            val error = runCatching {
                validateExternalSignRequest(request, isLoggedIn)
            }.exceptionOrNull()
            assertTrue(error is ChaoxingPredictableException)
        }
    }

    @Test
    fun keepsHeadEventQueuedWhileResolvingAndProcessesSecondEventInOrder() = runBlocking {
        val firstRequest = ExternalSignRequest(101, 202L, 303, null, null, null)
        val secondRequest = ExternalSignRequest(102, 203L, 303, null, null, "高等数学")
        var queue = ExternalEventQueue().enqueueOpenSign(firstRequest)
        val firstResolveStarted = CompletableDeferred<Unit>()
        val releaseFirstResolve = CompletableDeferred<Any>()
        val navigated = mutableListOf<Any>()

        val firstJob = launch {
            val head = queue.pendingEvents.first()
            handleExternalEvent(
                event = head,
                isBlockedByAuthScreen = false,
                onBlockedByAuth = {},
                onOpenExternalQuerySetting = {},
                resolveSignDestination = {
                    firstResolveStarted.complete(Unit)
                    releaseFirstResolve.await()
                },
                onNavigateToSignDestination = { navigated.add(it) },
                onSignResolveFailure = { throw AssertionError("unexpected failure", it) },
                onConsumeEvent = { id -> queue = queue.consume(id) }
            )
        }

        firstResolveStarted.await()
        // 挂起解析期间追加第二条事件，队首仍保持第一条未出队。
        queue = queue.enqueueOpenSign(secondRequest)
        assertEquals(2, queue.pendingEvents.size)
        assertEquals(1L, queue.pendingEvents.first().id)

        releaseFirstResolve.complete("dest-1")
        firstJob.join()
        assertEquals(listOf<Any>("dest-1"), navigated)
        assertEquals(listOf(2L), queue.pendingEvents.map { it.id })

        // 继续处理第二条事件，无丢失无重复。
        handleExternalEvent(
            event = queue.pendingEvents.first(),
            isBlockedByAuthScreen = false,
            onBlockedByAuth = {},
            onOpenExternalQuerySetting = {},
            resolveSignDestination = { "dest-2" },
            onNavigateToSignDestination = { navigated.add(it) },
            onSignResolveFailure = { throw AssertionError("unexpected failure", it) },
            onConsumeEvent = { id -> queue = queue.consume(id) }
        )
        assertEquals(listOf<Any>("dest-1", "dest-2"), navigated)
        assertTrue(queue.pendingEvents.isEmpty())
    }

    @Test
    fun doesNotConsumeEventWhenCancelledDuringSuspension() = runBlocking {
        val request = ExternalSignRequest(101, 202L, 303, null, null, null)
        var queue = ExternalEventQueue().enqueueOpenSign(request)
        val resolveStarted = CompletableDeferred<Unit>()
        var capturedCancellation: Throwable? = null

        val job = launch {
            val head = queue.pendingEvents.first()
            runCatching {
                handleExternalEvent(
                    event = head,
                    isBlockedByAuthScreen = false,
                    onBlockedByAuth = {},
                    onOpenExternalQuerySetting = {},
                    resolveSignDestination = {
                        resolveStarted.complete(Unit)
                        CompletableDeferred<Any>().await()
                    },
                    onNavigateToSignDestination = { throw AssertionError("should not navigate") },
                    onSignResolveFailure = { throw AssertionError("should not report cancellation") },
                    onConsumeEvent = { id -> queue = queue.consume(id) }
                )
            }.onFailure { throwable ->
                capturedCancellation = throwable
                if (throwable is CancellationException) throw throwable
            }
        }

        resolveStarted.await()
        job.cancel()
        job.join()

        assertTrue(capturedCancellation is CancellationException)
        assertEquals(listOf(1L), queue.pendingEvents.map { it.id })
    }

    @Test
    fun consumesFailedOrAuthBlockedEventWithoutBlockingNextEvent() = runBlocking {
        var queue = ExternalEventQueue()
            .enqueueOpenSign(ExternalSignRequest(null, 202L, 303, null, null, null))
            .enqueueOpenExternalQuerySetting()
        val failures = mutableListOf<String>()
        val openedSettings = mutableListOf<Long>()

        handleExternalEvent(
            event = queue.pendingEvents.first(),
            isBlockedByAuthScreen = false,
            onBlockedByAuth = {},
            onOpenExternalQuerySetting = {},
            resolveSignDestination = { throw ChaoxingPredictableException("参数缺失") },
            onNavigateToSignDestination = {},
            onSignResolveFailure = { failures.add(it.message.orEmpty()) },
            onConsumeEvent = { id -> queue = queue.consume(id) }
        )
        assertEquals(listOf("参数缺失"), failures)
        assertEquals(listOf(2L), queue.pendingEvents.map { it.id })

        handleExternalEvent(
            event = queue.pendingEvents.first(),
            isBlockedByAuthScreen = false,
            onBlockedByAuth = {},
            onOpenExternalQuerySetting = { openedSettings.add(it) },
            resolveSignDestination = { throw AssertionError("unexpected") },
            onNavigateToSignDestination = {},
            onSignResolveFailure = {},
            onConsumeEvent = { id -> queue = queue.consume(id) }
        )
        assertEquals(listOf(2L), openedSettings)
        assertTrue(queue.pendingEvents.isEmpty())
    }

    @Test
    fun restoresQueueWithoutReplayingConsumedLaunchIntentAndPreservesPendingEvents() {
        val launchRequest = ExternalSignRequest(101, 202L, 303, 404L, "qrcode", "计算机网络")

        // 首次冷启动：无 savedInstanceState，应入队启动 Intent
        val freshQueue = restoreOrInitializeExternalEventQueue(
            hasSavedState = false,
            savedQueueJson = null,
            enqueueInitialIntent = { enqueueOpenSign(launchRequest).enqueueOpenExternalQuerySetting() }
        )
        assertEquals(2, freshQueue.pendingEvents.size)

        // 消费完第一条后发生旋转：第二条待处理事件必须保留，且不重放启动 Intent
        val afterConsumeFirst = freshQueue.consume(freshQueue.pendingEvents.first().id)
        val savedMidJson = afterConsumeFirst.encodeToJson()
        val restoredMid = restoreOrInitializeExternalEventQueue(
            hasSavedState = true,
            savedQueueJson = savedMidJson,
            enqueueInitialIntent = { throw AssertionError("状态恢复时不应重新解析启动 Intent") }
        )
        assertEquals(1, restoredMid.pendingEvents.size)
        assertTrue(restoredMid.pendingEvents.single() is AppExternalEvent.OpenExternalQuerySetting)
        assertEquals(2L, restoredMid.pendingEvents.single().id)

        // 全部消费后再旋转：队列保持为空，且后续 onNewIntent 序号继续递增不撞号
        val emptySavedJson = restoredMid.consume(2L).encodeToJson()
        val restoredEmpty = restoreOrInitializeExternalEventQueue(
            hasSavedState = true,
            savedQueueJson = emptySavedJson,
            enqueueInitialIntent = { throw AssertionError("已消费的启动 Intent 不应重放") }
        )
        assertTrue(restoredEmpty.pendingEvents.isEmpty())
        val afterNewIntent = restoredEmpty.enqueueOpenSign(launchRequest)
        assertEquals(listOf(3L), afterNewIntent.pendingEvents.map { it.id })

        // 损坏 JSON 恢复兜底为空队列，同样不重放启动 Intent
        val corruptedRestore = restoreOrInitializeExternalEventQueue(
            hasSavedState = true,
            savedQueueJson = "{not-valid-json",
            enqueueInitialIntent = { throw AssertionError("不应重放启动 Intent") }
        )
        assertTrue(corruptedRestore.pendingEvents.isEmpty())
    }

    @Test
    fun queuesAndDispatchesOpenDormInviteEventAcrossSerialization() = runBlocking {
        val rawUrl = "starsign://dorm-join?d=dorm_0123456789abcdef&c=code_1234567890abcd#k=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val encoded = ExternalEventQueue().enqueueOpenDormInvite(rawUrl).encodeToJson()
        val restored = ExternalEventQueue.decodeFromJson(encoded)
        assertEquals(1, restored?.pendingEvents?.size)
        val event = restored!!.pendingEvents.single()
        assertTrue(event is AppExternalEvent.OpenDormInvite)

        var receivedUrl: String? = null
        var consumedId: Long? = null
        handleExternalEvent(
            event = event,
            isBlockedByAuthScreen = false,
            onBlockedByAuth = {},
            onOpenExternalQuerySetting = {},
            onOpenDormInvite = { receivedUrl = it },
            resolveSignDestination = { throw AssertionError("unexpected") },
            onNavigateToSignDestination = {},
            onSignResolveFailure = {},
            onConsumeEvent = { consumedId = it }
        )
        assertEquals(rawUrl, receivedUrl)
        assertEquals(event.id, consumedId)
    }
}
