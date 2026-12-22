package org.aquamarine5.brainspark.chaoxingsignfaker.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.aquamarine5.brainspark.chaoxingsignfaker.BuildConfig
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateCheckResult
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateDownloadProgress
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateManager
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.getThisOrCauseNetworkExceptionMessage
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.logUnexpectedError
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport
import java.io.File
import java.util.Locale

/**
 * 应用内更新弹窗：展示版本变更日志、处理下载与 SHA-256 校验进度、申请安装未知来源权限并拉起系统安装器。
 */
@Composable
fun AppUpdateDialog(
    updateInfo: AppUpdateCheckResult.UpdateAvailable,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val manifest = updateInfo.manifest
    val isForceRequired = remember(manifest) {
        manifest.isForceRequired(BuildConfig.VERSION_CODE)
    }

    var downloadedApkFile by remember(manifest.versionCode) {
        mutableStateOf<File?>(updateInfo.cachedApkFile)
    }
    var downloadProgress by remember(manifest.versionCode) {
        mutableStateOf<AppUpdateDownloadProgress?>(null)
    }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var isWaitingInstallPermission by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val isDownloading = downloadJob?.isActive == true

    DisposableEffect(Unit) {
        onDispose {
            downloadJob?.cancel()
        }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        isWaitingInstallPermission = false
        val readyFile = downloadedApkFile
        if (readyFile != null && AppUpdateManager.canInstallPackages(context)) {
            runCatching {
                AppUpdateManager.installApk(context, readyFile)
            }.onFailure { throwable ->
                errorMessage = throwable.message ?: "无法拉起系统安装器，请尝试浏览器下载"
            }
        }
    }

    fun triggerInstallOrRequestPermission(apkFile: File) {
        if (!AppUpdateManager.canInstallPackages(context)) {
            isWaitingInstallPermission = true
            runCatching {
                unknownSourcesLauncher.launch(
                    AppUpdateManager.createUnknownSourcesSettingsIntent(context)
                )
            }.onFailure { throwable ->
                isWaitingInstallPermission = false
                errorMessage = throwable.message ?: "无法打开安装权限设置页，请尝试浏览器下载"
            }
            return
        }
        runCatching {
            AppUpdateManager.installApk(context, apkFile)
        }.onFailure { throwable ->
            errorMessage = throwable.message ?: "无法拉起系统安装器，请尝试浏览器下载"
        }
    }

    SnackbarAlertDialog(
        onDismissRequest = {
            if (!isForceRequired && !isDownloading) {
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = !isForceRequired && !isDownloading,
            dismissOnClickOutside = !isForceRequired && !isDownloading
        ),
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_package_open),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = if (isForceRequired) {
                    "发现重要更新 v${manifest.versionName}"
                } else {
                    "发现新版本 v${manifest.versionName}"
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = { dialogSnackbarHost ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "当前版本：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) → 新版本：v${manifest.versionName} (${manifest.versionCode})",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val metaParts = buildList {
                    if (manifest.apk.size > 0L) {
                        add("大小：${AppUpdateManager.formatFileSize(manifest.apk.size)}")
                    }
                    if (manifest.publishedAt.isNotBlank()) {
                        add("发布：${manifest.publishedAt.substringBefore('T')}")
                    }
                }
                if (metaParts.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = metaParts.joinToString(" · "),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Text(
                    text = "更新内容",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = manifest.changelog.ifBlank { "常规性能优化与问题修复。" },
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(12.dp))
                    val progress = downloadProgress
                    val fraction = progress?.fraction
                    if (progress?.isVerifying == true || fraction == null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    val statusText = when {
                        progress == null -> "正在连接下载源..."
                        progress.isVerifying -> "下载完成，正在校验安装包完整性..."
                        progress.totalBytes > 0L -> {
                            val percent = String.format(Locale.US, "%.1f%%", (progress.fraction ?: 0f) * 100f)
                            "正在下载：${AppUpdateManager.formatFileSize(progress.downloadedBytes)} / ${AppUpdateManager.formatFileSize(progress.totalBytes)}（$percent）"
                        }
                        else -> "已下载：${AppUpdateManager.formatFileSize(progress.downloadedBytes)}"
                    }
                    Text(
                        text = statusText,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else if (isWaitingInstallPermission) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "请在系统设置中允许安装未知来源应用，返回后将自动继续安装。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else if (downloadedApkFile != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "安装包已下载并校验通过，可直接安装。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                errorMessage?.let { message ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (!isDownloading) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isForceRequired) {
                            TextButton(
                                onClick = {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    coroutineScope.launch(Dispatchers.IO) {
                                        AppUpdateManager.ignoreVersion(context, manifest.versionCode)
                                    }
                                    onDismiss()
                                }
                            ) {
                                Text("忽略此版本", fontSize = 12.sp)
                            }
                        } else {
                            Spacer(modifier = Modifier.size(1.dp))
                        }

                        TextButton(
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                runCatching {
                                    AppUpdateManager.openDownloadUrlInBrowser(context, manifest)
                                }.onFailure { throwable ->
                                    throwable.snackbarReport(
                                        dialogSnackbarHost,
                                        coroutineScope,
                                        "打开浏览器失败：",
                                        hapticFeedback
                                    )
                                }
                            }
                        ) {
                            Text("浏览器下载", fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        dismissButton = when {
            isDownloading -> {
                {
                    OutlinedButton(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            downloadJob?.cancel()
                            downloadJob = null
                            downloadProgress = null
                            errorMessage = "已取消下载"
                        }
                    ) {
                        Text("取消下载")
                    }
                }
            }
            !isForceRequired -> {
                {
                    OutlinedButton(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onDismiss()
                        }
                    ) {
                        Text("稍后再说")
                    }
                }
            }
            else -> null
        },
        confirmButton = {
            val dialogSnackbarHost = LocalSnackbarHostState.current
            Button(
                enabled = !isDownloading,
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                    errorMessage = null

                    val existingApk = downloadedApkFile
                    if (existingApk != null && existingApk.exists()) {
                        triggerInstallOrRequestPermission(existingApk)
                        return@Button
                    }

                    downloadJob = coroutineScope.launch {
                        downloadProgress = AppUpdateDownloadProgress(
                            downloadedBytes = 0L,
                            totalBytes = manifest.apk.size
                        )
                        runCatching {
                            AppUpdateManager.downloadApk(context, manifest) { progress ->
                                downloadProgress = progress
                            }
                        }.onSuccess { apkFile ->
                            downloadedApkFile = apkFile
                            downloadProgress = null
                            downloadJob = null
                            triggerInstallOrRequestPermission(apkFile)
                        }.onFailure { throwable ->
                            downloadProgress = null
                            downloadJob = null
                            if (throwable is CancellationException) throw throwable
                            throwable.logUnexpectedError()
                            val readableReason = throwable.getThisOrCauseNetworkExceptionMessage()
                                ?: throwable.message
                                ?: "请检查网络后重试"
                            errorMessage = "下载失败：$readableReason"
                            dialogSnackbarHost.displaySnackbar(
                                "下载失败：$readableReason",
                                coroutineScope
                            )
                        }
                    }
                }
            ) {
                Text(
                    text = when {
                        isDownloading -> "下载中..."
                        downloadedApkFile != null -> "立即安装"
                        else -> "立即更新"
                    }
                )
            }
        }
    )
}
