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
