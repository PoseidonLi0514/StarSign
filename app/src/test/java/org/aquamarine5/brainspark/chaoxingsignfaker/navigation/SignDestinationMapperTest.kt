/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.navigation

import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingSignHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignTarget
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignType
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GestureSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GetLocationDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PasswordSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PhotoSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.QRCodeSignDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignDestinationMapperTest {
    private fun fakeActivity(otherId: String) = ChaoxingSignActivityEntity(
        startTime = 1000L,
        endTime = 2000L,
        userStatus = 0,
        otherId = otherId,
        isLook = false,
        type = 2,
        activeType = 2,
        nameOne = "测试签到",
        id = 12345L,
        status = 1,
        nameFour = "",
        course = ChaoxingCourseEntity(
            courseName = "测试课程",
            teacherName = "张老师",
            courseId = 9001L,
            classId = 3001,
            className = "一班",
            imageUrl = "",
            schools = "测试学院",
            isCloneSession = false
        ),
        ext = """{"k":"v"}"""
    )

    @Test
    fun mapsAllFiveSignTypesToDestinationsAndBackToSignInput() {
        val baseInput = ChaoxingSignInput(
            activeId = 101L,
            classId = 202,
            courseId = 303L,
            extContent = "ext",
            startTime = 400L,
            endTime = 500L,
            isLate = true,
            isCloneSession = true,
            isOldSignVersion = true,
            chatId = 999L
        )

        val photoDest = ChaoxingSignTarget(ChaoxingSignType.PHOTO, baseInput).toSignDestination()
        assertTrue(photoDest is PhotoSignDestination)
        assertEquals(baseInput, (photoDest as PhotoSignDestination).toSignInput())

        val qrInput = baseInput.copy(staticQRCode = "STATIC_CODE")
        val qrDest = ChaoxingSignTarget(ChaoxingSignType.QRCODE, qrInput).toSignDestination()
        assertTrue(qrDest is QRCodeSignDestination)
        assertEquals(qrInput, (qrDest as QRCodeSignDestination).toSignInput())

        val gestureDest = ChaoxingSignTarget(ChaoxingSignType.GESTURE, baseInput).toSignDestination()
        assertTrue(gestureDest is GestureSignDestination)
        assertEquals(baseInput, (gestureDest as GestureSignDestination).toSignInput())

        val locationDest = ChaoxingSignTarget(ChaoxingSignType.LOCATION, baseInput).toSignDestination()
        assertTrue(locationDest is GetLocationDestination)
        assertEquals(baseInput, (locationDest as GetLocationDestination).toSignInput())

        val passwordDest = ChaoxingSignTarget(ChaoxingSignType.PASSWORD, baseInput).toSignDestination()
        assertTrue(passwordDest is PasswordSignDestination)
        assertEquals(baseInput, (passwordDest as PasswordSignDestination).toSignInput())
    }

    @Test
    fun activityToDestinationMapsKnownOtherIdsAndReturnsNullForUnsupported() {
        assertTrue(fakeActivity("0").toSignDestinationOrNull() is PhotoSignDestination)
        assertTrue(fakeActivity("2").toSignDestinationOrNull() is QRCodeSignDestination)
        assertTrue(fakeActivity("3").toSignDestinationOrNull() is GestureSignDestination)
        assertTrue(fakeActivity("4").toSignDestinationOrNull() is GetLocationDestination)
        assertTrue(fakeActivity("5").toSignDestinationOrNull() is PasswordSignDestination)
        assertNull(fakeActivity("99").toSignDestinationOrNull())
        assertNull(ChaoxingSignHelper.resolveSignTypeByOtherId(99))
    }

    @Test
    fun resolvesKnownIMActivityNames() {
        assertEquals(ChaoxingSignType.PASSWORD, ChaoxingSignHelper.resolveSignTypeByActivityName("密码签到"))
        assertEquals(ChaoxingSignType.LOCATION, ChaoxingSignHelper.resolveSignTypeByActivityName("位置签到"))
        assertEquals(ChaoxingSignType.QRCODE, ChaoxingSignHelper.resolveSignTypeByActivityName("二维码签到"))
        assertEquals(ChaoxingSignType.PHOTO, ChaoxingSignHelper.resolveSignTypeByActivityName("拍照签到"))
        assertEquals(ChaoxingSignType.GESTURE, ChaoxingSignHelper.resolveSignTypeByActivityName("手势签到"))
        assertNull(ChaoxingSignHelper.resolveSignTypeByActivityName("未知活动"))
    }
}
