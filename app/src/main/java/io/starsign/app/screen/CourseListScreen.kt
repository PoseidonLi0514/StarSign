/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.screen

import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import io.starsign.app.R
import io.starsign.app.api.ChaoxingCourseHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingIMHelper
import io.starsign.app.api.ChaoxingLessonHelper
import io.starsign.app.api.CourseListFetchResult
import io.starsign.app.feature.sign.predictedSignIconRes
import io.starsign.app.components.CenterCircularProgressIndicator
import io.starsign.app.components.CourseInfoColumnCard
import io.starsign.app.components.NetworkExceptionComponent
import io.starsign.app.data.course.CoursePreferencesSnapshot
import io.starsign.app.data.course.CourseRepository
import io.starsign.app.entity.ChaoxingCourseEntity
import io.starsign.app.entity.RecommendActivityEntity
import io.starsign.app.entity.SignDestination
import io.starsign.app.feature.course.CaptchaAutoResolveTipCard
import io.starsign.app.feature.course.CourseListController
import io.starsign.app.feature.course.CourseListDataSource
import io.starsign.app.feature.course.CourseListSavedState
import io.starsign.app.feature.course.CourseListSavedStateSaver
import io.starsign.app.feature.course.CourseOrder
import io.starsign.app.feature.course.CourseQRCodeScanOverlay
import io.starsign.app.feature.course.CourseQuickActionsRow
import io.starsign.app.feature.course.CourseSearchBar
import io.starsign.app.feature.course.SignActivityPromptCard
import io.starsign.app.feature.course.SignActivityPromptItem
import io.starsign.app.utilities.LocalImageLoader
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.snackbarReport
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
data class CourseListDestination(
    val isCloneSession: Boolean = false
)

@Serializable
object SignGraphDestination

private enum class CourseListBodyMode {
    LOADING,
    FAILURE,
    EMPTY,
    CONTENT
}

@Composable
fun CourseListScreen(
    destination: CourseListDestination,
    navToDetailDestination: (CourseDetailDestination) -> Unit,
    navToSignActivityDestination: (SignDestination) -> Unit,
    navToLoginDestination: () -> Unit,
    navToGroupDestination: (isCloneSession: Boolean) -> Unit,
    onExitCloneSession: () -> Unit = navToLoginDestination,
) {
    val imageLoader = LocalImageLoader.current
    val hapticFeedback = LocalHapticFeedback.current
    val context = LocalContext.current
    val snackbarHost = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()

    val cloneClient by ChaoxingHttpClient.cloneInstanceFlow.collectAsState()
    val activeClient = if (destination.isCloneSession && cloneClient != null) {
        cloneClient
    } else {
        ChaoxingHttpClient.instance
    }
    val activeConfiguredFid = activeClient?.configuredFidFlow?.collectAsState()?.value
    val courseCacheKey = "${activeClient?.phoneNumber}:$activeConfiguredFid"

    val savedState = rememberSaveable(stateSaver = CourseListSavedStateSaver) {
        mutableStateOf(CourseListSavedState(cacheKey = courseCacheKey))
    }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isQRCodeScanning by remember { mutableStateOf(false) }

    val latestIsCloneSession by rememberUpdatedState(destination.isCloneSession)
    val latestNavToLogin by rememberUpdatedState(navToLoginDestination)
    val latestOnExitCloneSession by rememberUpdatedState(onExitCloneSession)
    val latestHapticFeedback by rememberUpdatedState(hapticFeedback)

    val courseRepository = remember(context) {
        CourseRepository(context.applicationContext.chaoxingDataStore)
    }
    val controller = remember(coroutineScope, context, courseRepository) {
        val appContext = context.applicationContext
        val dataSource = object : CourseListDataSource {
            override suspend fun readPreferences(): CoursePreferencesSnapshot =
                courseRepository.readPreferencesSnapshot()

            override suspend fun addPreferredClassIds(classIds: Collection<Int>): Set<Int> =
                courseRepository.addPreferredClassIds(classIds)

            override suspend fun removePreferredClassIds(classIds: Collection<Int>): Set<Int> =
                courseRepository.removePreferredClassIds(classIds)

            override suspend fun markCaptchaAutoResolveTipRead() =
                courseRepository.markCaptchaAutoResolveTipRead()

            override suspend fun fetchAllCourses(): List<ChaoxingCourseEntity>? {
                val isClone = latestIsCloneSession
                val httpClient = ChaoxingHttpClient.getClientInstanceOrClone(isClone) ?: return null
                return when (
                    val result = ChaoxingCourseHelper.fetchCoursesWithRelogin(
                        httpClient,
                        appContext,
                        isClone
                    )
                ) {
                    is CourseListFetchResult.Success -> {
                        val existingClassIds = result.courses.map { it.classId }.toSet()
                        val customClasses = ChaoxingIMHelper.fetchCustomClassCourses(
                            httpClient = httpClient,
                            existingClassIds = existingClassIds,
                            isCloneSession = isClone
                        )
                        result.courses + customClasses
                    }
                    is CourseListFetchResult.SessionExpired -> {
                        withContext(Dispatchers.Main) {
                            if (isClone) {
                                ChaoxingHttpClient.exitCloning()
                                Toast.makeText(
                                    appContext,
                                    "克隆账号：${result.message}，已退出克隆登录",
                                    Toast.LENGTH_LONG
                                ).show()
                                latestOnExitCloneSession()
                            } else {
                                Toast.makeText(
                                    appContext,
                                    result.message,
                                    if (result.isLongNotice) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                                ).show()
                                latestNavToLogin()
                            }
                        }
                        null
                    }
                }
            }

            override suspend fun refreshLessonScheduleIfNeeded() {
                val schedule = courseRepository.readClassSchedule()
                val shouldRefresh = schedule.lastFetchTimestamp +
                    ChaoxingLessonHelper.LESSONS_CACHE_INTERVAL < System.currentTimeMillis() ||
                    schedule.lessonsList.isEmpty()
                if (shouldRefresh) {
                    ChaoxingHttpClient.getClientInstanceOrClone(latestIsCloneSession)
                        ?.let { ChaoxingLessonHelper.refreshLessons(it, appContext) }
                }
            }

            override suspend fun refreshIMGroupClassIds(courses: List<ChaoxingCourseEntity>) {
                val isClone = latestIsCloneSession
                val httpClient = ChaoxingHttpClient.getClientInstanceOrClone(isClone) ?: return
                ChaoxingIMHelper.refreshIMGroupClassIds(
                    context = appContext,
                    courses = courses,
                    httpClient = httpClient,
                    isCloneSession = isClone
                )
            }

            override suspend fun checkLessonSignActivities(
                courses: List<ChaoxingCourseEntity>
            ): List<RecommendActivityEntity>? {
                val httpClient =
                    ChaoxingHttpClient.getClientInstanceOrClone(latestIsCloneSession) ?: return null
                return ChaoxingLessonHelper.checkCurrentLessonSignActivities(
                    httpClient,
                    appContext,
                    courses
                )
            }
        }
        CourseListController(
            scope = coroutineScope,
            dataSource = dataSource,
            onSavedStateChange = { updated -> savedState.value = updated },
            onError = { message, throwable ->
                throwable.snackbarReport(
                    snackbarHost,
                    coroutineScope,
                    message,
                    latestHapticFeedback
                )
            }
        )
    }

    LaunchedEffect(courseCacheKey) {
        controller.bindSession(courseCacheKey, savedState.value)
    }
    DisposableEffect(controller) {
        onDispose {
            controller.cancelAll()
        }
    }

    val uiState by controller.uiState.collectAsState()
    val activityTimeFormatter = remember {
        DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
    }
    val groupedCourses = remember(uiState.courses, uiState.preferredClassIds, searchQuery) {
        CourseOrder.filterAndGroupCourses(
            courses = uiState.courses,
            preferredClassIds = uiState.preferredClassIds,
            query = searchQuery
        )
    }
    val bodyMode = when {
        uiState.courses.isNotEmpty() -> CourseListBodyMode.CONTENT
        uiState.isInitialLoading -> CourseListBodyMode.LOADING
        uiState.loadFailure != null -> CourseListBodyMode.FAILURE
        else -> CourseListBodyMode.EMPTY
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(16.dp, 0.dp, 16.dp, 0.dp)) {
            Crossfade(targetState = bodyMode) { mode ->
                when (mode) {
                    CourseListBodyMode.CONTENT -> {
                        var debouncePreviousTime by remember { mutableLongStateOf(0L) }
                        PullToRefreshBox(
                            isRefreshing = uiState.isRefreshing,
                            onRefresh = { controller.refresh() }
                        ) {
                            LazyColumn(modifier = Modifier.fillMaxSize()) {
                                item {
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                item {
                                    CourseQuickActionsRow(
                                        onOpenGroupList = {
                                            navToGroupDestination(destination.isCloneSession)
                                        },
                                        onOpenQRCodeScanner = {
                                            isQRCodeScanning = true
                                        }
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                                item {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = uiState.imSignReminders.isNotEmpty(),
                                        enter = fadeIn() + slideInVertically(),
                                        modifier = Modifier.padding(bottom = 8.dp)
                                    ) {
                                        SignActivityPromptCard(
                                            title = "根据 IM 实时通知发现的签到提醒：",
                                            items = uiState.imSignReminders.map { item ->
                                                SignActivityPromptItem(
                                                    className = item.courseName,
                                                    timeText = item.startTimeTitle,
                                                    activityName = item.title,
                                                    iconRes = predictedSignIconRes(
                                                        item.activeTypeName
                                                    ),
                                                    target = item.signTarget
                                                )
                                            },
                                            onNavigateToSignActivity = navToSignActivityDestination
                                        )
                                    }
                                }
                                item {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = uiState.lessonSignActivities.isNotEmpty(),
                                        enter = fadeIn() + slideInVertically(),
                                        modifier = Modifier.padding(bottom = 8.dp)
                                    ) {
                                        SignActivityPromptCard(
                                            title = "根据当前课表推断的签到事件：",
                                            items = uiState.lessonSignActivities.map { item ->
                                                SignActivityPromptItem(
                                                    className = item.className,
                                                    timeText = activityTimeFormatter.format(
                                                        Instant.ofEpochMilli(item.startTime)
                                                    ),
                                                    activityName = item.activityName,
                                                    iconRes = null,
                                                    target = item.signTarget
                                                )
                                            },
                                            onNavigateToSignActivity = navToSignActivityDestination
                                        )
                                    }
                                }
                                item {
                                    CaptchaAutoResolveTipCard(
                                        isVisible = uiState.isCaptchaAutoResolveTipVisible,
                                        onDismiss = { controller.dismissCaptchaAutoResolveTip() }
                                    )
                                }
                                stickyHeader(key = "course_search") {
                                    CourseSearchBar(
                                        query = searchQuery,
                                        onQueryChange = { searchQuery = it }
                                    )
                                }
                                if (searchQuery.isNotBlank() && groupedCourses.isEmpty()) {
                                    item {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(vertical = 24.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Icon(
                                                painterResource(R.drawable.ic_circle_question_mark),
                                                null
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text("没有找到与“$searchQuery”匹配的课程")
                                        }
                                    }
                                }
                                item {
                                    Spacer(modifier = Modifier.height(5.dp))
                                }
                                items(
                                    items = groupedCourses,
                                    key = { it.key }
                                ) { group ->
                                    Column(
                                        modifier = Modifier.animateItem(
                                            placementSpec = spring(
                                                stiffness = Spring.StiffnessMediumLow,
                                                visibilityThreshold = IntOffset.VisibilityThreshold
                                            ),
                                            fadeInSpec = spring(stiffness = Spring.StiffnessMedium),
                                            fadeOutSpec = spring(stiffness = Spring.StiffnessMedium)
                                        )
                                    ) {
                                        CourseInfoColumnCard(
                                            course = group.primary,
                                            imageLoader = imageLoader,
                                            isPreferred = group.isPreferred,
                                            mergedCount = group.mergedCount,
                                            mergedClassIds = group.classIds,
                                            onPreferredClick = {
                                                hapticFeedback.performHapticFeedback(
                                                    HapticFeedbackType.ContextClick
                                                )
                                                controller.togglePreferred(group)
                                            }
                                        ) {
                                            val currentTime = System.currentTimeMillis()
                                            if (currentTime - debouncePreviousTime < 1000) {
                                                return@CourseInfoColumnCard
                                            }
                                            debouncePreviousTime = currentTime
                                            hapticFeedback.performHapticFeedback(
                                                HapticFeedbackType.ContextClick
                                            )
                                            navToDetailDestination(CourseDetailDestination(group.courses))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    CourseListBodyMode.LOADING -> {
                        CenterCircularProgressIndicator()
                    }

                    CourseListBodyMode.FAILURE -> {
                        val error = uiState.loadFailure ?: return@Crossfade
                        NetworkExceptionComponent(error) {
                            controller.retryInitialLoad()
                        }
                    }

                    CourseListBodyMode.EMPTY -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(painterResource(R.drawable.ic_circle_question_mark), null)
                                Text("暂无课程，请检查登录的学习通账号是否正确。")
                            }
                        }
                    }
                }
            }
        }

        CourseQRCodeScanOverlay(
            isVisible = isQRCodeScanning,
            isCloneSession = destination.isCloneSession,
            onClose = { isQRCodeScanning = false },
            onNavigateToSignActivity = navToSignActivityDestination
        )
    }
}
