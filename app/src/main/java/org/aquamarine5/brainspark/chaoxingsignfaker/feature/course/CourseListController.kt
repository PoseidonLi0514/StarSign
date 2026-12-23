/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.course

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.aquamarine5.brainspark.chaoxingsignfaker.data.course.CoursePreferencesSnapshot
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.RecommendActivityEntity
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal val LESSON_SIGN_ACTIVITIES_POLL_INTERVAL: Duration = 5.seconds
internal val LESSON_SIGN_ACTIVITIES_POLL_TIMEOUT: Duration = 2.minutes
internal val REFRESH_INDICATOR_SETTLE_DELAY: Duration = 500.milliseconds

/**
 * 课程列表页的异步数据边界，便于任务控制器独立管理生命周期与编写纯 JVM 单元测试。
 */
interface CourseListDataSource {
    suspend fun readPreferences(): CoursePreferencesSnapshot
    suspend fun addPreferredClassIds(classIds: Collection<Int>): Set<Int>
    suspend fun removePreferredClassIds(classIds: Collection<Int>): Set<Int>
    suspend fun markCaptchaAutoResolveTipRead()
    suspend fun fetchAllCourses(): List<ChaoxingCourseEntity>?
    suspend fun refreshLessonScheduleIfNeeded()
    suspend fun refreshIMGroupClassIds(courses: List<ChaoxingCourseEntity>)
    suspend fun checkLessonSignActivities(
        courses: List<ChaoxingCourseEntity>
    ): List<RecommendActivityEntity>?
}

/**
 * 统一管理课程列表初次加载、下拉刷新、失败重试、课表刷新、课表签到轮询与提醒的任务生命周期。
 *
 * - 每个子任务拥有明确的单实例 Job 槽位，避免连续刷新或旋转产生并行轮询；
 * - 切换 courseCacheKey 或离开页面时取消所有旧任务并递增 sessionEpoch，防止迟到结果覆盖新列表。
 */
class CourseListController(
    private val scope: CoroutineScope,
    private val dataSource: CourseListDataSource,
    private val onSavedStateChange: (CourseListSavedState) -> Unit,
    private val onError: (message: String, throwable: Throwable) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val delayFn: suspend (Duration) -> Unit = { duration -> delay(duration) },
    private val pollInterval: Duration = LESSON_SIGN_ACTIVITIES_POLL_INTERVAL,
    private val pollTimeout: Duration = LESSON_SIGN_ACTIVITIES_POLL_TIMEOUT,
    private val refreshSettleDelay: Duration = REFRESH_INDICATOR_SETTLE_DELAY
) {
    private val _uiState = MutableStateFlow(CourseListUiState())
    val uiState: StateFlow<CourseListUiState> = _uiState.asStateFlow()

    private val preferredWriteMutex = Mutex()

    private var activeCacheKey: String = ""
    private var sessionEpoch: Long = 0L
    private var courseLoadGeneration: Long = 0L
    private var lessonPollGeneration: Long = 0L

    private var courseLoadJob: Job? = null
    private var lessonScheduleJob: Job? = null
    private var lessonPollJob: Job? = null
    private var imGroupRefreshJob: Job? = null
    private var imReminderJob: Job? = null
    private var preferredSyncJob: Job? = null

    /**
     * 当页面首次进入或账号/学校/克隆状态（courseCacheKey）变化时调用，取消旧会话任务并启动新会话任务。
     */
    fun bindSession(cacheKey: String, restoredState: CourseListSavedState) {
        cancelSessionJobs()
        sessionEpoch += 1L
        courseLoadGeneration += 1L
        lessonPollGeneration += 1L
        activeCacheKey = cacheKey
        val epoch = sessionEpoch

        val canReuseSavedCourses =
            restoredState.cacheKey == cacheKey && restoredState.courses.isNotEmpty()
        if (canReuseSavedCourses) {
            _uiState.value = CourseListUiState(
                courses = restoredState.courses,
                preferredClassIds = restoredState.preferredClassIds,
                isInitialLoading = false,
                isRefreshing = false,
                loadFailure = null
            )
            startPreferencesSync(epoch)
            startLessonScheduleRefresh(epoch)
            startLessonActivityPolling(epoch)
        } else {
            val emptySavedState = CourseListSavedState(cacheKey = cacheKey)
            _uiState.value = CourseListUiState(isInitialLoading = true)
            onSavedStateChange(emptySavedState)
            startLessonScheduleRefresh(epoch)
            startInitialCourseLoad(epoch)
            startLessonActivityPolling(epoch)
        }
    }

    /**
     * 下拉刷新：取消前一次未完成的加载与轮询任务，拉取最新课程并同步检查一次课表签到活动。
     */
    fun refresh() {
        val epoch = sessionEpoch
        if (epoch == 0L) return

        courseLoadJob?.cancel()
        lessonPollJob?.cancel()
        courseLoadGeneration += 1L
        lessonPollGeneration += 1L
        val loadGen = courseLoadGeneration
        val pollGen = lessonPollGeneration

        _uiState.update { it.copy(isRefreshing = true) }
        courseLoadJob = scope.launch {
            try {
                runCatching {
                    val fetchedCourses = withContext(ioDispatcher) {
                        dataSource.fetchAllCourses()
                    }
                    if (!isCurrentCourseLoad(epoch, loadGen)) return@runCatching
                    val orderedCourses = if (fetchedCourses != null) {
                        val preferred = _uiState.value.preferredClassIds
                        val sorted = CourseOrder.orderInitialCourses(fetchedCourses, preferred)
                        _uiState.update {
                            it.copy(
                                courses = sorted,
                                isInitialLoading = false,
                                loadFailure = null
                            )
                        }
                        publishSavedState()
                        sorted
                    } else {
                        _uiState.value.courses
                    }

                    val fetchedActivities = withContext(ioDispatcher) {
                        dataSource.checkLessonSignActivities(orderedCourses)
                    }
                    if (!isCurrentLessonPoll(epoch, pollGen)) return@runCatching
                    if (fetchedActivities != null) {
                        _uiState.update { it.copy(lessonSignActivities = fetchedActivities) }
                    }
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    if (isCurrentCourseLoad(epoch, loadGen)) {
                        _uiState.update {
                            it.copy(
                                isInitialLoading = false,
                                loadFailure = if (it.courses.isEmpty()) throwable else it.loadFailure
                            )
                        }
                        onError("获取课程列表失败", throwable)
                    }
                }
                if (refreshSettleDelay.isPositive()) {
                    delayFn(refreshSettleDelay)
                }
            } finally {
                if (isCurrentCourseLoad(epoch, loadGen)) {
                    _uiState.update { it.copy(isRefreshing = false) }
                }
            }
        }
    }

    /**
     * 空列表失败态重试：重置失败状态并重新加载课程与课表活动。
     */
    fun retryInitialLoad() {
        val epoch = sessionEpoch
        if (epoch == 0L) return

        courseLoadJob?.cancel()
        lessonPollJob?.cancel()
        courseLoadGeneration += 1L
        lessonPollGeneration += 1L
        val loadGen = courseLoadGeneration
        val pollGen = lessonPollGeneration

        _uiState.update { it.copy(isInitialLoading = true, loadFailure = null) }
        launchCourseLoad(
            epoch = epoch,
            loadGen = loadGen,
            pollGenForImmediateCheck = pollGen,
            shouldRefreshIMGroups = false
        )
    }

    /**
     * 切换课程组星标：由控制器串行落库并基于最新快照重排列表，卡片本身不修改状态。
     */
    fun togglePreferred(group: CourseGroupItem) {
        val epoch = sessionEpoch
        if (epoch == 0L) return
        val shouldStar = !group.isPreferred
        val targetClassIds = group.classIdSet
        preferredSyncJob?.cancel()

        scope.launch {
            preferredWriteMutex.withLock {
                if (!isCurrentSession(epoch)) return@withLock
                runCatching {
                    val updatedPreferred = withContext(ioDispatcher) {
                        if (shouldStar) {
                            dataSource.addPreferredClassIds(targetClassIds)
                        } else {
                            dataSource.removePreferredClassIds(targetClassIds)
                        }
                    }
                    if (!isCurrentSession(epoch)) return@runCatching
                    _uiState.update { current ->
                        val reordered = if (shouldStar) {
                            CourseOrder.pinPreferredGroup(
                                courses = current.courses,
                                targetClassIds = targetClassIds,
                                preferredClassIds = updatedPreferred
                            )
                        } else {
                            CourseOrder.unstarGroup(
                                courses = current.courses,
                                targetClassIds = targetClassIds,
                                remainingPreferredClassIds = updatedPreferred
                            )
                        }
                        current.copy(
                            courses = reordered,
                            preferredClassIds = updatedPreferred
                        )
                    }
                    publishSavedState()
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    if (isCurrentSession(epoch)) {
                        onError("更新星标课程失败", throwable)
                    }
                }
            }
        }
    }

    fun dismissCaptchaAutoResolveTip() {
        val epoch = sessionEpoch
        _uiState.update { it.copy(isCaptchaAutoResolveTipVisible = false) }
        scope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    dataSource.markCaptchaAutoResolveTipRead()
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                if (isCurrentSession(epoch)) {
                    onError("保存提示状态失败", throwable)
                }
            }
        }
    }

    /**
     * 离开页面或组件销毁时取消所有进行中的异步任务，并令迟到回调失效。
     */
    fun cancelAll() {
        sessionEpoch += 1L
        courseLoadGeneration += 1L
        lessonPollGeneration += 1L
        cancelSessionJobs()
    }

    private fun startPreferencesSync(epoch: Long) {
        preferredSyncJob?.cancel()
        preferredSyncJob = scope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    dataSource.readPreferences()
                }
            }.onSuccess { prefs ->
                if (!isCurrentSession(epoch)) return@onSuccess
                _uiState.update { current ->
                    current.copy(
                        preferredClassIds = prefs.preferredClassIds,
                        isCaptchaAutoResolveTipVisible = prefs.isCaptchaAutoResolveTipVisible
                    )
                }
                publishSavedState()
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }
        }
    }

    private fun startInitialCourseLoad(epoch: Long) {
        launchCourseLoad(
            epoch = epoch,
            loadGen = courseLoadGeneration,
            pollGenForImmediateCheck = null,
            shouldRefreshIMGroups = true
        )
    }

    private fun launchCourseLoad(
        epoch: Long,
        loadGen: Long,
        pollGenForImmediateCheck: Long?,
        shouldRefreshIMGroups: Boolean
    ) {
        courseLoadJob?.cancel()
        courseLoadJob = scope.launch {
            runCatching {
                val preferences = withContext(ioDispatcher) {
                    dataSource.readPreferences()
                }
                if (!isCurrentCourseLoad(epoch, loadGen)) return@runCatching
                _uiState.update {
                    it.copy(
                        preferredClassIds = preferences.preferredClassIds,
                        isCaptchaAutoResolveTipVisible = preferences.isCaptchaAutoResolveTipVisible
                    )
                }

                val fetchedCourses = withContext(ioDispatcher) {
                    dataSource.fetchAllCourses()
                }
                if (!isCurrentCourseLoad(epoch, loadGen)) return@runCatching

                val orderedCourses = if (fetchedCourses != null) {
                    CourseOrder.orderInitialCourses(fetchedCourses, preferences.preferredClassIds)
                } else {
                    emptyList()
                }
                _uiState.update {
                    it.copy(
                        courses = if (fetchedCourses != null) orderedCourses else it.courses,
                        isInitialLoading = false,
                        loadFailure = null
                    )
                }
                if (fetchedCourses != null) {
                    publishSavedState()
                    if (shouldRefreshIMGroups) {
                        startIMGroupRefresh(epoch, orderedCourses)
                    }
                }

                if (pollGenForImmediateCheck != null) {
                    val fetchedActivities = withContext(ioDispatcher) {
                        dataSource.checkLessonSignActivities(orderedCourses)
                    }
                    if (!isCurrentLessonPoll(epoch, pollGenForImmediateCheck)) return@runCatching
                    if (fetchedActivities != null) {
                        _uiState.update { it.copy(lessonSignActivities = fetchedActivities) }
                    }
                    if (fetchedActivities.isNullOrEmpty() && isCurrentSession(epoch)) {
                        startLessonActivityPolling(epoch)
                    }
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                if (isCurrentCourseLoad(epoch, loadGen)) {
                    _uiState.update {
                        it.copy(
                            isInitialLoading = false,
                            loadFailure = throwable
                        )
                    }
                    onError("获取课程列表失败", throwable)
                }
            }
        }
    }

    private fun startLessonScheduleRefresh(epoch: Long) {
        lessonScheduleJob?.cancel()
        lessonScheduleJob = scope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    dataSource.refreshLessonScheduleIfNeeded()
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                if (isCurrentSession(epoch)) {
                    onError("刷新课表失败", throwable)
                }
            }
        }
    }

    private fun startIMGroupRefresh(epoch: Long, courses: List<ChaoxingCourseEntity>) {
        imGroupRefreshJob?.cancel()
        imGroupRefreshJob = scope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    dataSource.refreshIMGroupClassIds(courses)
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }
        }
    }

    /**
     * 单一课表签到活动轮询任务：每 5 秒检测一次，最多持续 2 分钟，检测到非空活动或超限时自动终止。
     */
    private fun startLessonActivityPolling(epoch: Long) {
        lessonPollJob?.cancel()
        lessonPollGeneration += 1L
        val pollGen = lessonPollGeneration

        lessonPollJob = scope.launch {
            runCatching {
                val deadlineTimestamp = clockMillis() + pollTimeout.inWholeMilliseconds
                while (isCurrentLessonPoll(epoch, pollGen)) {
                    val coursesSnapshot = _uiState.value.courses
                    val fetchedActivities = withContext(ioDispatcher) {
                        dataSource.checkLessonSignActivities(coursesSnapshot)
                    } ?: break
                    if (!isCurrentLessonPoll(epoch, pollGen)) break
                    _uiState.update { it.copy(lessonSignActivities = fetchedActivities) }
                    if (fetchedActivities.isNotEmpty()) break
                    if (clockMillis() >= deadlineTimestamp) break
                    delayFn(pollInterval)
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                if (isCurrentLessonPoll(epoch, pollGen)) {
                    onError("检测课表签到事件失败", throwable)
                }
            }
        }
    }

    private fun cancelSessionJobs() {
        courseLoadJob?.cancel()
        courseLoadJob = null
        lessonScheduleJob?.cancel()
        lessonScheduleJob = null
        lessonPollJob?.cancel()
        lessonPollJob = null
        imGroupRefreshJob?.cancel()
        imGroupRefreshJob = null
        imReminderJob?.cancel()
        imReminderJob = null
        preferredSyncJob?.cancel()
        preferredSyncJob = null
    }

    private fun isCurrentSession(epoch: Long): Boolean = epoch == sessionEpoch

    private fun isCurrentCourseLoad(epoch: Long, generation: Long): Boolean =
        epoch == sessionEpoch && generation == courseLoadGeneration

    private fun isCurrentLessonPoll(epoch: Long, generation: Long): Boolean =
        epoch == sessionEpoch && generation == lessonPollGeneration

    private fun publishSavedState() {
        val current = _uiState.value
        onSavedStateChange(
            CourseListSavedState(
                cacheKey = activeCacheKey,
                courses = current.courses,
                preferredClassIds = current.preferredClassIds
            )
        )
    }
}
