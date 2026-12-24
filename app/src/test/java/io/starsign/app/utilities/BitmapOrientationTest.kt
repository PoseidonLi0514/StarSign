/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.utilities

import android.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Test

class BitmapOrientationTest {
    @Test
    fun prefersExplicitExifOrientationOverFallbackRotation() {
        assertEquals(
            BitmapOrientationTransform(90f, false),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_ROTATE_90, fallbackRotationDegrees = 270)
        )
        assertEquals(
            BitmapOrientationTransform(180f, false),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_ROTATE_180, fallbackRotationDegrees = 90)
        )
        assertEquals(
            BitmapOrientationTransform(270f, false),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_ROTATE_270, fallbackRotationDegrees = 0)
        )
        assertEquals(
            BitmapOrientationTransform(0f, true),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_FLIP_HORIZONTAL, fallbackRotationDegrees = 90)
        )
        assertEquals(
            BitmapOrientationTransform(90f, true),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_TRANSPOSE, fallbackRotationDegrees = 0)
        )
        assertEquals(
            BitmapOrientationTransform(270f, true),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_TRANSVERSE, fallbackRotationDegrees = 0)
        )
    }

    @Test
    fun appliesRotateBeforeHorizontalFlipForAllExifOrientations() {
        // 以屏幕坐标系（+x 向右，+y 向下）向量 (2, 3) 校验先旋转再水平镜像的线性变换语义
        assertEquals(
            2 to 3,
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_NORMAL, 0).mapVector(2, 3)
        )
        assertEquals(
            -2 to 3,
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_FLIP_HORIZONTAL, 0).mapVector(2, 3)
        )
        assertEquals(
            -2 to -3,
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_ROTATE_180, 0).mapVector(2, 3)
        )
        assertEquals(
            2 to -3,
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_FLIP_VERTICAL, 0).mapVector(2, 3)
        )
        // EXIF 5 (TRANSPOSE)：主对角线翻转 (x, y) -> (y, x)
        assertEquals(
            3 to 2,
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_TRANSPOSE, 0).mapVector(2, 3)
        )
        // EXIF 6 (ROTATE_90)：顺时针 90° (x, y) -> (-y, x)
        assertEquals(
            -3 to 2,
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_ROTATE_90, 0).mapVector(2, 3)
        )
        // EXIF 7 (TRANSVERSE)：反对角线翻转 (x, y) -> (-y, -x)
        assertEquals(
            -3 to -2,
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_TRANSVERSE, 0).mapVector(2, 3)
        )
        // EXIF 8 (ROTATE_270)：顺时针 270° (x, y) -> (y, -x)
        assertEquals(
            3 to -2,
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_ROTATE_270, 0).mapVector(2, 3)
        )
    }

    @Test
    fun fallsBackToCameraRotationWhenExifUndefinedOrNormal() {
        assertEquals(
            BitmapOrientationTransform(90f, false),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_UNDEFINED, fallbackRotationDegrees = 90)
        )
        assertEquals(
            BitmapOrientationTransform(270f, false),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_NORMAL, fallbackRotationDegrees = -90)
        )
        assertEquals(
            BitmapOrientationTransform(0f, false),
            resolveBitmapOrientationTransform(ExifInterface.ORIENTATION_NORMAL, fallbackRotationDegrees = 360)
        )
    }
}
