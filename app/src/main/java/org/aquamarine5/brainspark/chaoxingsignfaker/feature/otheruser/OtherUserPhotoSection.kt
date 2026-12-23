/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingFaceHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingFaceRecognitionImage

@Composable
internal fun OtherUserPhotoSection(
    facePhotos: List<ChaoxingFaceRecognitionImage>,
    selectedIds: Set<String>,
    attachFacePhotos: Boolean,
    imageModel: (String) -> Any?,
    onAttachChange: (Boolean) -> Unit,
    onToggle: (String) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    var facePhotosExpanded by remember { mutableStateOf(false) }
    var inspectedFacePhotoObjectId by remember { mutableStateOf<String?>(null) }
    SideEffect(inspectedFacePhotoObjectId, facePhotos.toList()) {
        if (inspectedFacePhotoObjectId != null &&
            facePhotos.none { it.objectId == inspectedFacePhotoObjectId }
        ) {
            inspectedFacePhotoObjectId = null
        }
    }
    inspectedFacePhotoObjectId?.let { objectId ->
        val photo = facePhotos.firstOrNull { it.objectId == objectId }
        if (photo != null) {
            SnackbarAlertDialog(
                onDismissRequest = { inspectedFacePhotoObjectId = null },
                title = { Text("人脸识别照片") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AsyncImage(
                            model = imageModel(photo.objectId),
                            contentDescription = "人脸识别照片",
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f),
                        )
                        Text("使用次数: ${photo.useCount}")
                        Text("图片ID: ${photo.objectId}")
                        Text("此前是否人脸识别失败过: ${if (photo.isFailureBefore) "是" else "否"}")
                    }
                },
                confirmButton = {
                    val isPhotoAttached =
                        photo.objectId in selectedIds
                    Button(onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onToggle(photo.objectId)
                        inspectedFacePhotoObjectId = null
                    }) {
                        Text(if (isPhotoAttached) "取消附带此张照片" else "附带此张照片")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        inspectedFacePhotoObjectId = null
                    }) { Text("关闭") }
                },
            )
        }
    }
    var isFaceLoadImagesTipsDialog by remember { mutableStateOf(false) }
    if (isFaceLoadImagesTipsDialog) {
        AlertDialog(
            onDismissRequest = { isFaceLoadImagesTipsDialog = false },
            title = { Text("新版本的功能") },
            icon = {
                Icon(
                    painterResource(R.drawable.ic_sparkles),
                    null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(buildAnnotatedString {
                        append("▪ 在1.17.0的新版本里，你可以拍摄或上传自己的人脸识别照片，并通过支持的方式（二维码或链接形式均支持，账密方式暂不支持自动添加）把你的账户信息附带着你的人脸识别照片分享给其他使用 StarSign 的用户，这样对方就可以在他的设备为你代签有人脸认证的签到了！\n")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append("▪ 注意：如果勾选此选项，则代表你的人脸识别照片会被分享给对方，对方可以看见你分享的所有人脸识别照片，并且无法远程删除。")
                        }
                        append("\n▪ 若你不想分享某张人脸识别照片，点击【展开人脸识别照片】后选择不想分享的照片，在对话框点击【取消附带此张照片】即可。StarSign 推荐用户分享尽可能多的照片以避免被服务器判断为异常请求。")
                        append("\n▪ 如果你没有分享你的人脸识别照片给对方，StarSign 可以选择调取你在学习通服务器设置的第一张人脸识别照片信息作为模板，进行风格化处理后作为你的签到人脸识别照片。对方不会看见你的这张照片。")
                        append("\n▪ 所有的人脸识别照片都会存储到本地，并上传到学习通服务器上以进行签到操作，但 StarSign 并不会收集你的照片信息。")
                    })
                }
            },
            confirmButton = {
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isFaceLoadImagesTipsDialog = false
                }) {
                    Text("确定")
                }
            }
        )
    }

    if (facePhotos.isNotEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = attachFacePhotos,
                    onCheckedChange = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onAttachChange(it)
                    },
                )
                Text(
                    buildAnnotatedString {
                        append("同时附带你的人脸识别照片供其他人代签使用，")
                        withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) {
                            append("对方会收到以下照片")
                        }
                        append("。")
                    },
                    modifier = Modifier
                        .clickable(role = Role.Button) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onAttachChange(!attachFacePhotos)
                        }
                        .weight(1f),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                )
                IconButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isFaceLoadImagesTipsDialog = true
                }) {
                    Icon(
                        painterResource(R.drawable.ic_circle_question_mark),
                        null,
                        tint = Color.Gray,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            TextButton(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    facePhotosExpanded = !facePhotosExpanded
                },
                modifier = Modifier
                    .padding(start = 36.dp)
                    .height(20.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                Text(
                    if (facePhotosExpanded) "收起人脸识别照片" else "展开人脸识别照片",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            AnimatedVisibility(visible = facePhotosExpanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 48.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    facePhotos.forEach { photo ->
                        val isAttached =
                            attachFacePhotos && photo.objectId in selectedIds
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    inspectedFacePhotoObjectId = photo.objectId
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            val blurRadius by animateDpAsState(
                                if (!isAttached) 6.dp else 0.dp,
                                animationSpec = tween(200, easing = LinearOutSlowInEasing)
                            )
                            AsyncImage(
                                model = remember(photo) { imageModel(photo.objectId) },
                                contentDescription = "人脸识别照片",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(blurRadius),
                                contentScale = ContentScale.Crop
                            )
                            this@Row.AnimatedVisibility(
                                !isAttached,
                                enter = scaleIn(
                                    tween(200, easing = LinearOutSlowInEasing),
                                    initialScale = 0.5f
                                ) + fadeIn(tween(200)),
                                exit = scaleOut(
                                    tween(200, easing = LinearOutSlowInEasing),
                                    targetScale = 0.5f
                                ) + fadeOut(tween(200))
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_x),
                                    null,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OtherUserPhotoDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val hapticFeedback = LocalHapticFeedback.current
    var isControlFaceImageNewFeatureDialog by remember { mutableStateOf(false) }
    if (isControlFaceImageNewFeatureDialog) {
        AlertDialog(
            onDismissRequest = {
                isControlFaceImageNewFeatureDialog = false
            }, title = { Text("新版本的功能") },
            icon = {
                Icon(
                    painterResource(R.drawable.ic_sparkles),
                    null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
            }, text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(buildString {
                        append("▪ 在这里你可以管理自己和任何代签用户的人脸识别照片，每次签到时会随机选择一张存储的人脸识别照片进行签到。每个人最多可以上传${ChaoxingFaceHelper.MAX_FACE_IMAGES}张照片，仅支持竖屏照片。StarSign 推荐每个用户上传尽可能多的人脸识别照片，以避免同一张照片多次复用被服务器判断为异常签到。")
                        append("\n▪ 你可以使用二维码或链接方式把你的人脸识别照片分享给其他使用 StarSign 的用户，这样对方就可以在他的设备为你代签有人脸认证的签到。但目前不支持将代签用户的人脸识别照片分享给其他人。")
                        append("\n▪ 如果你没有分享你的人脸识别照片给对方，StarSign 可以选择调取你在学习通服务器设置的第一张人脸识别照片信息作为模板，进行风格化处理后作为你的签到人脸识别照片。对方不会看见你的这张照片。")
                        append("\n▪ 所有的人脸识别照片都会存储到本地，并上传到学习通服务器上以进行签到操作，但 StarSign 并不会收集你的照片信息。")
                    })
                }
            },
            confirmButton = {
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isControlFaceImageNewFeatureDialog = false
                }) {
                    Text("确定")
                }
            }
        )
    }
    SnackbarAlertDialog(
        onDismissRequest = { onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("管理人脸照片")
                IconButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isControlFaceImageNewFeatureDialog = true
                }) {
                    Icon(
                        painterResource(R.drawable.ic_info),
                        null,
                        modifier = Modifier.size(24.dp),
                        tint = Color.Gray
                    )
                }
            }
        },
        text = {
            content()
        },
        confirmButton = {
            OutlinedButton(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onDismiss()
            }) {
                Text("关闭")
            }
        },
        icon = {
            Icon(
                painterResource(R.drawable.ic_scan_face),
                null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
        }
    )
}
