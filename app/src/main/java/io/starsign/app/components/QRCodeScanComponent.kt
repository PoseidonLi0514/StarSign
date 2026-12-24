/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.components

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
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
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionStatus
import com.google.accompanist.permissions.rememberPermissionState
import com.google.accompanist.permissions.shouldShowRationale
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.starsign.app.R
import io.starsign.app.data.settings.AppTooltipKey
import io.starsign.app.data.settings.TooltipRepository
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.decodePhotoBitmap
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.openAppPermissionSettings
import io.starsign.app.utilities.scaleDownToMaxDimension
import io.starsign.app.utilities.snackbarReport
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3Api::class)
@Composable
fun QRCodeScanComponent(
    isPause: MutableState<Boolean>,
    isLoading: MutableState<Boolean>,
    onClose: () -> Unit,
    onScanResult: (Barcode) -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    var hasRequestedPermission by rememberSaveable { mutableStateOf(false) }
    val cameraPermission = rememberPermissionState(android.Manifest.permission.CAMERA) {
        hasRequestedPermission = true
    }
    val hapticFeedback = LocalHapticFeedback.current
    val snackbarHostState = LocalSnackbarHostState.current
    val latestOnScanResult by rememberUpdatedState(onScanResult)

    if (cameraPermission.status == PermissionStatus.Granted) {
        val appContext = remember(context) { context.applicationContext }
        val tooltipRepository = remember(context) { TooltipRepository(context.chaoxingDataStore) }
        val lifecycleOwner = LocalLifecycleOwner.current
        val cameraExecutor = remember(appContext) { ContextCompat.getMainExecutor(appContext) }
        val cameraProviderFuture = remember(appContext) {
            ProcessCameraProvider.getInstance(appContext)
        }
        val previewView = remember(context) { PreviewView(context) }
        val controller = remember(context) {
            LifecycleCameraController(context).apply {
                previewView.controller = this
                isTapToFocusEnabled = true
                isPinchToZoomEnabled = true
                setEnabledUseCases(LifecycleCameraController.IMAGE_ANALYSIS)
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                    .build().let {
                        previewResolutionSelector = it
                        imageAnalysisResolutionSelector = it
                    }
                cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            }
        }
        val qrCodeDrawable = remember { QRCodeDrawable() }
        val isQrCodeOverlayAdded = remember { mutableStateOf(false) }
        val lastScannedValue = remember { mutableStateOf<String?>(null) }
        val isComponentActive = remember { AtomicBoolean(true) }

        DisposableEffect(Unit) {
            isComponentActive.set(true)
            onDispose {
                isComponentActive.set(false)
            }
        }

        // 相册选图在 IO 线程降采样解码后再交给短生命周期 BarcodeScanner，避免主线程 ANR/OOM 及与相机分析器关闭冲突。
        val photoPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri: Uri? ->
            if (uri == null || !isComponentActive.get()) return@rememberLauncherForActivityResult
            coroutineScope.launch {
                val decodeResult = runCatching {
                    withContext(Dispatchers.IO) {
                        val decoded = appContext.contentResolver.decodePhotoBitmap(uri)
                            ?.scaleDownToMaxDimension()
                        if (decoded != null && (!isActive || !isComponentActive.get())) {
                            if (!decoded.isRecycled) decoded.recycle()
                            return@withContext null
                        }
                        decoded
                    }
                }
                val decodedBitmap = decodeResult.getOrElse { throwable ->
                    if (throwable is CancellationException) throw throwable
                    if (isComponentActive.get()) {
                        throwable.snackbarReport(
                            snackbarHostState,
                            coroutineScope,
                            "无法处理选中的图片",
                            hapticFeedback
                        )
                    }
                    return@launch
                }
                if (decodedBitmap == null) {
                    if (isComponentActive.get()) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                        snackbarHostState.displaySnackbar("无法读取选中的图片", coroutineScope)
                    }
                    return@launch
                }

                if (!isComponentActive.get()) {
                    if (!decodedBitmap.isRecycled) decodedBitmap.recycle()
                    return@launch
                }

                val galleryScanner = createQrCodeScanner()
                val isCleanedUp = AtomicBoolean(false)
                fun cleanupResources() {
                    if (isCleanedUp.compareAndSet(false, true)) {
                        runCatching { galleryScanner.close() }
                        if (!decodedBitmap.isRecycled) {
                            decodedBitmap.recycle()
                        }
                    }
                }

                runCatching {
                    val inputImage = InputImage.fromBitmap(decodedBitmap, 0)
                    galleryScanner.process(inputImage)
                        .addOnSuccessListener { barcodes ->
                            if (!isComponentActive.get()) return@addOnSuccessListener
                            if (barcodes.isNotEmpty()) {
                                latestOnScanResult(barcodes[0])
                            } else {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                                snackbarHostState.displaySnackbar(
                                    "未能识别出二维码",
                                    coroutineScope
                                )
                            }
                        }
                        .addOnFailureListener {
                            if (!isComponentActive.get()) return@addOnFailureListener
                            it.snackbarReport(
                                snackbarHostState,
                                coroutineScope,
                                "无法处理选中的图片",
                                hapticFeedback
                            )
                        }
                        .addOnCompleteListener {
                            cleanupResources()
                        }
                }.onFailure { throwable ->
                    cleanupResources()
                    if (throwable is CancellationException) throw throwable
                    if (!isComponentActive.get()) return@onFailure
                    throwable.snackbarReport(
                        snackbarHostState,
                        coroutineScope,
                        "无法处理选中的图片",
                        hapticFeedback
                    )
                }
            }
        }

        DisposableEffect(lifecycleOwner) {
            var isDisposed = false
            val cameraBarcodeScanner = createQrCodeScanner()

            cameraProviderFuture.addListener({
                if (isDisposed || !isComponentActive.get()) return@addListener
                runCatching {
                    val cameraProvider = cameraProviderFuture.get()
                    if (isDisposed || !isComponentActive.get()) return@runCatching
                    cameraProvider.unbindAll()

                    controller.setImageAnalysisAnalyzer(
                        cameraExecutor,
                        MlKitAnalyzer(
                            listOf(cameraBarcodeScanner),
                            ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED,
                            cameraExecutor
                        ) { result ->
                            if (isDisposed || !isComponentActive.get()) return@MlKitAnalyzer
                            result?.let { analysisResult ->
                                val barcodeResult = analysisResult.getValue(cameraBarcodeScanner)
                                if (barcodeResult.isNullOrEmpty()) {
                                    if (isQrCodeOverlayAdded.value) {
                                        previewView.overlay.clear()
                                        isQrCodeOverlayAdded.value = false
                                    }
                                    return@MlKitAnalyzer
                                }
                                val barcode = barcodeResult[0]
                                qrCodeDrawable.updateBoundingBox(barcode.boundingBox)
                                if (!isQrCodeOverlayAdded.value) {
                                    previewView.overlay.add(qrCodeDrawable)
                                    isQrCodeOverlayAdded.value = true
                                }
                                if (!isPause.value) {
                                    val rawValue = barcode.rawValue
                                    if (rawValue != null && rawValue != lastScannedValue.value) {
                                        lastScannedValue.value = rawValue
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.ContextClick
                                        )
                                    }
                                    latestOnScanResult(barcode)
                                }
                            }
                        }
                    )

                    controller.bindToLifecycle(lifecycleOwner)
                }.onFailure {
                    it.snackbarReport(
                        snackbarHostState,
                        coroutineScope,
                        "扫码相机初始化失败",
                        hapticFeedback
                    )
                }
            }, cameraExecutor)

            onDispose {
                isDisposed = true
                // 仅解绑当前 LifecycleCameraController 持有的用例，避免过渡动画重叠期误杀新挂载的相机/扫码器。
                runCatching { controller.clearImageAnalysisAnalyzer() }
                runCatching { controller.unbind() }
                runCatching { cameraBarcodeScanner.close() }
                runCatching { previewView.overlay.clear() }
                isQrCodeOverlayAdded.value = false
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (isLoading.value) {
                CenterCircularProgressIndicator()
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .zIndex(1f)
                    .padding(22.dp)
            ) {
                val qrcodeSupportScanFromGalleryTooltipState =
                    rememberTooltipState(isPersistent = true)
                LaunchedEffect(Unit) {
                    if (!tooltipRepository.isLearnt(AppTooltipKey.QRCODE_SUPPORT_SCAN_FROM_GALLERY)) {
                        qrcodeSupportScanFromGalleryTooltipState.show()
                    }
                }
                TooltipBox(
                    onDismissRequest = {},
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                        TooltipAnchorPosition.Start,
                        spacingBetweenTooltipAndAnchor = 12.dp
                    ),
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
                                    "现在可以从相册扫描二维码了。",
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.ContextClick
                                        )
                                        qrcodeSupportScanFromGalleryTooltipState.dismiss()
                                        coroutineScope.launch(Dispatchers.IO) {
                                            tooltipRepository.markLearnt(
                                                AppTooltipKey.QRCODE_SUPPORT_SCAN_FROM_GALLERY
                                            )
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
                    state = qrcodeSupportScanFromGalleryTooltipState
                ) {
                    FloatingActionButton(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        }
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_images),
                            contentDescription = "Scan from Gallery"
                        )
                    }
                }
            }
            AndroidView(
                factory = { previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(0f)
            )
            Button(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onClose()
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .offset(y = 20.dp)
            ) {
                Icon(painterResource(R.drawable.ic_arrow_left), "返回")
            }

            content()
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
            val text = when {
                cameraPermission.status.shouldShowRationale -> "相机权限已拒绝，点击按钮再次请求"
                isPermanentlyDenied -> "相机权限已被禁止，请前往系统设置开启"
                else -> "需要相机权限以扫描二维码"
            }
            Text(text = text)
            Spacer(modifier = Modifier.height(8.dp))
            if (isPermanentlyDenied) {
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    context.openAppPermissionSettings()
                }) {
                    Text("前往系统设置")
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    cameraPermission.launchPermissionRequest()
                }) {
                    Text("再次请求权限")
                }
            } else {
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    cameraPermission.launchPermissionRequest()
                }) {
                    Text("点击获取权限")
                }
            }
        }
    }
}

private fun createQrCodeScanner(): BarcodeScanner {
    return BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
    )
}

class QRCodeDrawable : Drawable() {
    private val paint = Paint().apply {
        color = Color.RED
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }

    private var boundingBox: Rect? = null

    fun updateBoundingBox(boundingBox: Rect?) {
        this.boundingBox = boundingBox
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        boundingBox?.let {
            val rectF = RectF(it)
            canvas.drawRoundRect(rectF, 16F, 16F, paint)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated(
        "Deprecated in Java",
        ReplaceWith("PixelFormat.TRANSLUCENT", "android.graphics.PixelFormat")
    )
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
