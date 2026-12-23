/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.components.SnackbarAlertDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport
import java.io.File

/** 展示临时人脸图片，并把保存相册的副作用限制在展示层。 */
@Composable
internal fun OtherUserInspectedFaceImageDialog(
    image: Any,
    imageLoader: ImageLoader,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    var isSavingFaceImage by remember(image) { mutableStateOf(false) }
    val objectId = when (image) {
        is File -> image.nameWithoutExtension
        is String -> image.substringBefore("/origin").substringAfterLast("/")
        else -> image.toString()
    }
    SnackbarAlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("人脸照片详情") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AsyncImage(
                    model = image,
                    imageLoader = imageLoader,
                    contentDescription = "人脸识别照片大图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                )
                Text("图片ID: $objectId")
            }
        },
        confirmButton = {
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onDismissRequest()
            }) { Text("关闭") }
        },
        dismissButton = {
            val dialogSnackbarHost = LocalSnackbarHostState.current
            OutlinedButton(
                enabled = !isSavingFaceImage,
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    coroutineScope.launch {
                        isSavingFaceImage = true
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val bitmap: Bitmap = when (image) {
                                    is File -> BitmapFactory.decodeFile(image.absolutePath)
                                        ?: throw IllegalStateException("读取人脸照片失败")

                                    is String -> {
                                        val result = imageLoader.execute(
                                            ImageRequest.Builder(context).data(image).build()
                                        )
                                        (result as? SuccessResult)?.image?.toBitmap()
                                            ?: ChaoxingHttpClient.instance!!.newCall(
                                                Request.Builder().url(image).build()
                                            ).execute().use { response ->
                                                response.body.byteStream().use { stream ->
                                                    BitmapFactory.decodeStream(stream)
                                                        ?: throw IllegalStateException("读取人脸照片失败")
                                                }
                                            }
                                    }

                                    else -> throw IllegalStateException("读取人脸照片失败")
                                }
                                val values = ContentValues().apply {
                                    put(MediaStore.Images.Media.DISPLAY_NAME, "face_$objectId.jpg")
                                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        put(
                                            MediaStore.Images.Media.RELATIVE_PATH,
                                            Environment.DIRECTORY_PICTURES
                                        )
                                        put(MediaStore.Images.Media.IS_PENDING, 1)
                                    }
                                }
                                val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    MediaStore.Images.Media.getContentUri(
                                        MediaStore.VOLUME_EXTERNAL_PRIMARY
                                    )
                                } else {
                                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                                }
                                val uri = context.contentResolver.insert(collection, values)
                                    ?: throw IllegalStateException("创建图片文件失败")
                                context.contentResolver.openOutputStream(uri)?.use { output ->
                                    bitmap.compress(Bitmap.CompressFormat.JPEG, 100, output)
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    values.clear()
                                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                                    context.contentResolver.update(uri, values, null, null)
                                }
                            }
                        }.onSuccess {
                            dialogSnackbarHost.displaySnackbar(
                                "人脸照片已保存到相册",
                                coroutineScope
                            )
                        }.onFailure {
                            it.snackbarReport(
                                dialogSnackbarHost,
                                coroutineScope,
                                "保存人脸照片失败",
                                hapticFeedback
                            )
                        }
                        isSavingFaceImage = false
                    }
                }
            ) { Text("保存") }
        }
    )
}
