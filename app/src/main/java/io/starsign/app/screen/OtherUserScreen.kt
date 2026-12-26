/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.screen

import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import io.starsign.app.R
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingHttpRequesterPool
import io.starsign.app.api.ChaoxingOtherUserHelper
import io.starsign.app.components.CameraComponent
import io.starsign.app.components.CommonCardTip
import io.starsign.app.components.FacePhotoControlComponent
import io.starsign.app.components.QRCodeScanComponent
import io.starsign.app.components.RequireLoginAlertDialog
import io.starsign.app.components.SnackbarAlertDialog
import io.starsign.app.data.otheruser.OtherUserRepository
import io.starsign.app.data.otheruser.TagRepository
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.entity.ChaoxingOtherUserSharedEntity
import io.starsign.app.entity.getResultTips
import io.starsign.app.feature.otheruser.ConsistentDeviceCodeHelpDialog
import io.starsign.app.feature.otheruser.DialogState
import io.starsign.app.feature.otheruser.OtherUserActions
import io.starsign.app.feature.otheruser.OtherUserCodePreview
import io.starsign.app.feature.otheruser.OtherUserList
import io.starsign.app.feature.otheruser.OtherUserListTip
import io.starsign.app.feature.otheruser.OtherUserPageTips
import io.starsign.app.feature.otheruser.OtherUserPhotoDialog
import io.starsign.app.feature.otheruser.OtherUserPhotoSection
import io.starsign.app.feature.otheruser.OtherUserScanHint
import io.starsign.app.feature.otheruser.OtherUserSessionRepairDialog
import io.starsign.app.feature.otheruser.OtherUserStateHolder
import io.starsign.app.feature.otheruser.SchoolChoices
import io.starsign.app.feature.otheruser.UserSettingsDialog
import io.starsign.app.feature.otheruser.rememberDragAutoScroll
import io.starsign.app.feature.otheruser.tags.TagEditorDialog
import io.starsign.app.feature.otheruser.tags.TagMember
import io.starsign.app.ui.theme.Orange
import io.starsign.app.utilities.ChaoxingUserSessionOutdatedException
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.logUnexpectedError
import io.starsign.app.utilities.snackbarReport

@Serializable
object OtherUserDestination

@Serializable
object OtherUserGraphDestination

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OtherUserScreen(
    naviCloneCourseListScreen: () -> Unit,
    naviBack: () -> Unit
) {
    val context = LocalContext.current
    val snackbarHost = LocalSnackbarHostState.current
    val tagRepository = remember(context) { TagRepository(context.chaoxingDataStore) }
    var inputUrl by remember { mutableStateOf("") }
    val userRepository = remember(context) { OtherUserRepository(context.chaoxingDataStore) }
    val page = remember { OtherUserStateHolder() }
    val uiState by page.uiState.collectAsState()
    val dialog = uiState.dialog
    LaunchedEffect(context, page) {
        context.chaoxingDataStore.data.collect(page::refresh)
    }
    var isSavingUserOrder by remember { mutableStateOf(false) }
    var userReorderResetVersion by remember { mutableIntStateOf(0) }
    val isQRCodeScanning = dialog == DialogState.Scan
    var pendingPhoto by remember { mutableStateOf<Pair<DialogState.PhotoSource, Bitmap>?>(null) }
    val pendingFacePhotoBitmap = pendingPhoto?.takeIf { it.first == dialog }?.second
    LaunchedEffect(dialog) {
        if (pendingPhoto?.first != dialog) pendingPhoto = null
    }
    val isQRCodeScanPause = remember { mutableStateOf(false) }
    var isQRCodeIllegal by remember { mutableStateOf(false) }
    val isQRCodeParsing = remember { mutableStateOf(false) }
    var isLocalSharedEntityReady by remember { mutableStateOf<Boolean?>(null) }
    var qrcodeIllegalText by remember { mutableStateOf("") }
    var importSharedEntity by remember { mutableStateOf<ChaoxingOtherUserSharedEntity?>(null) }
    val facePhotos = remember { mutableStateListOf<ChaoxingFaceRecognitionImage>() }
    val selectedSharedFaceObjectIds = remember { mutableStateListOf<String>() }
    var attachFacePhotos by remember { mutableStateOf(true) }
    var qrCode by remember { mutableStateOf<Bitmap?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val pageScrollState = rememberScrollState()
    val autoScroll = rememberDragAutoScroll(pageScrollState)
    LaunchedEffect(Unit) {
        context.chaoxingDataStore.data.first().let { datastore ->
            isLocalSharedEntityReady = ChaoxingOtherUserHelper.checkSharedEntity(datastore)
        }
    }
    LaunchedEffect(Unit) {
        context.chaoxingDataStore.data
            .map { datastore ->
                datastore.faceRecognitionConfiguresMap[datastore.loginSession.phoneNumber]
                    ?.imagesList
                    .orEmpty()
                    .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
            }
            .distinctUntilChanged()
            .collect { images ->
                facePhotos.clear()
                facePhotos.addAll(images)
                selectedSharedFaceObjectIds.removeAll { objectId ->
                    images.none { it.objectId == objectId }
                }
                images.forEach { image ->
                    if (image.objectId !in selectedSharedFaceObjectIds)
                        selectedSharedFaceObjectIds.add(image.objectId)
                }
            }
    }
    var job by remember { mutableStateOf<Job?>(null) }
    var scanSessionId by remember { mutableIntStateOf(0) }
    val hapticFeedback = LocalHapticFeedback.current

    fun resetScanState() {
        // 递增会话号并取消延时任务，确保关闭前未完成的扫码回调不会污染后续会话。
        scanSessionId++
        job?.cancel()
        job = null
        isQRCodeScanPause.value = false
        isQRCodeParsing.value = false
        isQRCodeIllegal = false
        qrcodeIllegalText = ""
    }

    fun isActiveScanSession(sessionId: Int): Boolean =
        page.uiState.value.dialog == DialogState.Scan && scanSessionId == sessionId

    fun showScanError(failure: Throwable, sessionId: Int) {
        if (failure is CancellationException) throw failure
        failure.logUnexpectedError()
        if (!isActiveScanSession(sessionId)) return
        isQRCodeIllegal = true
        isQRCodeParsing.value = false
        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
        qrcodeIllegalText = failure.message ?: "二维码解析失败，登录失败。"
        job?.cancel()
        job = coroutineScope.launch {
            delay(1.seconds)
            if (!isActiveScanSession(sessionId)) return@launch
            isQRCodeScanPause.value = false
            delay(1.seconds)
            if (!isActiveScanSession(sessionId)) return@launch
            isQRCodeIllegal = false
        }
    }

    LaunchedEffect(isQRCodeScanning) {
        if (!isQRCodeScanning) resetScanState()
    }
    BackHandler(isQRCodeScanning) {
        resetScanState()
        page.dismiss(DialogState.Scan)
    }
    if (isLocalSharedEntityReady == false) {
        RequireLoginAlertDialog(naviBack) {
            importSharedEntity = it
            isLocalSharedEntityReady = true
        }
    } else if (isLocalSharedEntityReady == true) {
        LaunchedEffect(importSharedEntity, attachFacePhotos, selectedSharedFaceObjectIds.toList()) {
            qrCode = runCatching {
                ChaoxingOtherUserHelper.generateQRCode(
                    context,
                    importSharedEntity,
                    if (attachFacePhotos) selectedSharedFaceObjectIds else emptyList(),
                )
            }.onFailure {
                it.snackbarReport(
                    snackbarHost,
                    coroutineScope,
                    "生成二维码失败",
                    hapticFeedback
                )
            }.getOrNull()
        }
    }

    fun setBadgeHidden(hidden: Boolean) {
        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
        coroutineScope.launch {
            runCatching { userRepository.setDeviceBadgeHidden(hidden) }.onFailure {
                it.snackbarReport(snackbarHost, coroutineScope, "保存显示设置失败", hapticFeedback)
            }
        }
    }

    // 先按标识解析目标，再进入 key 作用域，避免在 key 内早退触发 D8 字节码异常。
    val targetId = when (dialog) {
        is DialogState.Repair -> dialog.id
        is DialogState.Settings -> dialog.id
        else -> null
    }
    val row = targetId?.let { id -> uiState.rows.firstOrNull { it.id == id } }
    val session = targetId?.let { id -> uiState.sessionsById[id] }
    when (dialog) {
        DialogState.Tags -> TagEditorDialog(
            tags = uiState.tags,
            users = uiState.rows.map { row ->
                TagMember(row.id, row.name, row.tags.map { it.id }, isFromDorm = row.isFromDorm)
            },
            onDismiss = { page.dismiss(dialog) },
            onCreate = { name, color, ids -> tagRepository.add(name, color, ids) },
            onMove = { id, to -> tagRepository.move(id, to) },
            onRemove = { id -> tagRepository.remove(id) },
            onSetUsers = { id, users, selected -> tagRepository.setUsers(id, users, selected) }
        )
        DialogState.DeviceHelp -> ConsistentDeviceCodeHelpDialog(
            isIgnoreAllConsistentDeviceCodeComponents = uiState.isDeviceBadgeHidden,
            onIgnoreAllConsistentDeviceCodeComponentsChange = ::setBadgeHidden,
            onDismissRequest = { page.dismiss(dialog) }
        )
        DialogState.Photos -> OtherUserPhotoDialog(onDismiss = { page.dismiss(dialog) }) {
            FacePhotoControlComponent(
                phoneNumber = ChaoxingHttpClient.instance!!.phoneNumber,
                onStartCamera = { page.show(DialogState.Camera(DialogState.Photos)) },
                pendingCapturedBitmap = pendingFacePhotoBitmap,
                onPendingCapturedBitmapHandled = { pendingPhoto = null },
            )
        }
        is DialogState.Repair -> if (row != null && session != null) {
            OtherUserSessionRepairDialog(
                sessionIndex = uiState.rows.indexOf(row),
                session = session,
                pendingRetrySession = null,
                onDismissRequest = { page.dismiss(dialog) },
                onRepairSuccess = { _, repairedSession ->
                    page.dismiss(dialog)
                    snackbarHost.displaySnackbar(
                        "用户 ${repairedSession.name} 已成功修复",
                        coroutineScope
                    )
                }
            )
        }
        is DialogState.Settings -> if (row != null && session != null) key(dialog.id) {
            val settingsPhoneNumber = dialog.id
            var settingsClient by remember(settingsPhoneNumber) { mutableStateOf<ChaoxingHttpClient?>(null) }
            UserSettingsDialog(
                user = row,
                tags = uiState.tags,
                isDeviceBadgeHidden = uiState.isDeviceBadgeHidden,
                onDeviceBadgeHiddenChange = ::setBadgeHidden,
                onLoadSchools = {
                    ChaoxingHttpRequesterPool.initialize(context.chaoxingDataStore.data.first().otherUsersList)
                    val loaded = ChaoxingHttpRequesterPool.getRequester(context, settingsPhoneNumber)
                        .toChaoxingHttpClient(context)
                    settingsClient = loaded
                    SchoolChoices(loaded.userEntity.fidList, loaded.configuredFid)
                },
                onLoadPreview = {
                    if (session.isFromDorm) {
                        null
                    } else {
                        ChaoxingOtherUserHelper.generateQRCode(
                            context,
                            ChaoxingOtherUserSharedEntity(
                                session.phoneNumber,
                                session.password,
                                session.name
                            ),
                            emptyList()
                        )
                    }
                },
                onSaveSchool = { fidToSave ->
                    val client = settingsClient
                    if (client != null && client.configuredFid != fidToSave) {
                        client.updateConfiguredFid(context, fidToSave)
                    }
                },
                onSaveTags = { tagIds ->
                    tagRepository.replaceUserTags(dialog.id, tagIds)
                },
                onDelete = {
                    userRepository.remove(dialog.id)
                    ChaoxingHttpRequesterPool.invalidate(dialog.id)
                },
                onDismiss = { page.dismiss(dialog) },
                photoContent = { enabled ->
                    FacePhotoControlComponent(
                        phoneNumber = settingsPhoneNumber,
                        onStartCamera = { if (enabled) page.show(DialogState.Camera(dialog)) },
                        pendingCapturedBitmap = pendingFacePhotoBitmap,
                        onPendingCapturedBitmapHandled = { pendingPhoto = null }
                    )
                }
            )
        }
        else -> Unit
    }

    if (dialog == DialogState.Input) {
        SnackbarAlertDialog(onDismissRequest = {
            page.dismiss(DialogState.Input)
        }, confirmButton = {
            OutlinedButton(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                page.dismiss(DialogState.Input)
            }) {
                Text("关闭")
            }
        }, icon = {
            Icon(
                painterResource(R.drawable.ic_text_cursor_input),
                null,
                tint = MaterialTheme.colorScheme.primary
            )
        }, title = {
            Text("通过账号密码的形式添加他人的用户数据")
        }, text = { dialogSnackbarHost ->
            var phoneNumber by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            Column {
                CommonCardTip(
                    icon = R.drawable.ic_triangle_alert,
                    containerColor = Orange,
                    contentColor = Color.Black,
                    text = "在添加他人账号前请先取得对方同意。"
                )
                OutlinedTextField(
                    value = phoneNumber,
                    onValueChange = { phoneNumber = it },
                    label = { Text("手机号") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                var isPasswordVisible by remember { mutableStateOf(false) }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    visualTransformation = if (isPasswordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = {
                                val clip =
                                    context.getSystemService(ClipboardManager::class.java)?.primaryClip
                                val result = if (clip != null && clip.itemCount > 0) {
                                    clip.getItemAt(0).text
                                } else {
                                    null
                                }
                                val previousResult = if (clip != null && clip.itemCount > 1) {
                                    clip.getItemAt(1).text
                                } else {
                                    null
                                }
                                if (result.isNullOrEmpty()) {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                                    Toast.makeText(context, "读取剪切板失败", Toast.LENGTH_SHORT)
                                        .show()
                                } else {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                    val res1 = result.toString()
                                    val res2 = previousResult?.toString()
                                    val phoneRegex = Regex("^\\d{11}$")
                                    val pwdRegex = Regex("^[A-Za-z0-9\\p{Punct}]+$")

                                    if (res2 != null && phoneRegex.matches(res1) && pwdRegex.matches(
                                            res2
                                        )
                                    ) {
                                        phoneNumber = res1
                                        password = res2
                                    } else if (res2 != null && phoneRegex.matches(res2) && pwdRegex.matches(
                                            res1
                                        )
                                    ) {
                                        phoneNumber = res2
                                        password = res1
                                    } else {
                                        password = res1
                                    }
                                    isPasswordVisible = true
                                }
                            }) {
                                Icon(painterResource(R.drawable.ic_clipboard_copy), null)
                            }
                            IconButton(onClick = {
                                isPasswordVisible = !isPasswordVisible
                            }) {
                                Icon(
                                    if (isPasswordVisible) painterResource(R.drawable.ic_eye) else painterResource(
                                        R.drawable.ic_eye_closed
                                    ), null
                                )
                            }
                        }
                    }
                )
                Spacer(modifier = Modifier.height(4.dp))
                var isSubmittingLogin by remember { mutableStateOf(false) }
                Button(onClick = {
                    if (isSubmittingLogin) return@Button
                    isSubmittingLogin = true
                    coroutineScope.launch {
                        try {
                            runCatching {
                                ChaoxingHttpClient.checkSharedEntity(
                                    phoneNumber,
                                    password,
                                    context
                                )
                            }.onFailure {
                                it.snackbarReport(
                                    dialogSnackbarHost,
                                    coroutineScope,
                                    "检查登录失败",
                                    hapticFeedback
                                )
                            }.onSuccess { entity ->
                                runCatching {
                                    ChaoxingOtherUserHelper.saveOtherUser(
                                        context,
                                        entity
                                    )
                                }.onSuccess { result ->
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                    Toast.makeText(context, result.getResultTips(), Toast.LENGTH_SHORT)
                                        .show()
                                    page.dismiss(DialogState.Input)
                                }.onFailure { failure ->
                                    // 保存失败时保留弹窗，让用户在 dialogSnackbarHost 看到错误并重试
                                    failure.snackbarReport(
                                        dialogSnackbarHost,
                                        coroutineScope,
                                        "保存用户失败",
                                        hapticFeedback
                                    )
                                }
                            }
                        } finally {
                            isSubmittingLogin = false
                        }
                    }
                }, enabled = !isSubmittingLogin, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isSubmittingLogin) "添加中..." else "添加")
                }
            }
        })
    }
    if (dialog == DialogState.Link) {
        SnackbarAlertDialog(onDismissRequest = {
            page.dismiss(DialogState.Link)
        }, confirmButton = {
            OutlinedButton(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                page.dismiss(DialogState.Link)
            }) { Text("关闭") }
        }, title = {
            Text("通过文本链接的形式分享自己的用户数据")
        }, icon = {
            Icon(
                painterResource(R.drawable.ic_link),
                null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
        }, text = { dialogSnackbarHost ->
            Column {
                Text("对方将链接从浏览器打开即可导入你的用户数据（对方需更新到1.5版本及以上），或将链接粘贴到以下输入框中：")
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(inputUrl, onValueChange = {
                    inputUrl = it
                }, label = {
                    Text("链接")
                }, singleLine = true)
                Spacer(modifier = Modifier.height(6.dp))
                var isImportingLink by remember { mutableStateOf(false) }
                var isSharingLink by remember { mutableStateOf(false) }
                Row {
                    IconButton(onClick = {
                        val clip =
                            context.getSystemService(ClipboardManager::class.java)?.primaryClip
                        val result = if (clip != null && clip.itemCount > 0) {
                            clip.getItemAt(0).text
                        } else {
                            null
                        }
                        if (result.isNullOrEmpty()) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            Toast.makeText(context, "读取剪切板失败", Toast.LENGTH_SHORT).show()
                        } else {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                            inputUrl = result.toString()
                        }
                    }) {
                        Icon(painterResource(R.drawable.ic_clipboard_copy), null)
                    }
                    FilledTonalButton(onClick = {
                        if (isImportingLink) return@FilledTonalButton
                        if (inputUrl.isNotBlank()) {
                            val sharedEntity = runCatching {
                                ChaoxingOtherUserSharedEntity.parseFromShareText(inputUrl)
                            }.getOrNull()
                            if (sharedEntity == null) {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                                Toast.makeText(context, "链接格式错误", Toast.LENGTH_SHORT).show()
                                return@FilledTonalButton
                            }
                            isImportingLink = true
                            coroutineScope.launch {
                                try {
                                    runCatching {
                                        ChaoxingOtherUserHelper.saveOtherUser(
                                            context,
                                            sharedEntity
                                        )
                                    }.onSuccess { result ->
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                        Toast.makeText(
                                            context,
                                            result.getResultTips(),
                                            Toast.LENGTH_SHORT
                                        )
                                            .show()
                                        inputUrl = ""
                                        page.dismiss(DialogState.Link)
                                    }.onFailure { failure ->
                                        // 导入失败时保留弹窗，确保 dialogSnackbarHost 错误提示可见并可重试
                                        failure.snackbarReport(
                                            dialogSnackbarHost,
                                            coroutineScope,
                                            "导入失败",
                                            hapticFeedback
                                        )
                                    }
                                } finally {
                                    isImportingLink = false
                                }
                            }
                        } else {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            Toast.makeText(context, "链接不能为空", Toast.LENGTH_SHORT).show()
                        }
                    }, enabled = !isImportingLink, modifier = Modifier.weight(1f)) {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_user_round_plus),
                                contentDescription = "Add User"
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isImportingLink) "导入中..." else "从链接导入用户", fontSize = 16.sp)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Button(onClick = {
                    if (isSharingLink) return@Button
                    val currentClient = ChaoxingHttpClient.instance
                    if (currentClient == null) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                        dialogSnackbarHost.displaySnackbar("当前未登录，无法生成分享链接", coroutineScope)
                        return@Button
                    }
                    isSharingLink = true
                    coroutineScope.launch {
                        try {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            runCatching {
                                val sharedUrl = ChaoxingOtherUserHelper.getSharedUrl(
                                    context,
                                    importSharedEntity,
                                    if (attachFacePhotos) selectedSharedFaceObjectIds else emptyList(),
                                )
                                context.startActivity(Intent.createChooser(Intent().apply {
                                    action = Intent.ACTION_SEND
                                    type = "text/plain"
                                    putExtra(
                                        Intent.EXTRA_TEXT,
                                        "${currentClient.name} 的用户数据链接：$sharedUrl，复制文本后打开 StarSign 导入即可将此账号添加并为他代签。"
                                    )
                                    putExtra(
                                        Intent.EXTRA_TITLE,
                                        "${currentClient.name} 的用户数据链接"
                                    )
                                }, "分享自己的链接给他人"))
                            }.onFailure { throwable ->
                                throwable.snackbarReport(
                                    dialogSnackbarHost,
                                    coroutineScope,
                                    "生成分享链接失败",
                                    hapticFeedback
                                )
                            }
                        } finally {
                            isSharingLink = false
                        }
                    }
                }, enabled = !isSharingLink, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_share),
                            contentDescription = "Add User"
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("分享自己的链接给他人", fontSize = 16.sp)
                    }
                }

            }
        })
    }

    Box(
        modifier = Modifier
            .zIndex(0f)
            .fillMaxSize()
            .onGloballyPositioned { autoScroll.bounds = it.boundsInRoot() }
    ) {
        Column(
            modifier = Modifier
                .padding(8.dp, 0.dp)
                .verticalScroll(pageScrollState)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val qrcodeSize = remember { ChaoxingOtherUserHelper.getQRCodeSizeDp(context).dp }
            OtherUserCodePreview(qrCode, qrcodeSize)
            OtherUserPhotoSection(
                facePhotos = facePhotos.toList(),
                selectedIds = selectedSharedFaceObjectIds.toSet(),
                attachFacePhotos = attachFacePhotos,
                imageModel = { ChaoxingFaceHelper.getFaceImageFile(context, it) },
                onAttachChange = { checked ->
                    attachFacePhotos = checked
                    if (checked) {
                        selectedSharedFaceObjectIds.clear()
                        selectedSharedFaceObjectIds.addAll(facePhotos.map { it.objectId })
                    }
                },
                onToggle = { id ->
                    if (!selectedSharedFaceObjectIds.remove(id)) selectedSharedFaceObjectIds.add(id)
                }
            )
            OtherUserPageTips(
                isVisible = uiState.isDeviceTipVisible,
                onHelp = { page.show(DialogState.DeviceHelp) },
                onDismiss = userRepository::markDeviceTipRead
            )
            OtherUserActions { target ->
                if (target == DialogState.Scan) {
                    resetScanState()
                }
                page.show(target)
            }
            OtherUserList(
                rows = uiState.rows,
                isDeviceBadgeHidden = uiState.isDeviceBadgeHidden,
                isReorderEnabled = !isSavingUserOrder,
                reorderResetVersion = userReorderResetVersion,
                autoScroll = autoScroll,
                onMove = { from, to ->
                    if (isSavingUserOrder) {
                        userReorderResetVersion++
                    } else {
                        isSavingUserOrder = true
                        coroutineScope.launch {
                            try {
                                snackbarHost.displaySnackbar("正在保存新顺序...", coroutineScope)
                                runCatching { userRepository.move(from, to) }
                                    .onSuccess { snackbarHost.displaySnackbar("新顺序已保存", coroutineScope) }
                                    .onFailure {
                                        if (it !is CancellationException) userReorderResetVersion++
                                        it.snackbarReport(snackbarHost, coroutineScope, "保存用户顺序失败", hapticFeedback)
                                    }
                            } finally {
                                isSavingUserOrder = false
                            }
                        }
                    }
                },
                onSettings = { page.show(DialogState.Settings(it)) },
                onRepair = { page.show(DialogState.Repair(it)) },
                onOpen = { id ->
                    val session = uiState.sessionsById[id]
                    if (session != null) coroutineScope.launch {
                        runCatching {
                            ChaoxingHttpRequesterPool.getRequester(
                                context,
                                session.phoneNumber
                            ).toChaoxingHttpClient(context)
                        }.onSuccess { client ->
                            ChaoxingHttpClient.cloneInstance =
                                client
                            naviCloneCourseListScreen()
                        }.onFailure { failure ->
                            (failure as? ChaoxingUserSessionOutdatedException)
                                ?.let {
                                    coroutineScope.launch {
                                        runCatching {
                                            ChaoxingOtherUserHelper.markSessionObsoleted(
                                                session,
                                                context
                                            )
                                        }.onFailure { if (it is CancellationException) throw it }
                                    }
                                }
                            failure.snackbarReport(
                                snackbarHost,
                                coroutineScope,
                                "切换代签用户失败",
                                hapticFeedback
                            )
                        }
                    }
                }
            ) {
                OtherUserListTip(
                    isVisible = uiState.isListTipVisible,
                    onDismiss = userRepository::markListTipRead
                )
            }
        }
    }

    if (dialog is DialogState.ImportResult) {
        SnackbarAlertDialog(
            onDismissRequest = { page.dismiss(dialog) },
            title = { Text("导入成功") },
            text = { Text(dialog.tips) },
            confirmButton = {
                Button(
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        page.dismiss(dialog)
                    }
                ) {
                    Text("确定")
                }
            }
        )
    }
    AnimatedVisibility(
        isQRCodeScanning, enter = slideInHorizontally(
            initialOffsetX = { it },
            animationSpec = tween(300)
        ),
        exit = slideOutHorizontally(
            animationSpec = tween(400),
            targetOffsetX = { (it * 1.5).toInt() }
        )
    ) {
        Column(
            modifier = Modifier
                .zIndex(1f)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            QRCodeScanComponent(isQRCodeScanPause, isQRCodeParsing, onClose = {
                resetScanState()
                page.dismiss(DialogState.Scan)
            }, onScanResult = { qr ->
                coroutineScope.launch {
                    val sessionId = scanSessionId
                    if (!isActiveScanSession(sessionId) || isQRCodeScanPause.value) return@launch
                    isQRCodeParsing.value = true
                    isQRCodeScanPause.value = true
                    val parsed = runCatching {
                        withContext(Dispatchers.IO) {
                            ChaoxingOtherUserSharedEntity.parseFromQRCode(qr)
                        }
                    }
                    parsed.onFailure { failure ->
                        showScanError(failure, sessionId)
                    }.onSuccess { sharedEntity ->
                        if (!isActiveScanSession(sessionId)) return@launch
                        runCatching {
                            ChaoxingOtherUserHelper.saveOtherUser(context, sharedEntity)
                        }.onSuccess { result ->
                            if (!isActiveScanSession(sessionId)) return@launch
                            page.completeScan(result.getResultTips())
                            isQRCodeParsing.value = false
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                        }.onFailure { failure ->
                            showScanError(failure, sessionId)
                        }
                    }
                }
            }) {
                OtherUserScanHint(isQRCodeIllegal, qrcodeIllegalText)
            }
        }
    }
    AnimatedVisibility(
        dialog is DialogState.Camera, enter = slideInHorizontally(
            initialOffsetX = { it },
            animationSpec = tween(300)
        ),
        exit = slideOutHorizontally(
            animationSpec = tween(400),
            targetOffsetX = { (it * 1.5).toInt() }
        )
    ) {
        Column(
            modifier = Modifier
                .zIndex(1f)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            fun closeFacePhotoCamera() {
                if (dialog is DialogState.Camera) page.dismiss(dialog)
            }
            BackHandler(enabled = dialog is DialogState.Camera) { closeFacePhotoCamera() }

            CameraComponent(
                pictureCount = 1,
                isDefaultBackCamera = false,
            ) { pictures ->
                if (dialog is DialogState.Camera) {
                    pendingPhoto = pictures.firstOrNull()?.let { dialog.returnTo to it }
                    closeFacePhotoCamera()
                }
            }
        }
    }
}
