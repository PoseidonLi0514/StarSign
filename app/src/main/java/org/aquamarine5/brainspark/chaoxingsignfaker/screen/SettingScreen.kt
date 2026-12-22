/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.aquamarine5.brainspark.chaoxingsignfaker.BuildConfig
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.components.AnalyserCard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.AppUpdateDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CurrentDataStoreDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CustomizeClientCard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.FontGilroy
import org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme.LocalStarSignCardPalette
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateCheckResult
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateManager
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalImageLoader
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.OnlyAppDevelopedMode
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.SignRouteDebugLogger
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.UaHeaderDebugLogger
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.isDevelopedMode
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.logUnexpectedError
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport

@Serializable
object SettingGraphDestination

@Serializable
object SettingDestination

@OnlyAppDevelopedMode
private const val COMMAND_ALWAYS_FORCE_SIGN_PREFIX = "alwaysForceSign "

var isAlwaysForceSign by mutableStateOf(false)

var isAllowExternalQuerySettingTipsRequested by mutableStateOf(false)

@Composable
fun SettingScreen(
    naviToLoginScreen: () -> Unit,
    naviToFavoriteLocationSetting: () -> Unit = {}
) {
    val imageLoader = LocalImageLoader.current
    Column(
        modifier = Modifier
            .padding(16.dp, 4.dp, 16.dp, 0.dp)
            .verticalScroll(rememberScrollState())
    ) {
        val context = LocalContext.current
        val hapticFeedback = LocalHapticFeedback.current
        val coroutineScope = rememberCoroutineScope()
        val snackbarHostState = LocalSnackbarHostState.current
        val cardPalette = LocalStarSignCardPalette.current
        val displayUserEntity =
            (ChaoxingHttpClient.cloneInstance ?: ChaoxingHttpClient.instance)?.userEntity
        var isShowSignoffDialog by remember { mutableStateOf(false) }
        var isCommandDialogVisible by remember { mutableStateOf(false) }
        var isIgnoreAllConsistentDeviceCodeComponents by remember { mutableStateOf(false) }
        var isAllowExternalProviderFetchInformation by remember { mutableStateOf(false) }
        var isAutoCheckUpdateEnabled by remember { mutableStateOf(true) }
        var isUseDynamicColor by remember { mutableStateOf(false) }
        var isCheckingUpdate by remember { mutableStateOf(false) }
        var manualUpdateResult by remember {
            mutableStateOf<AppUpdateCheckResult.UpdateAvailable?>(null)
        }
        var isExternalProviderInformationTipsDialogVisible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            context.chaoxingDataStore.data.first().apply {
                isIgnoreAllConsistentDeviceCodeComponents =
                    preferences.isIgnoreAllConsistentDeviceCodeComponents
                isAllowExternalProviderFetchInformation =
                    preferences.isAllowExternalProviderFetchInformation
                isAutoCheckUpdateEnabled = !preferences.isDisableAutoCheckUpdate
                isUseDynamicColor = preferences.isUseDynamicColor
            }
            if (isAllowExternalQuerySettingTipsRequested) {
                isAllowExternalQuerySettingTipsRequested = false
                isExternalProviderInformationTipsDialogVisible = true
            }
        }
        manualUpdateResult?.let { updateInfo ->
            AppUpdateDialog(
                updateInfo = updateInfo,
                onDismiss = { manualUpdateResult = null }
            )
        }
        if (isCommandDialogVisible) {
            var inputCommand by remember { mutableStateOf("") }
            SnackbarAlertDialog(onDismissRequest = {
                isCommandDialogVisible = false
            }, title = {
                Text("输入调试命令：")
            }, text = {
                TextField(inputCommand, onValueChange = {
                    inputCommand = it
                }, label = {
                    Text("命令")
                })
            }, dismissButton = {
                OutlinedButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isCommandDialogVisible = false
                }) {
                    Text("取消")
                }
            }, confirmButton = {
                val dialogSnackbarHost = LocalSnackbarHostState.current
                Button(onClick = {
                    if (inputCommand.startsWith(COMMAND_ALWAYS_FORCE_SIGN_PREFIX)) {
                        inputCommand.substringAfter(COMMAND_ALWAYS_FORCE_SIGN_PREFIX)
                            .toBooleanStrictOrNull()
                            ?.let { value ->
                                coroutineScope.launch(Dispatchers.IO) {
                                    context.chaoxingDataStore.updateData {
                                        it.toBuilder().setPreferences(
                                            it.preferences.toBuilder()
                                                .setAlwaysForceSign(value)
                                        ).build()
                                    }
                                    isAlwaysForceSign = value
                                    dialogSnackbarHost.displaySnackbar(
                                        "已设置${if (value) "总是强制签到" else "不总是强制签到"}",
                                        coroutineScope
                                    )
                                }
                            }
                    } else {
                        dialogSnackbarHost.displaySnackbar(
                            "未知命令",
                            coroutineScope
                        )
                    }
                }) {
                    Text("确认")
                }
            })
        }
        if (isShowSignoffDialog) {
            SnackbarAlertDialog(
                onDismissRequest = { isShowSignoffDialog = false },
                title = { Text("确定要登出吗？") },
                text = {
                    Text("当你登出时，你的签到统计数据和代签用户不会丢失。")
                },
                dismissButton = {
                    OutlinedButton(onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        isShowSignoffDialog = false
                    }) {
                        Text("取消")
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                            coroutineScope.launch {
                                ChaoxingHttpClient.cloneInstance = null
                                context.chaoxingDataStore.updateData {
                                    it.toBuilder()
                                        .clearLoginSession()
                                        .build()
                                }
                                naviToLoginScreen()
                            }
                        }
                    ) {
                        Text("登出")
                    }
                }
            )
        }
        displayUserEntity?.let { entity ->
            Card(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, cardPalette.accountBorder),
                colors = CardDefaults.cardColors(
                    containerColor = cardPalette.accountContainer,
                    contentColor = cardPalette.accountContent
                )
            ) {
                Row(
                    modifier = Modifier
                        .padding(24.dp, 8.dp)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        entity.pic,
                        imageLoader = imageLoader,
                        contentDescription = "头像",
                        modifier = Modifier
                            .height(40.dp)
                            .width(40.dp)
                            .clip(
                                RoundedCornerShape(5.dp)
                            )
                    )
                    Text(
                        "登录用户：${entity.name}",
                        modifier = Modifier
                            .padding(8.dp, 0.dp)
                            .weight(1f),
                        fontWeight = FontWeight.Bold,
                        color = cardPalette.accountContent
                    )
                    IconButton(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            isShowSignoffDialog = true
                        }
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_log_out),
                            null,
                            tint = cardPalette.accountContent
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                naviToFavoriteLocationSetting()
            },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = cardPalette.favoriteLocationContainer,
                contentColor = cardPalette.favoriteLocationContent
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painterResource(R.drawable.ic_map_pinned),
                    contentDescription = null,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        "收藏的签到位置",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 18.sp
                    )
                    Text(
                        "在地图上收藏常用的签到位置，位置签到时可以直接选用。",
                        fontSize = 10.sp,
                        lineHeight = 12.sp
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        AnalyserCard()
        Spacer(modifier = Modifier.height(8.dp))
        CustomizeClientCard()
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            enabled = !isCheckingUpdate,
            onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                if (!AppUpdateManager.isConfigured) {
                    snackbarHostState.displaySnackbar(
                        "当前构建未配置自动更新源（update.baseUrl）",
                        coroutineScope
                    )
                    return@Button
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
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = cardPalette.updateContainer,
                contentColor = cardPalette.updateContent
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isCheckingUpdate) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp,
                        color = cardPalette.updateContent
                    )
                } else {
                    Icon(
                        painterResource(R.drawable.ic_refresh_rounded),
                        contentDescription = "check update",
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = if (isCheckingUpdate) "正在检查更新..." else "检查应用更新",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 18.sp
                    )
                    Text(
                        text = "当前版本：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        fontSize = 11.sp,
                        lineHeight = 13.sp
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                runCatching {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            "https://github.com/PoseidonLi0514/StarSign".toUri()
                        )
                    )
                }.onFailure {
                    snackbarHostState.displaySnackbar("无法打开链接", coroutineScope)
                    it.logUnexpectedError()
                }
            },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = cardPalette.githubContainer,
                contentColor = cardPalette.githubContent
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painterResource(R.drawable.ic_github), contentDescription = "github")
                Spacer(modifier = Modifier.width(8.dp))
                Text(buildAnnotatedString {
                    append("前往 GitHub 给项目点一个 Star 吧\n前往：")
                    withStyle(
                        SpanStyle(
                            fontFamily = FontGilroy,
                            fontSize = 14.sp
                        )
                    ) {
                        append("PoseidonLi0514")
                    }
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append("/")
                    }
                    withStyle(
                        SpanStyle(
                            fontFamily = FontGilroy,
                            fontSize = 14.sp
                        )
                    ) {
                        append("StarSign")
                    }
                })
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "StarSign ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})," +
                    " buildDate: ${BuildConfig.releaseDate}," +
                    " developed by Marvin Lee.",
            fontSize = 10.sp,
            lineHeight = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clickable {
                isCommandDialogVisible = true
            }
        )
        var isUiDevelopedMode by remember { mutableStateOf(isDevelopedMode) }
        Column(modifier = Modifier.zIndex(1f)) {
            Spacer(modifier = Modifier.height(8.dp))
            fun setIgnoreAllConsistentDeviceCodeComponents(checked: Boolean) {
                isIgnoreAllConsistentDeviceCodeComponents = checked
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                coroutineScope.launch(Dispatchers.IO) {
                    context.chaoxingDataStore.updateData {
                        it.toBuilder().setPreferences(
                            it.preferences.toBuilder().setIsIgnoreAllConsistentDeviceCodeComponents(
                                isIgnoreAllConsistentDeviceCodeComponents
                            ).build()
                        ).build()
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painterResource(R.drawable.ic_tablet_smartphone_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    "关闭设备码提示图标",
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .clickable {
                            setIgnoreAllConsistentDeviceCodeComponents(
                                !isIgnoreAllConsistentDeviceCodeComponents
                            )
                        },
                    lineHeight = 15.sp
                )
                VerticalDivider(
                    modifier = Modifier
                        .height(32.dp)
                        .padding(horizontal = 6.dp)
                )
                Switch(isIgnoreAllConsistentDeviceCodeComponents, onCheckedChange = { checked ->
                    setIgnoreAllConsistentDeviceCodeComponents(checked)
                })
            }

            Spacer(modifier = Modifier.height(2.dp))
            fun setAllowExternalProviderFetchInformation(checked: Boolean) {
                isAllowExternalProviderFetchInformation = checked
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                coroutineScope.launch(Dispatchers.IO) {
                    context.chaoxingDataStore.updateData {
                        it.toBuilder().setPreferences(
                            it.preferences.toBuilder().setIsAllowExternalProviderFetchInformation(
                                isAllowExternalProviderFetchInformation
                            ).build()
                        ).build()
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painterResource(R.drawable.ic_server_plus),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    "允许其他应用查询学习通信息",
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .clickable {
                            setAllowExternalProviderFetchInformation(
                                !isAllowExternalProviderFetchInformation
                            )
                        },
                    lineHeight = 16.sp
                )
                IconButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isExternalProviderInformationTipsDialogVisible = true
                }) {
                    Icon(
                        painterResource(R.drawable.ic_circle_question_mark),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = Color.Gray
                    )
                }
                VerticalDivider(
                    modifier = Modifier
                        .height(32.dp)
                        .padding(horizontal = 6.dp)
                )
                Switch(isAllowExternalProviderFetchInformation, onCheckedChange = { checked ->
                    setAllowExternalProviderFetchInformation(checked)
                })
            }
            if (isExternalProviderInformationTipsDialogVisible) {
                SnackbarAlertDialog(onDismissRequest = {
                    isExternalProviderInformationTipsDialogVisible = false
                }, confirmButton = {
                    Button(onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                        isExternalProviderInformationTipsDialogVisible = false
                    }) {
                        Text("我知道了")
                    }
                }, icon = {
                    Icon(painterResource(R.drawable.ic_triangle_alert), null)
                }, text = {
                    Column {
                        Text(buildAnnotatedString {
                            withStyle(SpanStyle(color = Color.Red)) {
                                append("启用此选项会允许其他应用查询你的学习通相关信息")
                            }
                            append(
                                "，包括但不限于加入的课程信息以及签到事件信息。关闭此选项不会阻止其他应用请求跳转到签到页或课程详情页的操作。"
                            )
                        })
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        Text("你可以随时在设置页修改此设置。")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Switch(
                                isAllowExternalProviderFetchInformation,
                                onCheckedChange = { checked ->
                                    setAllowExternalProviderFetchInformation(checked)
                                })
                            Text(
                                "允许其他应用查询学习通信息",
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 8.dp)
                                    .clickable {
                                        setAllowExternalProviderFetchInformation(
                                            !isAllowExternalProviderFetchInformation
                                        )
                                    }
                            )
                        }
                    }
                })
            }

            Spacer(modifier = Modifier.height(2.dp))
            fun setAutoCheckUpdate(checked: Boolean) {
                isAutoCheckUpdateEnabled = checked
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                coroutineScope.launch(Dispatchers.IO) {
                    AppUpdateManager.setAutoCheckUpdateEnabled(context, checked)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painterResource(R.drawable.ic_package_open),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    "启动时自动检查更新",
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .clickable {
                            setAutoCheckUpdate(!isAutoCheckUpdateEnabled)
                        },
                    lineHeight = 15.sp
                )
                VerticalDivider(
                    modifier = Modifier
                        .height(32.dp)
                        .padding(horizontal = 6.dp)
                )
                Switch(isAutoCheckUpdateEnabled, onCheckedChange = { checked ->
                    setAutoCheckUpdate(checked)
                })
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Spacer(modifier = Modifier.height(2.dp))
                fun setUseDynamicColor(checked: Boolean) {
                    isUseDynamicColor = checked
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    coroutineScope.launch(Dispatchers.IO) {
                        context.chaoxingDataStore.updateData {
                            it.toBuilder().setPreferences(
                                it.preferences.toBuilder().setIsUseDynamicColor(checked).build()
                            ).build()
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painterResource(R.drawable.ic_palette),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                            .clickable {
                                setUseDynamicColor(!isUseDynamicColor)
                            }
                    ) {
                        Text(
                            "跟随系统动态取色",
                            lineHeight = 16.sp
                        )
                        Text(
                            "关闭时使用 StarSign 星空金紫主题",
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    VerticalDivider(
                        modifier = Modifier
                            .height(32.dp)
                            .padding(horizontal = 6.dp)
                    )
                    Switch(isUseDynamicColor, onCheckedChange = { checked ->
                        setUseDynamicColor(checked)
                    })
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painterResource(R.drawable.ic_wrench),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    "启用开发模式",
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .clickable {
                            isUiDevelopedMode = !isUiDevelopedMode
                            isDevelopedMode = !isUiDevelopedMode
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            coroutineScope.launch(Dispatchers.IO) {
                                context.chaoxingDataStore.updateData {
                                    it.toBuilder().setPreferences(
                                        it.preferences.toBuilder().setIsDevelopedMode(
                                            isUiDevelopedMode
                                        ).build()
                                    ).build()
                                }
                            }
                        },
                    lineHeight = 15.sp
                )
                VerticalDivider(
                    modifier = Modifier
                        .height(32.dp)
                        .padding(horizontal = 6.dp)
                )
                Switch(isUiDevelopedMode, onCheckedChange = { value ->
                    isUiDevelopedMode = value
                    isDevelopedMode = value
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    coroutineScope.launch(Dispatchers.IO) {
                        context.chaoxingDataStore.updateData {
                            it.toBuilder().setPreferences(
                                it.preferences.toBuilder().setIsDevelopedMode(value).build()
                            ).build()
                        }
                    }
                })
            }
        }
        @OnlyAppDevelopedMode AnimatedVisibility(
            isUiDevelopedMode,
            enter = slideInVertically(),
            exit = slideOutVertically()
        ) {
            Column {
                var isDataStoreDialogVisible by remember { mutableStateOf(false) }
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    coroutineScope.launch(Dispatchers.IO) {
                        context.chaoxingDataStore.updateData {
                            it.toBuilder().clearLearntTooltips().build()
                        }
                    }
                }) {
                    Text("ResetAllStoredLearntTooltips")
                }
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isDataStoreDialogVisible = true
                }) {
                    Text("LoadCurrentDataStore")
                }
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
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
                }) {
                    Text("导出路由与连接日志到 Download")
                }
                OutlinedButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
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
                }) {
                    Text("清空路由与连接日志")
                }
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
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
                }) {
                    Text("导出 UA 与请求头日志到 Download")
                }
                OutlinedButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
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
                }) {
                    Text("清空 UA 与请求头日志")
                }
                if (isDataStoreDialogVisible) {
                    CurrentDataStoreDialog(onDismissRequest = {
                        isDataStoreDialogVisible = false
                    })
                }
            }
        }
    }
}
