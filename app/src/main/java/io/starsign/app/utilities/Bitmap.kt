/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.utilities

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.camera.core.ImageProxy
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.graphics.scale
import coil3.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

val LocalImageLoader = staticCompositionLocalOf<ImageLoader> { error("ImageLoader not provided") }

const val MAX_DECODE_DIMENSION = 3072

suspend fun randomizeStylizeImage(bitmap: Bitmap): Bitmap = withContext(Dispatchers.IO) {
    val cropRatio = 0.90f + Random.nextFloat() * 0.09f
    val cropWidth = (bitmap.width * cropRatio).toInt().coerceAtLeast(1)
    val cropHeight = (bitmap.height * cropRatio).toInt().coerceAtLeast(1)
    val cropped = Bitmap.createBitmap(
        bitmap,
        Random.nextInt(bitmap.width - cropWidth + 1),
        Random.nextInt(bitmap.height - cropHeight + 1),
        cropWidth,
        cropHeight
    )
    val angle = Random.nextFloat() * 10f - 5f
    val radians = Math.toRadians(abs(angle.toDouble()))
    val sinValue = sin(radians)
    val cosValue = cos(radians)
    val heightRatio = cropHeight.toDouble() / cropWidth.toDouble()
    val safeWidth = minOf(
        cropWidth / (cosValue + sinValue * heightRatio),
        cropHeight / (sinValue + cosValue * heightRatio)
    ).toInt().coerceIn(1, cropWidth)
    val safeHeight = (safeWidth * heightRatio).toInt().coerceIn(1, cropHeight)
    val rotated = Bitmap.createBitmap(
        cropped, 0, 0, cropped.width, cropped.height,
        Matrix().apply { postRotate(angle) }, true
    )
    val result = Bitmap.createBitmap(
        rotated,
        (rotated.width - safeWidth) / 2,
        (rotated.height - safeHeight) / 2,
        safeWidth,
        safeHeight
    )
    if (rotated !== cropped && rotated !== result) rotated.recycle()
    if (cropped !== result) cropped.recycle()
    ByteArrayOutputStream().use { out ->
        result.compress(Bitmap.CompressFormat.JPEG, 90, out)
        val compressed =
            BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
        if (compressed != null) {
            if (compressed !== result) result.recycle()
            compressed
        } else {
            result
        }
    }
}

fun Bitmap.scaleDownToMaxDimension(maxDimension: Int = MAX_DECODE_DIMENSION): Bitmap {
    val largest = maxOf(width, height)
    if (largest <= maxDimension || width <= 0 || height <= 0) return this
    val ratio = maxDimension / largest.toFloat()
    val targetWidth = (width * ratio).toInt().coerceAtLeast(1)
    val targetHeight = (height * ratio).toInt().coerceAtLeast(1)
    val scaled = this.scale(targetWidth, targetHeight)
    if (scaled !== this && !isRecycled) recycle()
    return scaled
}

fun ContentResolver.decodePhotoBitmap(uri: Uri): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        runCatching {
            ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(this, uri)
            ) { decoder, info, _ ->
                decoder.isMutableRequired = true
                val largestDimension = maxOf(info.size.width, info.size.height)
                if (largestDimension > MAX_DECODE_DIMENSION) {
                    val sample =
                        ceil(largestDimension / MAX_DECODE_DIMENSION.toDouble()).toInt()
                    decoder.setTargetSize(
                        info.size.width / sample,
                        info.size.height / sample
                    )
                }
            }
        }.getOrNull()?.let { return it }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > MAX_DECODE_DIMENSION) {
        sampleSize *= 2
    }
    val exifOrientation = runCatching {
        openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_UNDEFINED
            )
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_UNDEFINED
    return openInputStream(uri)?.use {
        BitmapFactory.decodeStream(
            it,
            null,
            BitmapFactory.Options().apply { inSampleSize = sampleSize }
        )?.applyOrientation(exifOrientation, fallbackRotationDegrees = 0)
    }
}

fun ImageProxy.readJpegBytes(): ByteArray {
    requirePredictable(planes.isNotEmpty()) { "拍摄的照片数据为空" }
    val buffer = planes[0].buffer.duplicate().apply { rewind() }
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    requirePredictable(bytes.size >= 4) { "拍摄的照片数据为空" }
    return bytes
}

/**
 * 方向变换参数：约定先执行顺时针旋转 [rotationDegrees]，再按 [isFlippedHorizontally] 执行水平镜像
 * （矩阵乘法顺序 `S(-1, 1) * R(rotationDegrees)`，确保 `TRANSPOSE` 与 `TRANSVERSE` 与 EXIF 规范一致）。
 */
internal data class BitmapOrientationTransform(
    val rotationDegrees: Float,
    val isFlippedHorizontally: Boolean
) {
    /**
     * 按与 [applyOrientation] 一致的线性变换（先顺时针旋转、再水平镜像）映射平面坐标，供单测校验。
     */
    internal fun mapVector(x: Int, y: Int): Pair<Int, Int> {
        val (rx, ry) = when ((((rotationDegrees.toInt() % 360) + 360) % 360)) {
            90 -> -y to x
            180 -> -x to -y
            270 -> y to -x
            else -> x to y
        }
        return if (isFlippedHorizontally) -rx to ry else rx to ry
    }
}

/**
 * 解析最终方向变换：优先采用 JPEG EXIF 方向；若 EXIF 为未定义或正向，则回退采用 CameraX 上报的 rotationDegrees。
 */
internal fun resolveBitmapOrientationTransform(
    exifOrientation: Int,
    fallbackRotationDegrees: Int
): BitmapOrientationTransform = when (exifOrientation) {
    ExifInterface.ORIENTATION_ROTATE_90 -> BitmapOrientationTransform(90f, false)
    ExifInterface.ORIENTATION_ROTATE_180 -> BitmapOrientationTransform(180f, false)
    ExifInterface.ORIENTATION_ROTATE_270 -> BitmapOrientationTransform(270f, false)
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> BitmapOrientationTransform(0f, true)
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> BitmapOrientationTransform(180f, true)
    ExifInterface.ORIENTATION_TRANSPOSE -> BitmapOrientationTransform(90f, true)
    ExifInterface.ORIENTATION_TRANSVERSE -> BitmapOrientationTransform(270f, true)
    else -> BitmapOrientationTransform(
        rotationDegrees = (((fallbackRotationDegrees % 360) + 360) % 360).toFloat(),
        isFlippedHorizontally = false
    )
}

private fun Bitmap.applyOrientation(
    exifOrientation: Int,
    fallbackRotationDegrees: Int
): Bitmap {
    val transform = resolveBitmapOrientationTransform(exifOrientation, fallbackRotationDegrees)
    if (transform.rotationDegrees == 0f && !transform.isFlippedHorizontally) return this
    val matrix = Matrix().apply {
        // 先旋转再水平镜像：S(-1, 1) * R(90) -> (y, x) 为 TRANSPOSE；S(-1, 1) * R(270) -> (-y, -x) 为 TRANSVERSE
        if (transform.rotationDegrees != 0f) postRotate(transform.rotationDegrees)
        if (transform.isFlippedHorizontally) postScale(-1f, 1f)
    }
    val transformed = Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    if (transformed !== this && !isRecycled) recycle()
    return transformed
}

fun ByteArray.decodeCapturedBitmap(
    maxDimension: Int = MAX_DECODE_DIMENSION,
    rotationDegrees: Int = 0
): Bitmap {
    val jpeg = trimJpegPadding()
    val exifOrientation = runCatching {
        ExifInterface(ByteArrayInputStream(jpeg)).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_UNDEFINED
        )
    }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    var sampleSize = 1
    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > maxDimension) {
            sampleSize *= 2
        }
    }
    BitmapFactory.decodeByteArray(
        jpeg,
        0,
        jpeg.size,
        BitmapFactory.Options().apply { inSampleSize = sampleSize }
    )?.let { return it.applyOrientation(exifOrientation, rotationDegrees) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(jpeg))) { decoder, info, _ ->
                decoder.isMutableRequired = true
                val largestDimension = maxOf(info.size.width, info.size.height)
                if (largestDimension > maxDimension) {
                    val ratio = maxDimension / largestDimension.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * ratio).toInt().coerceAtLeast(1),
                        (info.size.height * ratio).toInt().coerceAtLeast(1)
                    )
                }
            }
        }.getOrNull()?.let { decoded ->
            // ImageDecoder 已自动应用非默认 EXIF 方向，仅当 EXIF 缺失/正常时再回退应用 CameraX rotationDegrees
            val hasExplicitExifTransform =
                exifOrientation != ExifInterface.ORIENTATION_UNDEFINED &&
                    exifOrientation != ExifInterface.ORIENTATION_NORMAL
            return if (hasExplicitExifTransform) {
                decoded
            } else {
                decoded.applyOrientation(ExifInterface.ORIENTATION_NORMAL, rotationDegrees)
            }
        }
    }
    throw ChaoxingPredictableException("无法解析拍摄的照片，请重新拍摄")
}

private fun ByteArray.trimJpegPadding(): ByteArray {
    for (index in size - 2 downTo 1) {
        if (this[index] == 0xFF.toByte() && this[index + 1] == 0xD9.toByte()) {
            return if (index + 2 == size) this else copyOf(index + 2)
        }
    }
    return this
}

@OptIn(ExperimentalContracts::class)
fun checkThrowFaceException(value: Boolean, lazyMessage: () -> String) {
    contract {
        returns() implies value
    }
    if (!value) {
        val message = lazyMessage()
        throw ChaoxingFaceImageException(message)
    }
}

@OptIn(ExperimentalContracts::class)
inline fun <R> Bitmap.use(block: (Bitmap) -> R): R {
    contract {
        callsInPlace(block, InvocationKind.EXACTLY_ONCE)
    }
    try {
        return block(this)
    } finally {
        if (!isRecycled) recycle()
    }
}