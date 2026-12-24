/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.aquamarine5.brainspark.chaoxingsignfaker.BuildConfig
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.components.AppUpdateDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.SettingsRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.AccountSection
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.AppearanceAndPreferencesSection
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.DebugCommandDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.DeveloperSection
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.SettingsAccountInfo
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.SettingsDebugCommand
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.SettingsUiState
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.SignoffConfirmDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings.UpdateSection
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.LocalAppPreferences
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateCheckResult
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateManager
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalImageLoader
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.SignRouteDebugLogger
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.UaHeaderDebugLogger
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.logUnexpectedError
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport

@Serializable
object SettingGraphDestination

@Serializable
object SettingDestination

private const val GITHUB_REPOSITORY_URL = "https://github.com/PoseidonLi0514/StarSign"

@Composable
fun SettingScreen(
    naviToLoginScreen: () -> Unit,
    naviToFavoriteLocationSetting: () -> Unit = {},
    isExternalQueryTipsPending: Boolean = false,
    onExternalQueryTipsConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val imageLoader = LocalImageLoader.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current
    val appPreferences = LocalAppPreferences.current
    val settingsRepository = remember(context) {
        SettingsRepository(context.applicationContext.chaoxingDataStore)
    }

    val cloneClient by ChaoxingHttpClient.cloneInstanceFlow.collectAsState()
    val displayUserEntity =
        (cloneClient ?: ChaoxingHttpClient.instance)?.userEntity
    var isShowSignoffDialog by remember { mutableStateOf(false) }
    var isCommandDialogVisible by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var manualUpdateResult by remember {
        mutableStateOf<AppUpdateCheckResult.UpdateAvailable?>(null)
    }
    var isExternalProviderInformationTipsDialogVisible by remember { mutableStateOf(false) }

    // 消费来自外部 Intent 的一次性设置提示请求，避免重组或返回时重复弹窗。
    LaunchedEffect(isExternalQueryTipsPending) {
        if (isExternalQueryTipsPending) {
            onExternalQueryTipsConsumed()
            isExternalProviderInformationTipsDialogVisible = true
        }
    }

    val uiState = SettingsUiState(
        account = displayUserEntity?.let { SettingsAccountInfo(it.name, it.pic) },
        preferences = appPreferences,
        isCheckingUpdate = isCheckingUpdate,
        isDynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        releaseDate = BuildConfig.releaseDate
    )

    fun launchPreferenceWrite(block: suspend () -> Unit) {
        coroutineScope.launch(Dispatchers.IO) {
            runCatching { block() }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                throwable.logUnexpectedError("SettingScreen")
            }
        }
    }

    manualUpdateResult?.let { updateInfo ->
        AppUpdateDialog(
            updateInfo = updateInfo,
            onDismiss = { manualUpdateResult = null }
        )
    }
    if (isCommandDialogVisible) {
        DebugCommandDialog(
            onDismiss = { isCommandDialogVisible = false },
            onExecuteCommand = { command ->
                when (command) {
                    is SettingsDebugCommand.SetAlwaysForceSign -> {
                        settingsRepository.setAlwaysForceSign(command.isEnabled)
                        "已设置${if (command.isEnabled) "总是强制签到" else "不总是强制签到"}"
                    }
                }
            }
        )
    }
    if (isShowSignoffDialog) {
        SignoffConfirmDialog(
            onDismiss = { isShowSignoffDialog = false },
            onConfirmSignoff = {
                isShowSignoffDialog = false
                coroutineScope.launch {
                    runCatching {
                        ChaoxingHttpClient.cloneInstance = null
                        settingsRepository.clearLoginSession()
                    }.onSuccess {
                        naviToLoginScreen()
                    }.onFailure { throwable ->
                        throwable.snackbarReport(
                            snackbarHostState,
                            coroutineScope,
                            "登出失败：",
                            hapticFeedback
                        )
                    }
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .padding(16.dp, 4.dp, 16.dp, 0.dp)
            .verticalScroll(rememberScrollState())
    ) {
        AccountSection(
            account = uiState.account,
            imageLoader = imageLoader,
            onRequestSignoff = { isShowSignoffDialog = true },
            onNavigateFavoriteLocation = naviToFavoriteLocationSetting
        )
        Spacer(modifier = Modifier.height(8.dp))

        UpdateSection(
            isCheckingUpdate = uiState.isCheckingUpdate,
            versionName = uiState.versionName,
            versionCode = uiState.versionCode,
            releaseDate = uiState.releaseDate,
            onCheckUpdate = {
                if (!AppUpdateManager.isConfigured) {
                    snackbarHostState.displaySnackbar(
                        "当前构建未配置自动更新源（update.baseUrl）",
                        coroutineScope
                    )
                    return@UpdateSection
                }
                isCheckingUpdate = true
                coroutineScope.launch {
                    runCatching {
                        AppUpdateManager.checkForUpdate(
                            context = context,
                            isManual = true
                        )
                    }.onSuccess { result ->
                        isCheckingUpdate = false
                        when (result) {
                            is AppUpdateCheckResult.UpdateAvailable -> {
                                manualUpdateResult = result
                            }

                            is AppUpdateCheckResult.UpToDate -> {
                                snackbarHostState.displaySnackbar(
                                    "当前已是最新版本 v${BuildConfig.VERSION_NAME}",
                                    coroutineScope
                                )
                            }

                            AppUpdateCheckResult.Disabled -> {
                                snackbarHostState.displaySnackbar(
                                    "当前构建未配置自动更新源",
                                    coroutineScope
                                )
                            }

                            is AppUpdateCheckResult.Ignored -> Unit
                        }
                    }.onFailure { throwable ->
                        isCheckingUpdate = false
                        throwable.snackbarReport(
                            snackbarHostState,
                            coroutineScope,
                            "检查更新失败：",
                            hapticFeedback
                        )
                    }
                }
            },
            onOpenRepository = {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, GITHUB_REPOSITORY_URL.toUri())
                    )
                }.onFailure {
                    snackbarHostState.displaySnackbar("无法打开链接", coroutineScope)
                    it.logUnexpectedError()
                }
            },
            onVersionInfoClick = { isCommandDialogVisible = true }
        )

        Column(modifier = Modifier.zIndex(1f)) {
            Spacer(modifier = Modifier.height(8.dp))
            AppearanceAndPreferencesSection(
                preferences = uiState.preferences,
                isDynamicColorSupported = uiState.isDynamicColorSupported,
                isExternalProviderTipsVisible = isExternalProviderInformationTipsDialogVisible,
                onIgnoreConsistentDeviceCodeChange = { checked ->
                    launchPreferenceWrite {
                        settingsRepository.setIgnoreConsistentDeviceCodeComponents(checked)
                    }
                },
                onAllowExternalProviderChange = { checked ->
                    launchPreferenceWrite {
                        settingsRepository.setAllowExternalProviderFetchInformation(checked)
                    }
                },
                onShowExternalProviderTips = {
                    isExternalProviderInformationTipsDialogVisible = true
                },
                onDismissExternalProviderTips = {
                    isExternalProviderInformationTipsDialogVisible = false
                },
                onAutoCheckUpdateChange = { checked ->
                    launchPreferenceWrite {
                        settingsRepository.setAutoCheckUpdateEnabled(checked)
                    }
                },
                onUseDynamicColorChange = { checked ->
                    launchPreferenceWrite {
                        settingsRepository.setUseDynamicColor(checked)
                    }
                }
            )
            Spacer(modifier = Modifier.height(2.dp))
        }

        DeveloperSection(
            isDevelopedMode = uiState.preferences.isDevelopedMode,
            onDevelopedModeChange = { checked ->
                launchPreferenceWrite {
                    settingsRepository.setDevelopedMode(checked)
                }
            },
            onResetLearntTooltips = {
                launchPreferenceWrite {
                    settingsRepository.clearLearntTooltips()
                }
            },
            onExportRouteLogs = {
                coroutineScope.launch(Dispatchers.IO) {
                    runCatching {
                        SignRouteDebugLogger.exportToDownloads(context)
                    }.onSuccess { result ->
                        snackbarHostState.displaySnackbar(
                            "已导出 ${result.lineCount} 条日志至 ${result.displayPath}",
                            coroutineScope
                        )
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
                        snackbarHostState.displaySnackbar(
                            "导出日志失败：${throwable.message ?: throwable.javaClass.simpleName}",
                            coroutineScope
                        )
                        throwable.logUnexpectedError()
                    }
                }
            },
            onClearRouteLogs = {
                coroutineScope.launch(Dispatchers.IO) {
                    runCatching {
                        SignRouteDebugLogger.clear(context)
                    }.onSuccess {
                        snackbarHostState.displaySnackbar(
                            "已清空路由与连接调试日志",
                            coroutineScope
                        )
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
                        snackbarHostState.displaySnackbar(
                            "清空日志失败：${throwable.message ?: throwable.javaClass.simpleName}",
                            coroutineScope
                        )
                        throwable.logUnexpectedError()
                    }
                }
            },
            onExportUaLogs = {
                coroutineScope.launch(Dispatchers.IO) {
                    runCatching {
                        UaHeaderDebugLogger.exportToDownloads(context)
                    }.onSuccess { result ->
                        snackbarHostState.displaySnackbar(
                            "已导出 ${result.lineCount} 条 UA 日志至 ${result.displayPath}",
                            coroutineScope
                        )
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
                        snackbarHostState.displaySnackbar(
                            "导出 UA 日志失败：${throwable.message ?: throwable.javaClass.simpleName}",
                            coroutineScope
                        )
                        throwable.logUnexpectedError()
                    }
                }
            },
            onClearUaLogs = {
                coroutineScope.launch(Dispatchers.IO) {
                    runCatching {
                        UaHeaderDebugLogger.clear(context)
                    }.onSuccess {
                        snackbarHostState.displaySnackbar(
                            "已清空 UA 与请求头调试日志",
                            coroutineScope
                        )
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
                        snackbarHostState.displaySnackbar(
                            "清空 UA 日志失败：${throwable.message ?: throwable.javaClass.simpleName}",
                            coroutineScope
                        )
                        throwable.logUnexpectedError()
                    }
                }
            }
        )
    }
}
