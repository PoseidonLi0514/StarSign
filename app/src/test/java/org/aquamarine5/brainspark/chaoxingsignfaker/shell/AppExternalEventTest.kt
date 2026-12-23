/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.shell

import org.aquamarine5.brainspark.chaoxingsignfaker.ExternalSignRequest
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.QRCodeSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingPredictableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppExternalEventTest {
    @Test
    fun queueAssignsDistinctIdsAndConsumesEachEventOnce() {
        val initial = ExternalEventQueue()
        val withFirstSetting = initial.enqueueOpenExternalQuerySetting()
        val withSecondSetting = withFirstSetting.enqueueOpenExternalQuerySetting()
        assertEquals(2, withSecondSetting.pendingEvents.size)
        assertNotEquals(
            withSecondSetting.pendingEvents[0].id,
            withSecondSetting.pendingEvents[1].id
        )

        val afterFirstConsume = withSecondSetting.consume(withSecondSetting.pendingEvents[0].id)
        assertEquals(1, afterFirstConsume.pendingEvents.size)
        assertEquals(
            withSecondSetting.pendingEvents[1].id,
            afterFirstConsume.pendingEvents.single().id
        )

        val afterAllConsumed = afterFirstConsume.consume(afterFirstConsume.pendingEvents.single().id)
        assertTrue(afterAllConsumed.pendingEvents.isEmpty())
    }

    @Test
    fun validatesSignActivityAndCourseDetailRequests() {
        val signTarget = validateExternalSignRequest(
            request = ExternalSignRequest(
                classId = 101,
                courseId = 202L,
                fid = 303,
                activeId = 404L,
                signType = "qrcode",
                courseName = null
            ),
            isLoggedIn = true
        )
        assertTrue(signTarget is ValidatedExternalSignTarget.SignActivity)
        val signActivity = signTarget as ValidatedExternalSignTarget.SignActivity
        assertEquals(303, signActivity.fid)
        assertTrue(signActivity.destination is QRCodeSignDestination)

        val courseTarget = validateExternalSignRequest(
            request = ExternalSignRequest(
                classId = 101,
                courseId = 202L,
                fid = 303,
                activeId = null,
                signType = null,
                courseName = "数据结构"
            ),
            isLoggedIn = true
        )
        assertEquals(
            ValidatedExternalSignTarget.CourseDetail(
                fid = 303,
                classId = 101,
                courseId = 202L,
                courseName = "数据结构"
            ),
            courseTarget
        )
    }

    @Test
    fun rejectsInvalidExternalSignRequestsWithPredictableException() {
        val invalidRequests = listOf(
            ExternalSignRequest(101, 202L, 303, null, null, null) to false,
            ExternalSignRequest(null, 202L, 303, null, null, null) to true,
            ExternalSignRequest(101, 0L, 303, null, null, null) to true,
            ExternalSignRequest(101, 202L, 0, null, null, null) to true,
            ExternalSignRequest(101, 202L, 303, 404L, null, null) to true,
            ExternalSignRequest(101, 202L, 303, null, "qrcode", null) to true,
            ExternalSignRequest(101, 202L, 303, 404L, "unknown", null) to true
        )
        invalidRequests.forEach { (request, isLoggedIn) ->
            val error = runCatching {
                validateExternalSignRequest(request, isLoggedIn)
            }.exceptionOrNull()
            assertTrue(error is ChaoxingPredictableException)
        }
    }
}
