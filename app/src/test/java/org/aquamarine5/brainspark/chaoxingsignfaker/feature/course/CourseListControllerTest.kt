/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.course

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.data.course.CoursePreferencesSnapshot
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignTarget
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignType
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.RecommendActivityEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class CourseListControllerTest {
    private fun course(classId: Int, name: String = "课程$classId") = ChaoxingCourseEntity(
        courseName = name,
        teacherName = "老师",
        courseId = classId.toLong(),
        classId = classId,
        className = name,
        imageUrl = "",
        schools = "学院",
        isCloneSession = false
    )

    private fun recommendActivity(classId: Int) = RecommendActivityEntity(
        className = "课程$classId",
        startTime = 1700000000000L,
        activityName = "定位签到",
        classId = classId,
        courseId = classId.toLong(),
        signTarget = CompletableDeferred(
            ChaoxingSignTarget(
                type = ChaoxingSignType.QRCODE,
                input = ChaoxingSignInput(
                    activeId = 1L,
                    classId = classId,
                    courseId = classId.toLong(),
                    extContent = "",
                    startTime = null,
                    endTime = null,
                    isLate = false,
                    isCloneSession = false
                )
            )
        )
    )

    private class FakeDataSource : CourseListDataSource {
        var preferences = CoursePreferencesSnapshot(
            preferredClassIds = emptySet(),
            isCaptchaAutoResolveTipVisible = false
        )
        var onFetchCourses: suspend () -> List<ChaoxingCourseEntity>? = { emptyList() }
        var onRefreshSchedule: suspend () -> Unit = {}
        var onRefreshIMGroups: suspend (List<ChaoxingCourseEntity>) -> Unit = {}
        var onCheckLessonActivities: suspend (List<ChaoxingCourseEntity>) -> List<RecommendActivityEntity>? =
            { emptyList() }
        var isCaptchaTipMarkedRead = false

        override suspend fun readPreferences(): CoursePreferencesSnapshot = preferences

        override suspend fun addPreferredClassIds(classIds: Collection<Int>): Set<Int> {
            preferences = preferences.copy(preferredClassIds = preferences.preferredClassIds + classIds)
            return preferences.preferredClassIds
        }

        override suspend fun removePreferredClassIds(classIds: Collection<Int>): Set<Int> {
            preferences = preferences.copy(preferredClassIds = preferences.preferredClassIds - classIds.toSet())
            return preferences.preferredClassIds
        }

        override suspend fun markCaptchaAutoResolveTipRead() {
            isCaptchaTipMarkedRead = true
            preferences = preferences.copy(isCaptchaAutoResolveTipVisible = false)
        }

        override suspend fun fetchAllCourses(): List<ChaoxingCourseEntity>? = onFetchCourses()

        override suspend fun refreshLessonScheduleIfNeeded() = onRefreshSchedule()

        override suspend fun refreshIMGroupClassIds(courses: List<ChaoxingCourseEntity>) =
            onRefreshIMGroups(courses)

        override suspend fun checkLessonSignActivities(
            courses: List<ChaoxingCourseEntity>
        ): List<RecommendActivityEntity>? = onCheckLessonActivities(courses)
    }

    private suspend fun awaitCondition(timeoutMs: Long = 2000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("等待条件超时")
            }
            delay(5)
        }
    }

    @Test
    fun pollsEveryFiveSecondsUpToTwoMinutesAndStopsAtDeadline() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var fakeNowMs = 0L
            val observedIntervals = mutableListOf<Duration>()
            val pollCount = AtomicInteger(0)
            val dataSource = FakeDataSource().apply {
                onFetchCourses = { listOf(course(1)) }
                onCheckLessonActivities = {
                    pollCount.incrementAndGet()
                    emptyList()
                }
            }
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                clockMillis = { fakeNowMs },
                delayFn = { duration ->
                    observedIntervals.add(duration)
                    fakeNowMs += duration.inWholeMilliseconds
                },
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())

            // 0s, 5s, 10s, ..., 120s 共 25 次检查，24 次 5 秒等待后触达 2 分钟上限停止。
            awaitCondition { pollCount.get() == 25 && observedIntervals.size == 24 }
            delay(30)
            assertEquals(25, pollCount.get())
            assertTrue(observedIntervals.all { it == 5.seconds })
            assertEquals(2.minutes.inWholeMilliseconds, fakeNowMs)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun stopsPollingImmediatelyOnceActivityIsFound() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var fakeNowMs = 0L
            val pollCount = AtomicInteger(0)
            val dataSource = FakeDataSource().apply {
                onFetchCourses = { listOf(course(1)) }
                onCheckLessonActivities = {
                    if (pollCount.incrementAndGet() == 2) {
                        listOf(recommendActivity(1))
                    } else {
                        emptyList()
                    }
                }
            }
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                clockMillis = { fakeNowMs },
                delayFn = { duration -> fakeNowMs += duration.inWholeMilliseconds },
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())

            awaitCondition { controller.uiState.value.lessonSignActivities.size == 1 }
            delay(30)
            assertEquals(2, pollCount.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleResultFromOldCacheKeyNeverOverwritesNewSessionList() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val firstRequestStarted = CompletableDeferred<Unit>()
            val releaseFirstRequest = CompletableDeferred<List<ChaoxingCourseEntity>>()
            val secondCourses = listOf(course(200, "账号B课程"))
            val fetchInvocation = AtomicInteger(0)

            val dataSource = FakeDataSource().apply {
                onFetchCourses = {
                    if (fetchInvocation.incrementAndGet() == 1) {
                        firstRequestStarted.complete(Unit)
                        // 模拟底层阻塞回调在取消后仍迟到返回结果
                        releaseFirstRequest.await()
                    } else {
                        secondCourses
                    }
                }
                onCheckLessonActivities = { emptyList() }
            }
            var latestSavedState = CourseListSavedState()
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = { latestSavedState = it },
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                delayFn = { CompletableDeferred<Unit>().await() },
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())
            firstRequestStarted.await()

            // 在旧请求尚未返回时切换到新账号 cacheKey
            controller.bindSession("userB:2", CourseListSavedState())
            awaitCondition { controller.uiState.value.courses == secondCourses }

            // 释放旧请求的迟到返回结果，验证不会覆盖新列表
            releaseFirstRequest.complete(listOf(course(100, "账号A迟到课程")))
            delay(40)

            assertEquals(secondCourses, controller.uiState.value.courses)
            assertEquals("userB:2", latestSavedState.cacheKey)
            assertEquals(secondCourses, latestSavedState.courses)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun consecutiveRefreshesCancelPreviousLoadAndAvoidParallelPolling() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val activePolls = AtomicInteger(0)
            val maxConcurrentPolls = AtomicInteger(0)
            val pollWaitGate = CompletableDeferred<Unit>()
            val refresh1Started = CompletableDeferred<Unit>()
            val refresh1Gate = CompletableDeferred<List<ChaoxingCourseEntity>>()
            val fetchCount = AtomicInteger(0)

            val dataSource = FakeDataSource().apply {
                onFetchCourses = {
                    when (fetchCount.incrementAndGet()) {
                        1 -> listOf(course(1, "初始"))
                        2 -> {
                            refresh1Started.complete(Unit)
                            refresh1Gate.await()
                        }
                        else -> listOf(course(3, "最新刷新"))
                    }
                }
                onCheckLessonActivities = {
                    val running = activePolls.incrementAndGet()
                    maxConcurrentPolls.accumulateAndGet(running, ::maxOf)
                    try {
                        if (fetchCount.get() == 1) {
                            pollWaitGate.await()
                        }
                        emptyList()
                    } finally {
                        activePolls.decrementAndGet()
                    }
                }
            }
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                delayFn = { CompletableDeferred<Unit>().await() },
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())
            awaitCondition { controller.uiState.value.courses.map { it.classId } == listOf(1) }

            // 第一次刷新未返回前连续触发第二次刷新
            controller.refresh()
            refresh1Started.await()
            controller.refresh()

            awaitCondition {
                controller.uiState.value.courses.map { it.classId } == listOf(3) &&
                    !controller.uiState.value.isRefreshing
            }

            // 释放第一次刷新的迟到返回，不得覆盖第二次刷新结果
            refresh1Gate.complete(listOf(course(2, "旧刷新")))
            delay(40)
            assertEquals(listOf(3), controller.uiState.value.courses.map { it.classId })
            assertEquals(1, maxConcurrentPolls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun retryAfterInitialFailureLoadsCoursesAndTogglePreferredReorders() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var shouldFail = true
            val errors = mutableListOf<String>()
            val dataSource = FakeDataSource().apply {
                preferences = CoursePreferencesSnapshot(
                    preferredClassIds = setOf(2),
                    isCaptchaAutoResolveTipVisible = true
                )
                onFetchCourses = {
                    if (shouldFail) {
                        throw IllegalStateException("offline")
                    }
                    listOf(course(1, "A"), course(2, "B"), course(3, "C"))
                }
                onCheckLessonActivities = { emptyList() }
            }
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { msg, _ -> errors.add(msg) },
                ioDispatcher = Dispatchers.Default,
                delayFn = { CompletableDeferred<Unit>().await() },
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())
            awaitCondition { controller.uiState.value.loadFailure != null }
            assertFalse(controller.uiState.value.isInitialLoading)
            assertTrue(controller.uiState.value.courses.isEmpty())
            assertEquals(listOf("获取课程列表失败"), errors)

            // 恢复网络并重试
            shouldFail = false
            controller.retryInitialLoad()
            awaitCondition { controller.uiState.value.courses.map { it.classId } == listOf(2, 1, 3) }
            assertNull(controller.uiState.value.loadFailure)
            assertTrue(controller.uiState.value.isCaptchaAutoResolveTipVisible)

            // 点击将 C(3) 置顶星标
            val groupC = CourseGroupItem(listOf(course(3, "C")), isPreferred = false)
            controller.togglePreferred(groupC)
            awaitCondition { controller.uiState.value.courses.map { it.classId } == listOf(3, 2, 1) }
            assertEquals(setOf(2, 3), controller.uiState.value.preferredClassIds)

            // 取消 C(3) 星标，落在 B(2) 之后、A(1) 之前
            val starredGroupC = CourseGroupItem(listOf(course(3, "C")), isPreferred = true)
            controller.togglePreferred(starredGroupC)
            awaitCondition { controller.uiState.value.courses.map { it.classId } == listOf(2, 3, 1) }
            assertEquals(setOf(2), controller.uiState.value.preferredClassIds)

            // 关闭提示
            controller.dismissCaptchaAutoResolveTip()
            awaitCondition { dataSource.isCaptchaTipMarkedRead }
            assertFalse(controller.uiState.value.isCaptchaAutoResolveTipVisible)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancelAllStopsActivePollOnLeavingScreen() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pollStarted = CompletableDeferred<Unit>()
            val pollCancelled = CompletableDeferred<Unit>()
            val dataSource = FakeDataSource().apply {
                onFetchCourses = { listOf(course(1)) }
                onCheckLessonActivities = {
                    pollStarted.complete(Unit)
                    runCatching {
                        CompletableDeferred<List<RecommendActivityEntity>>().await()
                    }.onFailure {
                        pollCancelled.complete(Unit)
                    }.getOrThrow()
                }
            }
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())
            pollStarted.await()

            controller.cancelAll()
            pollCancelled.await()
            assertNotNull(pollCancelled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun refreshResumesPollingWithinOriginalDeadlineOnEmptyOrFailureWithoutExtendingTimeout() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fakeNowMs = AtomicLong(0L)
            val firstPollEnteredWait = CompletableDeferred<Unit>()
            val releaseFirstWait = CompletableDeferred<Unit>()
            val checkCount = AtomicInteger(0)
            val shouldFailRefresh = AtomicBoolean(false)

            val dataSource = FakeDataSource().apply {
                onFetchCourses = {
                    if (shouldFailRefresh.get()) {
                        throw IllegalStateException("refresh failed")
                    }
                    listOf(course(1, "高数"))
                }
                onCheckLessonActivities = {
                    when (checkCount.incrementAndGet()) {
                        1 -> emptyList()
                        2 -> emptyList()
                        3 -> listOf(recommendActivity(1))
                        else -> emptyList()
                    }
                }
            }
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                clockMillis = { fakeNowMs.get() },
                delayFn = { duration ->
                    if (firstPollEnteredWait.complete(Unit)) {
                        releaseFirstWait.await()
                    }
                    fakeNowMs.addAndGet(duration.inWholeMilliseconds)
                },
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())
            // 等首次轮询进入 5 秒等待后再触发下拉刷新，避免与首次检查收尾竞态。
            firstPollEnteredWait.await()

            // 初次轮询等待期间下拉刷新返回空，继续剩余窗口内的检查并在第 3 次查到活动即停。
            fakeNowMs.set(2_000L)
            controller.refresh()
            awaitCondition { controller.uiState.value.lessonSignActivities.size == 1 }
            delay(30)
            assertEquals(3, checkCount.get())
            assertEquals(7_000L, fakeNowMs.get())

            // 已查到活动停止后，再次下拉刷新查空不应重新开启轮询。
            controller.refresh()
            awaitCondition { checkCount.get() == 4 && !controller.uiState.value.isRefreshing }
            delay(30)
            assertEquals(4, checkCount.get())

            // 验证刷新失败和连续刷新不会无限延长原有 2 分钟截止时间。
            fakeNowMs.set(0L)
            val deadlineChecks = AtomicInteger(0)
            val delayEntryCount = AtomicInteger(0)
            val initialPollWaiting = CompletableDeferred<Unit>()
            val failedRefreshPollWaiting = CompletableDeferred<Unit>()
            val releaseInitialPoll = CompletableDeferred<Unit>()
            val releaseFailedRefreshPoll = CompletableDeferred<Unit>()
            val releaseSecondRefreshPoll = CompletableDeferred<Unit>()
            dataSource.onCheckLessonActivities = {
                deadlineChecks.incrementAndGet()
                emptyList()
            }
            val secondController = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                clockMillis = { fakeNowMs.get() },
                delayFn = { duration ->
                    when (delayEntryCount.incrementAndGet()) {
                        1 -> {
                            initialPollWaiting.complete(Unit)
                            releaseInitialPoll.await()
                        }
                        2 -> {
                            failedRefreshPollWaiting.complete(Unit)
                            releaseFailedRefreshPoll.await()
                        }
                        else -> {
                            releaseSecondRefreshPoll.await()
                        }
                    }
                    fakeNowMs.addAndGet(duration.inWholeMilliseconds)
                },
                refreshSettleDelay = Duration.ZERO
            )

            secondController.bindSession("userB:1", CourseListSavedState())
            initialPollWaiting.await()

            // 模拟临近 2 分钟截止时先失败刷新：失败后应继续按原 120s 截止续跑轮询并进入等待。
            fakeNowMs.set(110_000L)
            shouldFailRefresh.set(true)
            secondController.refresh()
            awaitCondition { !secondController.uiState.value.isRefreshing }
            failedRefreshPollWaiting.await()

            // 再于 115s 执行空刷新：先取消旧轮询，再放行新轮询，避免旧轮询抢先推进时钟。
            fakeNowMs.set(115_000L)
            shouldFailRefresh.set(false)
            secondController.refresh()
            releaseSecondRefreshPoll.complete(Unit)

            // 115s 刷新查 1 次，之后等待 5s 在 120s 做最后 1 次检查并停止。
            awaitCondition { fakeNowMs.get() == 120_000L && deadlineChecks.get() == 3 }
            delay(30)
            assertEquals(3, deadlineChecks.get())
            assertEquals(120_000L, fakeNowMs.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun initialPollWaitsForCourseLoadWithoutCacheSoNameMatchedLessonsAreNotMissed() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val releaseInitialLoad = CompletableDeferred<List<ChaoxingCourseEntity>>()
            val observedCourseSizes = mutableListOf<Int>()
            val dataSource = FakeDataSource().apply {
                onFetchCourses = { releaseInitialLoad.await() }
                onCheckLessonActivities = { courses ->
                    observedCourseSizes.add(courses.size)
                    if (courses.isEmpty()) {
                        listOf(recommendActivity(1))
                    } else {
                        listOf(recommendActivity(1), recommendActivity(2))
                    }
                }
            }
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                delayFn = { CompletableDeferred<Unit>().await() },
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())
            delay(40)
            // 初次课程加载未结束前不应提前用空列表触发课表轮询。
            assertTrue(observedCourseSizes.isEmpty())

            releaseInitialLoad.complete(listOf(course(1, "课程A"), course(2, "课程B")))
            awaitCondition { controller.uiState.value.lessonSignActivities.size == 2 }
            assertEquals(listOf(2), observedCourseSizes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rapidDoubleTapTogglePreferredComputesDirectionInsideMutex() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val firstWriteStarted = CompletableDeferred<Unit>()
            val releaseFirstWrite = CompletableDeferred<Unit>()
            val operations = mutableListOf<String>()
            val courseA = course(1, "课程A")
            val courseB1 = course(2, "课程B").copy(courseId = 20L)
            val courseB2 = course(3, "课程B").copy(courseId = 20L)

            val dataSource = object : CourseListDataSource {
                var preferred = emptySet<Int>()
                override suspend fun readPreferences() = CoursePreferencesSnapshot(preferred, false)
                override suspend fun addPreferredClassIds(classIds: Collection<Int>): Set<Int> {
                    operations.add("add")
                    if (operations.size == 1) {
                        firstWriteStarted.complete(Unit)
                        releaseFirstWrite.await()
                    }
                    preferred = preferred + classIds
                    return preferred
                }

                override suspend fun removePreferredClassIds(classIds: Collection<Int>): Set<Int> {
                    operations.add("remove")
                    preferred = preferred - classIds.toSet()
                    return preferred
                }

                override suspend fun markCaptchaAutoResolveTipRead() {}
                override suspend fun fetchAllCourses() = listOf(courseA, courseB1, courseB2)
                override suspend fun refreshLessonScheduleIfNeeded() {}
                override suspend fun refreshIMGroupClassIds(courses: List<ChaoxingCourseEntity>) {}
                override suspend fun checkLessonSignActivities(courses: List<ChaoxingCourseEntity>) =
                    emptyList<RecommendActivityEntity>()
            }

            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = {},
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                delayFn = { CompletableDeferred<Unit>().await() },
                refreshSettleDelay = Duration.ZERO
            )

            controller.bindSession("userA:1", CourseListSavedState())
            awaitCondition { controller.uiState.value.courses.size == 3 }

            val staleUnstarredGroup = CourseGroupItem(listOf(courseB1, courseB2), isPreferred = false)
            controller.togglePreferred(staleUnstarredGroup)
            firstWriteStarted.await()
            // 第一次写入未完成时连点第二次，传入的仍是旧快照 isPreferred=false。
            controller.togglePreferred(staleUnstarredGroup)
            releaseFirstWrite.complete(Unit)

            awaitCondition { operations.size == 2 && controller.uiState.value.preferredClassIds.isEmpty() }
            assertEquals(listOf("add", "remove"), operations)
            assertTrue(dataSource.preferred.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun restoringCachedCoursesReordersOnlyWhenPersistedPreferredSetChanges() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val courseA = course(1, "A")
            val courseB = course(2, "B")
            val courseC = course(3, "C")
            val dataSource = FakeDataSource().apply {
                preferences = CoursePreferencesSnapshot(
                    preferredClassIds = setOf(2),
                    isCaptchaAutoResolveTipVisible = false
                )
                onCheckLessonActivities = { emptyList() }
            }
            var latestSavedState = CourseListSavedState()
            val controller = CourseListController(
                scope = scope,
                dataSource = dataSource,
                onSavedStateChange = { latestSavedState = it },
                onError = { _, _ -> },
                ioDispatcher = Dispatchers.Default,
                delayFn = { CompletableDeferred<Unit>().await() },
                refreshSettleDelay = Duration.ZERO
            )

            // 缓存里无星标，持久化已将 B(2) 星标，恢复后应同步重排为 [B, A, C]。
            controller.bindSession(
                cacheKey = "userA:1",
                restoredState = CourseListSavedState(
                    cacheKey = "userA:1",
                    courses = listOf(courseA, courseB, courseC),
                    preferredClassIds = emptySet()
                )
            )
            awaitCondition { controller.uiState.value.preferredClassIds == setOf(2) }
            assertEquals(listOf(2, 1, 3), controller.uiState.value.courses.map { it.classId })
            assertEquals(listOf(2, 1, 3), latestSavedState.courses.map { it.classId })

            // 星标集合未变化时，保留缓存里已有的同优先级顺序（例如 [C, B, A] 且 B、C 均星标）。
            dataSource.preferences = CoursePreferencesSnapshot(
                preferredClassIds = setOf(2, 3),
                isCaptchaAutoResolveTipVisible = true
            )
            controller.bindSession(
                cacheKey = "userA:1",
                restoredState = CourseListSavedState(
                    cacheKey = "userA:1",
                    courses = listOf(courseC, courseB, courseA),
                    preferredClassIds = setOf(2, 3)
                )
            )
            awaitCondition { controller.uiState.value.isCaptchaAutoResolveTipVisible }
            assertEquals(listOf(3, 2, 1), controller.uiState.value.courses.map { it.classId })
        } finally {
            scope.cancel()
        }
    }
}
