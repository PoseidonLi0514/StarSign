/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.screen

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import io.starsign.app.BuildConfig
import io.starsign.app.api.ChaoxingDeviceInfoHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.LocalOaidReader
import io.starsign.app.api.LocalOaidStatus
import io.starsign.app.components.AppUpdateDialog
import io.starsign.app.data.settings.BackgroundImageStorage
import io.starsign.app.data.settings.SettingsRepository
import io.starsign.app.feature.settings.AccountSection
import io.starsign.app.feature.settings.AppearanceAndPreferencesSection
import io.starsign.app.feature.settings.DebugCommandDialog
import io.starsign.app.feature.settings.DeveloperSection
import io.starsign.app.feature.settings.DiagnosticLogSection
import io.starsign.app.feature.settings.PersonalizationSection
import io.starsign.app.feature.settings.SettingsAccountInfo
import io.starsign.app.logging.DiagnosticLogSanitizer
import io.starsign.app.logging.DiagnosticLogger
import io.starsign.app.feature.settings.SettingsDebugCommand
import io.starsign.app.feature.settings.SettingsUiState
import io.starsign.app.feature.settings.SignoffConfirmDialog
import io.starsign.app.feature.settings.UpdateSection
import io.starsign.app.shell.LocalAppPreferences
import io.starsign.app.ui.theme.LocalHasCustomBackground
import io.starsign.app.update.AppUpdateCheckResult
import io.starsign.app.update.AppUpdateManager
import io.starsign.app.utilities.LocalImageLoader
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.SignRouteDebugLogger
import io.starsign.app.utilities.UaHeaderDebugLogger
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.logUnexpectedError
import io.starsign.app.utilities.snackbarReport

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
    val diagnosticQueueStats by DiagnosticLogger.queueStats.collectAsState()
    val deviceCodeResolution by ChaoxingDeviceInfoHelper.latestLocalDeviceCodeResolution.collectAsState()
    var isRefreshingOaid by remember { mutableStateOf(false) }
    var isUploadingDiagnosticLogs by remember { mutableStateOf(false) }
    var isShowSignoffDialog by remember { mutableStateOf(false) }
    var isCommandDialogVisible by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var manualUpdateResult by remember {
        mutableStateOf<AppUpdateCheckResult.UpdateAvailable?>(null)
    }
    var isExternalProviderInformationTipsDialogVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (ChaoxingDeviceInfoHelper.latestLocalDeviceCodeResolution.value == null) {
            runCatching {
                ChaoxingDeviceInfoHelper.getCachedLocalMachineDeviceCode(context)
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                throwable.logUnexpectedError("SettingScreen.loadOaidStatus")
            }
        }
    }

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
                        DiagnosticLogger.clearAccountContext()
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
            .padding(16.dp, 4.dp, 16.dp, 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        AccountSection(
            account = uiState.account,
            imageLoader = imageLoader,
            deviceCodeResolution = deviceCodeResolution,
            isRefreshingOaid = isRefreshingOaid,
            onRefreshOaid = {
                if (isRefreshingOaid) return@AccountSection
                isRefreshingOaid = true
                coroutineScope.launch {
                    runCatching {
                        ChaoxingDeviceInfoHelper.refreshLocalMachineDeviceCode(context)
                    }.onSuccess { resolution ->
                        isRefreshingOaid = false
                        val oaid = resolution.oaidResult
                        val message = when {
                            resolution.isUpgraded ->
                                "已获取真机 OAID 并升级本机设备码，寝室成员将自动同步"
                            oaid.isAvailable &&
                                resolution.source == ChaoxingDeviceInfoHelper.DeviceCodeSource.OAID_COLLIDED_FALLBACK ->
                                "真机 OAID 与本地代签账号冲突，已继续使用独立设备码"
                            oaid.isAvailable && resolution.isNotRandomizedDeviceCode ->
                                "已通过 ${LocalOaidReader.providerDisplayName(oaid.provider)} 验证真机 OAID，设备码与官方学在西电一致"
                            oaid.isAvailable ->
                                "已检测到真机 OAID，当前继续沿用独立设备码"
                            oaid.status == LocalOaidStatus.ZERO_OR_LIMITED ->
                                "仍未获取到 OAID：请在系统隐私设置开启广告标识符（OAID）"
                            oaid.status == LocalOaidStatus.UNSUPPORTED ->
                                "当前设备不支持系统 OAID，已继续使用固定设备码"
                            else ->
                                "OAID 检测失败（${oaid.errorSummary ?: "未知错误"}），已继续使用固定设备码"
                        }
                        snackbarHostState.displaySnackbar(message, coroutineScope)
                    }.onFailure { throwable ->
                        isRefreshingOaid = false
                        if (throwable is CancellationException) throw throwable
                        snackbarHostState.displaySnackbar(
                            "重新检测 OAID 失败：${throwable.message ?: throwable.javaClass.simpleName}",
                            coroutineScope
                        )
                        throwable.logUnexpectedError("SettingScreen.refreshOaid")
                    }
                }
            },
            onRequestSignoff = { isShowSignoffDialog = true },
            onNavigateFavoriteLocation = naviToFavoriteLocationSetting
        )
        Spacer(modifier = Modifier.height(8.dp))

        PersonalizationSection(
            preferences = uiState.preferences,
            imageLoader = imageLoader,
            isDynamicColorSupported = uiState.isDynamicColorSupported,
            onUseDynamicColorChange = { checked ->
                launchPreferenceWrite {
                    settingsRepository.setUseDynamicColor(checked)
                }
            },
            onSelectThemeSeedColor = { seedArgb ->
                launchPreferenceWrite {
                    settingsRepository.setCustomThemeSeedColor(seedArgb)
                }
            },
            onSaveBackgroundBitmap = { croppedBitmap ->
                val relativePath = BackgroundImageStorage.saveBackgroundBitmap(
                    context = context.applicationContext,
                    sourceBitmap = croppedBitmap
                )
                settingsRepository.setCustomBackgroundImagePath(relativePath)
            },
            onBackgroundScrimAlphaChange = { scrimAlpha ->
                launchPreferenceWrite {
                    settingsRepository.setCustomBackgroundScrimAlpha(scrimAlpha)
                }
            },
            onBackgroundBlurDpChange = { blurDp ->
                launchPreferenceWrite {
                    settingsRepository.setCustomBackgroundBlurDp(blurDp)
                }
            },
            onClearBackgroundImage = {
                settingsRepository.clearCustomBackground()
                BackgroundImageStorage.deleteAllBackgroundFiles(context.applicationContext)
            }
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

        val hasCustomBackground = LocalHasCustomBackground.current
        Spacer(modifier = Modifier.height(8.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .zIndex(1f),
            shape = RoundedCornerShape(18.dp),
            color = if (hasCustomBackground) {
                MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.86f)
            } else {
                Color.Transparent
            },
            border = if (hasCustomBackground) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            } else {
                null
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(if (hasCustomBackground) 14.dp else 0.dp)
            ) {
                AppearanceAndPreferencesSection(
                    preferences = uiState.preferences,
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
                    }
                )
                Spacer(modifier = Modifier.height(2.dp))
                DiagnosticLogSection(
                    isUploadEnabled = uiState.preferences.isDiagnosticLogUploadEnabled,
                    isEndpointConfigured = DiagnosticLogger.isUploadEndpointConfigured,
                    deviceAlias = uiState.preferences.diagnosticDeviceAlias,
                    fallbackDisplayLabel = DiagnosticLogSanitizer.resolveDeviceDisplayLabel(
                        deviceAlias = "",
                        rawAccountName = displayUserEntity?.name,
                        model = Build.MODEL.orEmpty(),
                        sdkInt = Build.VERSION.SDK_INT
                    ),
                    queueStats = diagnosticQueueStats,
                    isUploadingNow = isUploadingDiagnosticLogs,
                    onUploadEnabledChange = { checked ->
                        DiagnosticLogger.updatePreferences(
                            isEnabled = checked,
                            alias = uiState.preferences.diagnosticDeviceAlias
                        )
                        launchPreferenceWrite {
                            settingsRepository.setDiagnosticLogUploadEnabled(checked)
                        }
                    },
                    onDeviceAliasSave = { newAlias ->
                        DiagnosticLogger.updatePreferences(
                            isEnabled = uiState.preferences.isDiagnosticLogUploadEnabled,
                            alias = newAlias
                        )
                        launchPreferenceWrite {
                            settingsRepository.setDiagnosticDeviceAlias(newAlias)
                        }
                        snackbarHostState.displaySnackbar(
                            if (newAlias.isNotBlank()) "已设置日志设备名称：$newAlias" else "已清空备注，将使用脱敏名称",
                            coroutineScope
                        )
                    },
                    onUploadNow = {
                        isUploadingDiagnosticLogs = true
                        coroutineScope.launch {
                            runCatching {
                                DiagnosticLogger.flushNow(isIncludeDebugSnapshots = true)
                            }.onSuccess { summary ->
                                isUploadingDiagnosticLogs = false
                                val msg = when {
                                    !summary.isConfigured -> "当前构建未配置日志上传地址"
                                    summary.failedCount > 0 -> "上传失败：${summary.lastError ?: "网络异常"}"
                                    summary.uploadedBatches == 0 &&
                                        summary.uploadedCrashes == 0 &&
                                        summary.uploadedSnapshots == 0 -> "暂无新的待上传日志"

                                    else -> "上传完成：批次 ${summary.uploadedBatches}，崩溃 ${summary.uploadedCrashes}，快照 ${summary.uploadedSnapshots}"
                                }
                                snackbarHostState.displaySnackbar(msg, coroutineScope)
                            }.onFailure { throwable ->
                                isUploadingDiagnosticLogs = false
                                if (throwable is CancellationException) throw throwable
                                snackbarHostState.displaySnackbar(
                                    "上传诊断日志失败：${throwable.message ?: throwable.javaClass.simpleName}",
                                    coroutineScope
                                )
                            }
                        }
                    }
                )
                Spacer(modifier = Modifier.height(2.dp))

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
    }
}
