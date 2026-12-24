/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.shell

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.OkHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.components.AppUpdateDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CenterCircularProgressIndicator
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CloneSessionTips
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.AppPreferences
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.SettingsRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.navigation.AppNavHost
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.CourseListDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.LoginDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.OtherUserDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.SettingDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.SignGraphDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.WelcomeDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.StarSignTheme
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalImageLoader
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.logUnexpectedError
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.toastReport

/**
 * StarSign 应用顶层组合根：装配主题、偏好、图片加载器、启动分支、自动更新提示、底栏、克隆提示与外部事件消费。
 */
@Composable
fun StarSignApp(
    settingsRepository: SettingsRepository,
    pendingExternalEvents: List<AppExternalEvent>,
    onConsumeExternalEvent: (Long) -> Unit,
    onFinishAffinity: () -> Unit
) {
    val applicationContext = LocalContext.current.applicationContext
    val hapticFeedback = LocalHapticFeedback.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val appPreferences by remember(settingsRepository) {
        settingsRepository.preferences
    }.collectAsState(initial = AppPreferences())

    var startupOutcome by remember { mutableStateOf<AppStartupOutcome?>(null) }
    // 将自动更新检查完成态与待展示清单统一交由 rememberSaveable 保存，避免旋转取消请求后永不重查或绕过强更弹窗。
    var autoUpdateState by rememberSaveable(stateSaver = StartupAutoUpdateStateSaver) {
        mutableStateOf(StartupAutoUpdateState())
    }
    var pendingExternalQueryTipsEventId by remember { mutableStateOf<Long?>(null) }

    val startDestination = startupOutcome?.startDestination

    LaunchedEffect(Unit) {
        ChaoxingHttpClient.warningMessages.collect { message ->
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(Unit) {
        val outcome = initializeAppStartup(
            applicationContext = applicationContext,
            settingsRepository = settingsRepository
        )
        outcome.errorToastMessage?.let { message ->
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
        startupOutcome = outcome
    }

    LaunchedEffect(startDestination) {
        if (shouldEnterAutoUpdateGate(autoUpdateState.isCheckCompleted, startDestination)) {
            val updateInfo = checkStartupAutoUpdate(
                applicationContext = applicationContext,
                settingsRepository = settingsRepository
            )
            // 仅在检查正常完成后置位，若因配置变更被协程取消则保持 false 以便重建后恢复检查。
            autoUpdateState = StartupAutoUpdateState(
                isCheckCompleted = true,
                pendingUpdate = updateInfo
            )
        }
        val loginDestination = startDestination as? LoginDestination ?: return@LaunchedEffect
        if (ChaoxingHttpClient.instance != null) return@LaunchedEffect
        if (navController.currentBackStackEntry?.destination?.hasRoute(LoginDestination::class) == true) {
            return@LaunchedEffect
        }
        runCatching {
            navController.navigate(loginDestination) {
                popUpTo(navController.graph.id) { inclusive = true }
            }
        }.onFailure {
            it.logUnexpectedError()
        }
    }

    val imageLoader = remember(applicationContext) {
        ImageLoader.Builder(applicationContext).components {
            add(
                OkHttpNetworkFetcherFactory(
                    callFactory = {
                        ChaoxingHttpClient.instance?.okHttpClient ?: OkHttpClient()
                    }
                )
            )
        }.diskCache {
            DiskCache.Builder()
                .directory(applicationContext.cacheDir.resolve("image_cache"))
                .maxSizePercent(0.02)
                .build()
        }.crossfade(true).build()
    }

    StarSignTheme(dynamicColor = appPreferences.isUseDynamicColor) {
        CompositionLocalProvider(
            LocalSnackbarHostState provides snackbarHostState,
            LocalImageLoader provides imageLoader,
            LocalAppPreferences provides appPreferences
        ) {
            autoUpdateState.pendingUpdate?.let { updateInfo ->
                AppUpdateDialog(
                    updateInfo = updateInfo,
                    onDismiss = {
                        autoUpdateState = autoUpdateState.copy(pendingUpdate = null)
                    }
                )
            }
            Scaffold(
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.zIndex(9999f)
                    )
                },
                bottomBar = {
                    StarSignBottomBar(
                        navController = navController,
                        isStartupReady = startDestination != null
                    )
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.background)
                        .padding(innerPadding)
                        .fillMaxSize()
                ) {
                    if (startDestination == null) {
                        CenterCircularProgressIndicator(isDelay = false)
                    } else {
                        val coroutineScope = rememberCoroutineScope()
                        val cloneClient by ChaoxingHttpClient.cloneInstanceFlow.collectAsState()
                        val isCloning = cloneClient != null
                        val exitCloneMode = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            ChaoxingHttpClient.exitCloning()
                            snackbarHostState.displaySnackbar("已退出克隆登录", coroutineScope)
                            navController.navigate(CourseListDestination(false)) {
                                popUpTo(navController.graph.id) {
                                    inclusive = true
                                }
                            }
                        }
                        var isExitCloneDialogVisible by remember { mutableStateOf(false) }
                        val navBackStackEntry by navController.currentBackStackEntryAsState()
                        val isInSignGraph =
                            navBackStackEntry?.destination?.hierarchy?.any {
                                it.hasRoute(SignGraphDestination::class)
                            } == true

                        BackHandler(
                            enabled = isCloning &&
                                navBackStackEntry?.destination?.hasRoute(OtherUserDestination::class) == true &&
                                navController.previousBackStackEntry == null
                        ) {
                            isExitCloneDialogVisible = true
                        }

                        Column(modifier = Modifier.fillMaxSize()) {
                            AnimatedVisibility(
                                visible = isCloning && isInSignGraph,
                                enter = slideInVertically(
                                    animationSpec = tween(300),
                                    initialOffsetY = { -it }
                                ) + fadeIn(animationSpec = tween(300)),
                                exit = slideOutVertically(
                                    animationSpec = tween(300),
                                    targetOffsetY = { -it }
                                ) + fadeOut(animationSpec = tween(300))
                            ) {
                                CloneSessionTips(onExitCloning = exitCloneMode)
                            }

                            AppNavHost(
                                navController = navController,
                                startDestination = startDestination,
                                isExternalQueryTipsPending = pendingExternalQueryTipsEventId != null,
                                onExternalQueryTipsConsumed = {
                                    pendingExternalQueryTipsEventId = null
                                }
                            )

                            ExternalEventConsumerEffect(
                                pendingExternalEvents = pendingExternalEvents,
                                startDestination = startDestination,
                                navController = navController,
                                onConsumeExternalEvent = onConsumeExternalEvent,
                                onRequestExternalQuerySettingTips = { eventId ->
                                    pendingExternalQueryTipsEventId = eventId
                                },
                                onClearExternalQuerySettingTips = {
                                    pendingExternalQueryTipsEventId = null
                                }
                            )
                        }

                        if (isExitCloneDialogVisible) {
                            ExitCloneModeDialog(
                                onDismiss = { isExitCloneDialogVisible = false },
                                onConfirmExitClone = {
                                    isExitCloneDialogVisible = false
                                    exitCloneMode()
                                },
                                onCloseApp = {
                                    isExitCloneDialogVisible = false
                                    onFinishAffinity()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExternalEventConsumerEffect(
    pendingExternalEvents: List<AppExternalEvent>,
    startDestination: Any,
    navController: NavHostController,
    onConsumeExternalEvent: (Long) -> Unit,
    onRequestExternalQuerySettingTips: (Long) -> Unit,
    onClearExternalQuerySettingTips: () -> Unit
) {
    val applicationContext = LocalContext.current.applicationContext
    val latestOnConsumeExternalEvent by rememberUpdatedState(onConsumeExternalEvent)
    val latestOnRequestExternalQuerySettingTips by rememberUpdatedState(
        onRequestExternalQuerySettingTips
    )
    val latestOnClearExternalQuerySettingTips by rememberUpdatedState(
        onClearExternalQuerySettingTips
    )
    val nextEvent = pendingExternalEvents.firstOrNull()
    LaunchedEffect(nextEvent?.id, startDestination) {
        val event = nextEvent ?: return@LaunchedEffect
        val isBlockedByAuthScreen = ChaoxingHttpClient.instance == null ||
            (navController.currentBackStackEntry?.destination?.let { current ->
                current.hasRoute(LoginDestination::class) ||
                    current.hasRoute(WelcomeDestination::class)
            } ?: (startDestination is LoginDestination || startDestination is WelcomeDestination))
        handleExternalEvent(
            event = event,
            isBlockedByAuthScreen = isBlockedByAuthScreen,
            onBlockedByAuth = {
                Toast.makeText(applicationContext, "请先登录 StarSign", Toast.LENGTH_SHORT).show()
            },
            onOpenExternalQuerySetting = { eventId ->
                latestOnRequestExternalQuerySettingTips(eventId)
                runCatching {
                    navController.navigate(SettingDestination) {
                        launchSingleTop = true
                    }
                }.onFailure { throwable ->
                    latestOnClearExternalQuerySettingTips()
                    throwable.logUnexpectedError()
                    throwable.printStackTrace()
                }
            },
            resolveSignDestination = { request ->
                resolveExternalSignNavigationTarget(
                    applicationContext = applicationContext,
                    request = request
                )
            },
            onNavigateToSignDestination = { targetDestination ->
                navController.navigate(targetDestination)
            },
            onSignResolveFailure = { throwable ->
                throwable.toastReport(applicationContext, "跳转失败")
            },
            onConsumeEvent = { eventId ->
                latestOnConsumeExternalEvent(eventId)
            }
        )
    }
}

@Composable
private fun ExitCloneModeDialog(
    onDismiss: () -> Unit,
    onConfirmExitClone: () -> Unit,
    onCloseApp: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                painterResource(R.drawable.ic_circle_question_mark),
                contentDescription = null
            )
        },
        title = {
            Text("是否要退出克隆模式？")
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onDismiss()
                    }) {
                        Text("否")
                    }
                    Button(onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onConfirmExitClone()
                    }) {
                        Text("是")
                    }
                }
                TextButton(
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onCloseApp()
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("关闭程序")
                }
            }
        }
    )
}
