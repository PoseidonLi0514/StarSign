/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.components

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionStatus
import com.google.accompanist.permissions.rememberPermissionState
import com.google.accompanist.permissions.shouldShowRationale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.starsign.app.R
import io.starsign.app.data.settings.AppTooltipKey
import io.starsign.app.data.settings.TooltipRepository
import io.starsign.app.data.settings.isLearnt
import io.starsign.app.ui.theme.FontGilroy
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.decodeCapturedBitmap
import io.starsign.app.utilities.decodePhotoBitmap
import io.starsign.app.utilities.openAppPermissionSettings
import io.starsign.app.utilities.readJpegBytes
import io.starsign.app.utilities.scaleDownToMaxDimension
import io.starsign.app.utilities.snackbarReport
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CameraComponent(
    pictureCount: Int = 1,
    content: @Composable (() -> Unit)? = null,
    onNextPhoto: (() -> Unit)? = null,
    isDefaultBackCamera: Boolean = true,
    onPictureResult: (List<Bitmap>) -> Unit
) {
    var hasRequestedPermission by rememberSaveable { mutableStateOf(false) }
    val cameraPermission = rememberPermissionState(android.Manifest.permission.CAMERA) {
        hasRequestedPermission = true
    }
    val hapticFeedback = LocalHapticFeedback.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val tooltipRepository = remember(context) { TooltipRepository(context.chaoxingDataStore) }
    val latestOnPictureResult by rememberUpdatedState(onPictureResult)
    val latestOnNextPhoto by rememberUpdatedState(onNextPhoto)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val snackbarHost = LocalSnackbarHostState.current
        if (cameraPermission.status == PermissionStatus.Granted) {
            val appContext = remember(context) { context.applicationContext }
            val cameraExecutor = remember(appContext) { ContextCompat.getMainExecutor(appContext) }
            val future = remember(appContext) { ProcessCameraProvider.getInstance(appContext) }
            val imageCapture = remember { ImageCapture.Builder().build() }
            val previewView = remember(context) { PreviewView(context) }
            val preview = remember { Preview.Builder().build() }
            var takeImage by remember { mutableStateOf<Bitmap?>(null) }
            val takeProcessedImage by remember(takeImage) {
                derivedStateOf { takeImage?.asImageBitmap() }
            }
            var isBackCamera by remember(isDefaultBackCamera) {
                mutableStateOf(isDefaultBackCamera)
            }
            val lifecycleOwner = LocalLifecycleOwner.current
            val photoList = remember { mutableListOf<Bitmap>() }
            var lastPictureCount by remember { mutableIntStateOf(pictureCount) }
            var needTakePictureCount by remember { mutableIntStateOf(pictureCount) }
            var isPictureResultDelivered by remember { mutableStateOf(false) }
            var isCapturing by remember { mutableStateOf(false) }
            val isComponentActive = remember { AtomicBoolean(true) }

            fun Bitmap.recycleSafely() {
                if (!isRecycled) {
                    runCatching { recycle() }
                }
            }

            fun clearUndeliveredPhotos() {
                if (!isPictureResultDelivered) {
                    photoList.forEach { it.recycleSafely() }
                }
                photoList.clear()
            }

            DisposableEffect(Unit) {
                isComponentActive.set(true)
                onDispose {
                    isComponentActive.set(false)
                    takeImage = null
                    clearUndeliveredPhotos()
                }
            }

            LaunchedEffect(pictureCount) {
                if (pictureCount != lastPictureCount) {
                    clearUndeliveredPhotos()
                    lastPictureCount = pictureCount
                    needTakePictureCount = pictureCount
                    isPictureResultDelivered = false
                }
            }

            LaunchedEffect(takeImage) {
                if (takeImage != null) {
                    delay(500.milliseconds)
                    takeImage = null
                }
            }

            // 单所有权相机绑定：前后摄切换通过 isBackCamera 键驱动重绑，销毁前使用 isDisposed 拦截延迟回调。
            DisposableEffect(lifecycleOwner, isBackCamera) {
                var isDisposed = false
                var boundProvider: ProcessCameraProvider? = null
                future.addListener({
                    if (isDisposed || !isComponentActive.get()) return@addListener
                    runCatching {
                        val cameraProvider = future.get()
                        if (isDisposed || !isComponentActive.get()) return@runCatching
                        boundProvider = cameraProvider
                        cameraProvider.unbindAll()
                        preview.surfaceProvider = previewView.surfaceProvider
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            if (isBackCamera) {
                                CameraSelector.DEFAULT_BACK_CAMERA
                            } else {
                                CameraSelector.DEFAULT_FRONT_CAMERA
                            },
                            preview,
                            imageCapture
                        )
                    }.onFailure {
                        it.snackbarReport(
                            snackbarHost,
                            coroutineScope,
                            "相机初始化失败",
                            hapticFeedback
                        )
                    }
                }, cameraExecutor)

                onDispose {
                    isDisposed = true
                    // 仅解绑当前组件持有的用例，避免 400ms 退场动画期间误杀刚挂载的新相机/扫码会话。
                    runCatching {
                        val provider = boundProvider ?: if (future.isDone) future.get() else null
                        provider?.unbind(preview, imageCapture)
                    }
                    preview.surfaceProvider = null
                }
            }

            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize()
            )

            fun addCapturedPhoto(bitmap: Bitmap): Boolean {
                if (!isComponentActive.get() || isPictureResultDelivered || photoList.size >= pictureCount) {
                    bitmap.recycleSafely()
                    return false
                }
                photoList.add(bitmap)
                takeImage = bitmap
                needTakePictureCount = pictureCount - photoList.size
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                if (needTakePictureCount <= 0) {
                    isPictureResultDelivered = true
                    latestOnPictureResult(photoList.toList())
                } else {
                    latestOnNextPhoto?.invoke()
                }
                return true
            }

            Box(modifier = Modifier.align(Alignment.Center)) {
                AnimatedContent(
                    takeProcessedImage,
                    modifier = Modifier.zIndex(2f),
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(220, delayMillis = 90)) +
                            scaleIn(
                                initialScale = 0.96f,
                                animationSpec = tween(220, delayMillis = 90)
                            ) +
                            slideInHorizontally(
                                animationSpec = tween(220, delayMillis = 90),
                                initialOffsetX = { -it / 4 }
                            ))
                            .togetherWith(
                                fadeOut(animationSpec = tween(180)) + slideOutHorizontally(
                                    animationSpec = tween(180),
                                    targetOffsetX = { it / 4 }
                                )
                            )
                    }
                ) { processedImage ->
                    if (processedImage != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize(0.8f)
                                .border(4.dp, Color.White, RectangleShape)
                        ) {
                            Image(processedImage, null)
                        }
                    }
                }
            }

            val gallerySingle = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.PickVisualMedia(),
                onResult = { uri ->
                    if (uri == null || !isComponentActive.get()) return@rememberLauncherForActivityResult
                    coroutineScope.launch(Dispatchers.IO) {
                        val decoded = runCatching {
                            appContext.contentResolver.decodePhotoBitmap(uri)
                                ?.scaleDownToMaxDimension()
                                ?: throw ChaoxingPredictableException("无法读取图片")
                        }.onFailure {
                            if (it is CancellationException) throw it
                        }
                        var isTransferred = false
                        try {
                            withContext(Dispatchers.Main) {
                                if (!isComponentActive.get()) return@withContext
                                decoded.onSuccess { bitmap ->
                                    isTransferred = true
                                    addCapturedPhoto(bitmap)
                                }.onFailure {
                                    it.snackbarReport(
                                        snackbarHost,
                                        coroutineScope,
                                        "选择图片失败",
                                        hapticFeedback
                                    )
                                }
                            }
                        } finally {
                            if (!isTransferred) {
                                decoded.getOrNull()?.recycleSafely()
                            }
                        }
                    }
                }
            )
            val galleryMultiple = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.PickMultipleVisualMedia(),
                onResult = { uris ->
                    if (uris.isEmpty() || !isComponentActive.get()) return@rememberLauncherForActivityResult
                    coroutineScope.launch(Dispatchers.IO) {
                        val decodedBitmaps = mutableListOf<Bitmap>()
                        val decodedList = runCatching {
                            uris.forEach { uri ->
                                val bitmap = appContext.contentResolver.decodePhotoBitmap(uri)
                                    ?.scaleDownToMaxDimension()
                                    ?: throw ChaoxingPredictableException("无法读取图片")
                                decodedBitmaps.add(bitmap)
                            }
                            decodedBitmaps.toList()
                        }.onFailure {
                            decodedBitmaps.forEach { bitmap -> bitmap.recycleSafely() }
                            decodedBitmaps.clear()
                            if (it is CancellationException) throw it
                        }
                        var isTransferred = false
                        try {
                            withContext(Dispatchers.Main) {
                                if (!isComponentActive.get()) return@withContext
                                decodedList.onSuccess { bitmaps ->
                                    isTransferred = true
                                    bitmaps.forEach { addCapturedPhoto(it) }
                                }.onFailure {
                                    it.snackbarReport(
                                        snackbarHost,
                                        coroutineScope,
                                        "选择图片失败",
                                        hapticFeedback
                                    )
                                }
                            }
                        } finally {
                            if (!isTransferred) {
                                decodedList.getOrNull()?.forEach { bitmap -> bitmap.recycleSafely() }
                            }
                        }
                    }
                }
            )

            val tooltipState = rememberTooltipState(isPersistent = true)
            var tooltipText by remember { mutableStateOf("") }
            LaunchedEffect(Unit) {
                val learnt = tooltipRepository.readLearntTooltips()
                if (!learnt.isLearnt(AppTooltipKey.CAMERA_SELECTED_MULTIPLE_IMAGES_FROM_GALLERY) &&
                    pictureCount > 1
                ) {
                    tooltipText = "点击可以从图库选择多张图片，一次就可以上传完毕"
                    tooltipState.show()
                } else if (!learnt.isLearnt(AppTooltipKey.CAMERA_SELECTED_FROM_GALLERY)) {
                    tooltipText = "点击可以从图库选择现有图片"
                    tooltipState.show()
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .zIndex(1f)
                        .padding(22.dp)
                ) {
                    TooltipBox(
                        onDismissRequest = {},
                        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                            TooltipAnchorPosition.Start,
                            13.dp
                        ),
                        modifier = Modifier.zIndex(2f),
                        hasAction = true,
                        tooltip = {
                            RichTooltip(
                                maxWidth = 200.dp,
                                caretShape = TooltipDefaults.caretShape(DpSize(14.dp, 7.dp))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(2.dp, 6.dp, 0.dp, 6.dp)
                                ) {
                                    Text(
                                        tooltipText,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            tooltipState.dismiss()
                                            coroutineScope.launch(Dispatchers.IO) {
                                                if (pictureCount > 1) {
                                                    tooltipRepository.markLearnt(
                                                        AppTooltipKey.CAMERA_SELECTED_FROM_GALLERY,
                                                        AppTooltipKey.CAMERA_SELECTED_MULTIPLE_IMAGES_FROM_GALLERY
                                                    )
                                                } else {
                                                    tooltipRepository.markLearnt(
                                                        AppTooltipKey.CAMERA_SELECTED_FROM_GALLERY
                                                    )
                                                }
                                            }
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.ic_x),
                                            contentDescription = "关闭提示"
                                        )
                                    }
                                }
                            }
                        },
                        state = tooltipState
                    ) {
                        val isMultipleImageButton = pictureCount > 1 && needTakePictureCount > 1
                        Column {
                            FloatingActionButton(onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                if (isMultipleImageButton) {
                                    galleryMultiple.launch(
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                                            isOrderedSelection = true,
                                            maxItems = needTakePictureCount
                                        )
                                    )
                                } else {
                                    gallerySingle.launch(
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly
                                        )
                                    )
                                }
                            }) {
                                Crossfade(isMultipleImageButton) { isMultiple ->
                                    if (isMultiple) {
                                        Icon(
                                            painterResource(R.drawable.ic_images),
                                            null,
                                            modifier = Modifier.size(32.dp)
                                        )
                                    } else {
                                        Icon(
                                            painterResource(R.drawable.ic_image),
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
            Box(
                modifier = Modifier
                    .padding(12.dp)
                    .zIndex(1f)
                    .align(Alignment.TopEnd)
            ) {
                IconButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isBackCamera = !isBackCamera
                }) {
                    Icon(painterResource(R.drawable.ic_switch_camera), null, tint = Color.White)
                }
            }
            content?.let {
                Column(
                    modifier = Modifier
                        .padding(12.dp)
                        .align(Alignment.TopStart)
                ) {
                    it()
                }
            }
            Surface(
                onClick = {
                    if (isCapturing || isPictureResultDelivered || !isComponentActive.get()) {
                        return@Surface
                    }
                    isCapturing = true
                    imageCapture.takePicture(
                        cameraExecutor,
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val rotationDegrees = image.imageInfo.rotationDegrees
                                val jpegBytes = runCatching {
                                    image.use { it.readJpegBytes() }
                                }.getOrElse {
                                    if (!isComponentActive.get()) return
                                    isCapturing = false
                                    it.snackbarReport(
                                        snackbarHost,
                                        coroutineScope,
                                        "拍照失败",
                                        hapticFeedback
                                    )
                                    return
                                }
                                if (!isComponentActive.get()) return
                                coroutineScope.launch(Dispatchers.IO) {
                                    val result = runCatching {
                                        jpegBytes.decodeCapturedBitmap(
                                            rotationDegrees = rotationDegrees
                                        ).scaleDownToMaxDimension()
                                    }.onFailure {
                                        if (it is CancellationException) throw it
                                    }
                                    var isTransferred = false
                                    try {
                                        withContext(Dispatchers.Main) {
                                            if (!isComponentActive.get()) return@withContext
                                            isCapturing = false
                                            result.onSuccess { bitmap ->
                                                isTransferred = true
                                                addCapturedPhoto(bitmap)
                                            }.onFailure {
                                                it.snackbarReport(
                                                    snackbarHost,
                                                    coroutineScope,
                                                    "照片解析失败，请重新拍摄",
                                                    hapticFeedback
                                                )
                                            }
                                        }
                                    } finally {
                                        if (!isTransferred) {
                                            result.getOrNull()?.recycleSafely()
                                        }
                                    }
                                }
                            }

                            override fun onError(exception: ImageCaptureException) {
                                if (!isComponentActive.get()) return
                                isCapturing = false
                                exception.snackbarReport(
                                    snackbarHost,
                                    coroutineScope,
                                    "拍照失败",
                                    hapticFeedback
                                )
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                                super.onError(exception)
                            }
                        }
                    )
                },
                color = Color.White,
                shape = CircleShape,
                modifier = Modifier
                    .padding(18.dp, 100.dp)
                    .size(70.dp)
                    .align(Alignment.BottomCenter)
            ) {
                if (pictureCount > 1) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Crossfade(needTakePictureCount) { remaining ->
                            Text(
                                text = remaining.toString(),
                                color = Color.Black,
                                fontSize = 32.sp,
                                textAlign = TextAlign.Center,
                                fontFamily = FontGilroy
                            )
                        }
                    }
                }
            }
        } else {
            val isPermanentlyDenied =
                hasRequestedPermission && !cameraPermission.status.shouldShowRationale
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    when {
                        cameraPermission.status.shouldShowRationale -> "拍照权限已拒绝，请重新授予相机权限"
                        isPermanentlyDenied -> "拍照权限已被禁止，请前往系统设置开启相机权限"
                        else -> "请授予应用拍照权限"
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (isPermanentlyDenied) {
                    Button(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            context.openAppPermissionSettings()
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("前往系统设置")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            cameraPermission.launchPermissionRequest()
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("再次请求权限")
                    }
                } else {
                    Button(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            cameraPermission.launchPermissionRequest()
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("授予")
                    }
                }
            }
        }
    }
}
