/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationTighteningTracker
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignResult
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSigner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SignCaptchaAndLocationHelperTest {
    @Test
    fun wrongPositionTightensThenInvalidatesOnlyIfNeverConfirmedValid() = runBlocking {
        val tracker = ChaoxingLocationTighteningTracker()
        val location = ChaoxingLocationSignEntity(34.1234, 108.5678, "测试地点")
        var isInvalidated = false

        val firstFailure = executeWithLocationTightening(
            phoneNumber = "13800000001",
            currentLocation = location,
            tracker = tracker,
            onInvalidateLocation = { isInvalidated = true }
        ) {
            throw ChaoxingSigner.WrongPositionException(isAlreadyDisabledRandomizedLocation = false)
        }
        assertTrue(firstFailure.isFailure)
        assertFalse(isInvalidated)

        val secondFailure = executeWithLocationTightening(
            phoneNumber = "13800000001",
            currentLocation = location,
            tracker = tracker,
            onInvalidateLocation = { isInvalidated = true }
        ) {
            throw ChaoxingSigner.WrongPositionException(isAlreadyDisabledRandomizedLocation = true)
        }
        assertTrue(secondFailure.isFailure)
        assertTrue(isInvalidated)
    }

    @Test
    fun tighteningIsIsolatedPerPhoneNumber() = runBlocking {
        val tracker = ChaoxingLocationTighteningTracker()
        val location = ChaoxingLocationSignEntity(34.1234, 108.5678, "实验楼")

        executeWithLocationTightening(
            phoneNumber = "13800000001",
            currentLocation = location,
            tracker = tracker,
            onInvalidateLocation = {}
        ) { snapshot ->
            assertFalse(snapshot!!.isRandomizationTightened)
            throw ChaoxingSigner.WrongPositionException(isAlreadyDisabledRandomizedLocation = false)
        }

        // 同一账号再次生成快照应已收紧，但另一账号不受影响
        var userATightened: Boolean? = null
        var userBTightened: Boolean? = null
        executeWithLocationTightening(
            phoneNumber = "13800000001",
            currentLocation = location,
            tracker = tracker,
            onInvalidateLocation = {}
        ) { snapshot ->
            userATightened = snapshot?.isRandomizationTightened
            ChaoxingSignResult(isCaptchaSigning = false, isCaptchaResolvedByModel = false)
        }
        executeWithLocationTightening(
            phoneNumber = "13800000002",
            currentLocation = location,
            tracker = tracker,
            onInvalidateLocation = {}
        ) { snapshot ->
            userBTightened = snapshot?.isRandomizationTightened
            ChaoxingSignResult(isCaptchaSigning = false, isCaptchaResolvedByModel = false)
        }

        assertEquals(true, userATightened)
        assertEquals(false, userBTightened)
    }

    @Test
    fun confirmedValidLocationIsNotInvalidatedBySubsequentUserFailure() = runBlocking {
        val tracker = ChaoxingLocationTighteningTracker()
        val location = ChaoxingLocationSignEntity(34.1234, 108.5678, "教学楼")
        var isInvalidated = false

        val success = executeWithLocationTightening(
            phoneNumber = "13800000001",
            currentLocation = location,
            tracker = tracker,
            onInvalidateLocation = { isInvalidated = true }
        ) {
            ChaoxingSignResult(isCaptchaSigning = false, isCaptchaResolvedByModel = false)
        }
        assertTrue(success.isSuccess)
        assertTrue(tracker.isLocationConfirmedValid(location))

        val laterFailure = executeWithLocationTightening(
            phoneNumber = "13800000002",
            currentLocation = location,
            tracker = tracker,
            onInvalidateLocation = { isInvalidated = true }
        ) {
            throw ChaoxingSigner.WrongPositionException(isAlreadyDisabledRandomizedLocation = true)
        }
        assertTrue(laterFailure.isFailure)
        assertFalse(isInvalidated)
    }

    @Test
    fun cancellationExceptionIsRethrownRatherThanWrapped() {
        val tracker = ChaoxingLocationTighteningTracker()
        val location = ChaoxingLocationSignEntity(34.1234, 108.5678, "教学楼")
        val thrown = assertThrows(CancellationException::class.java) {
            runBlocking {
                executeWithLocationTightening(
                    phoneNumber = "13800000001",
                    currentLocation = location,
                    tracker = tracker,
                    onInvalidateLocation = {}
                ) {
                    throw CancellationException("cancelled")
                }
            }
        }
        assertEquals("cancelled", thrown.message)
    }
}
