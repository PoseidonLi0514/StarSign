/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.data.settings

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import io.starsign.app.utilities.checkPredictable

/**
 * 管理应用自定义背景图片的本地私有持久化：
 * 将用户从相册挑选/裁剪后的位图缩放并落盘至 filesDir/appearance/，避免系统临时 URI 权限过期导致重启后失效，
 * 同时通过时间戳文件名自动失效 Coil 缓存并清理旧文件防止存储泄漏。
 */
object BackgroundImageStorage {
    private const val APPEARANCE_DIR_NAME = "appearance"
    private const val FILE_PREFIX = "app_background_"
    private const val FILE_EXTENSION = ".jpg"
    private const val MAX_BACKGROUND_DIMENSION = 2560
    private const val JPEG_QUALITY = 92

    suspend fun saveBackgroundBitmap(
        context: Context,
        sourceBitmap: Bitmap
    ): String = withContext(Dispatchers.IO) {
        checkPredictable(!sourceBitmap.isRecycled && sourceBitmap.width > 0 && sourceBitmap.height > 0) {
            "背景图片内容无效，请重新选择"
        }
        val appearanceDir = File(context.filesDir, APPEARANCE_DIR_NAME).apply {
            if (!exists()) {
                mkdirs()
            }
        }
        checkPredictable(appearanceDir.exists() && appearanceDir.isDirectory) {
            "无法创建本地外观存储目录"
        }

        val scaledBitmap = scaleBitmapPreservingSource(sourceBitmap, MAX_BACKGROUND_DIMENSION)
        val timestamp = System.currentTimeMillis()
        val finalName = "$FILE_PREFIX$timestamp$FILE_EXTENSION"
        val tempFile = File(appearanceDir, "$FILE_PREFIX$timestamp.tmp")
        val finalFile = File(appearanceDir, finalName)

        try {
            runCatching {
                val isCompressed = FileOutputStream(tempFile).use { output ->
                    scaledBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
                }
                checkPredictable(isCompressed && tempFile.exists() && tempFile.length() > 0L) {
                    "保存背景图片失败，请检查存储空间"
                }
                if (finalFile.exists()) {
                    finalFile.delete()
                }
                val isRenamed = tempFile.renameTo(finalFile)
                if (!isRenamed) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                checkPredictable(finalFile.exists() && finalFile.length() > 0L) {
                    "写入背景图片文件失败"
                }
                cleanupObsoleteFiles(appearanceDir, keepFileName = finalName)
                "$APPEARANCE_DIR_NAME/$finalName"
            }.onFailure { throwable ->
                tempFile.delete()
                throw throwable
            }.getOrThrow()
        } finally {
            if (scaledBitmap !== sourceBitmap && !scaledBitmap.isRecycled) {
                scaledBitmap.recycle()
            }
        }
    }

    /**
     * 安全解析私有目录内的背景图文件，防止非法相对路径越界访问。
     */
    fun resolveBackgroundFile(context: Context, relativePath: String): File? {
        val normalized = relativePath.trim()
        if (normalized.isEmpty() || normalized.contains("..")) return null
        return runCatching {
            val baseDir = context.filesDir.canonicalFile
            val target = File(baseDir, normalized).canonicalFile
            val basePrefix = baseDir.path + File.separator
            if (!target.path.startsWith(basePrefix)) return null
            target.takeIf { it.exists() && it.isFile && it.length() > 0L }
        }.getOrNull()
    }

    suspend fun deleteAllBackgroundFiles(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val appearanceDir = File(context.filesDir, APPEARANCE_DIR_NAME)
            if (appearanceDir.exists() && appearanceDir.isDirectory) {
                appearanceDir.listFiles()?.forEach { file ->
                    if (file.name.startsWith(FILE_PREFIX)) {
                        file.delete()
                    }
                }
            }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
        }
    }

    private fun scaleBitmapPreservingSource(source: Bitmap, maxDimension: Int): Bitmap {
        val largest = maxOf(source.width, source.height)
        if (largest <= maxDimension) return source
        val ratio = maxDimension / largest.toFloat()
        val targetWidth = (source.width * ratio).toInt().coerceAtLeast(1)
        val targetHeight = (source.height * ratio).toInt().coerceAtLeast(1)
        return source.scale(targetWidth, targetHeight)
    }

    private fun cleanupObsoleteFiles(appearanceDir: File, keepFileName: String) {
        runCatching {
            appearanceDir.listFiles()?.forEach { file ->
                if (file.name.startsWith(FILE_PREFIX) && file.name != keepFileName) {
                    file.delete()
                }
            }
        }
    }
}
