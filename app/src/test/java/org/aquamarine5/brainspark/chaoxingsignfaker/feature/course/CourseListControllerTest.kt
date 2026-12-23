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
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.RecommendActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.QRCodeSignDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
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
        destination = CompletableDeferred(
            QRCodeSignDestination(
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
}
