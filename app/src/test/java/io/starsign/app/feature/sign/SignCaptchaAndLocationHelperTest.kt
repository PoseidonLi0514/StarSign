/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.sign

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import io.starsign.app.api.ChaoxingCaptchaPredictor.CaptchaResolution
import io.starsign.app.components.CaptchaHandlerParams
import io.starsign.app.entity.ChaoxingLocationSignEntity
import io.starsign.app.entity.ChaoxingLocationTighteningTracker
import io.starsign.app.entity.ChaoxingSignResult
import io.starsign.app.signer.ChaoxingSigner
import io.starsign.app.utilities.ChaoxingPredictableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun executeSignWithCaptchaRetriesUntilValidateAccepted() = runBlocking {
        val receivedValidates = mutableListOf<String?>()
        var requestCount = 0

        val result = executeSignWithCaptcha(
            signer = "fake-signer",
            onRequestCaptcha = { params ->
                if (params != null) {
                    requestCount++
                    val attempt = requestCount
                    launch {
                        params.second(
                            Result.success(
                                CaptchaResolution(
                                    validate = "val-$attempt",
                                    resolvedByModel = attempt == 2
                                )
                            )
                        )
                    }
                }
            },
            maxCaptchaAttempts = 3
        ) { validate ->
            receivedValidates.add(validate)
            // 首次无验证码触发滑块，第一次 validate 仍失效，第二次 validate 通过
            validate != "val-2"
        }

        assertEquals(2, requestCount)
        assertEquals(listOf(null, "val-1", "val-2"), receivedValidates)
        assertTrue(result.isCaptchaSigning)
        assertTrue(result.isCaptchaResolvedByModel)
    }

    @Test
    fun executeSignWithCaptchaPreservesSecondAttemptWhenDialogDismissesBeforeResuming() = runBlocking {
        var slot: CaptchaHandlerParams<String> = null
        var attempt = 0

        val result = executeSignWithCaptcha(
            signer = "same-signer-instance",
            onRequestCaptcha = { params ->
                slot = params
                if (params != null) {
                    attempt++
                    val currentAttempt = attempt
                    launch {
                        // 模拟 CaptchaHandlerDialog 先 onDismiss() 清槽，再调用 onResult 恢复续体
                        slot = null
                        params.second(
                            Result.success(CaptchaResolution("val-$currentAttempt", resolvedByModel = false))
                        )
                    }
                }
            },
            maxCaptchaAttempts = 3
        ) { validate ->
            validate != "val-2"
        }

        assertEquals(2, attempt)
        assertNull(slot)
        assertTrue(result.isCaptchaSigning)
    }

    @Test
    fun executeSignWithCaptchaThrowsAfterMaxAttempts() {
        var requestCount = 0
        val thrown = assertThrows(ChaoxingSigner.CaptchaCheckException::class.java) {
            runBlocking {
                executeSignWithCaptcha(
                    signer = "fake-signer",
                    onRequestCaptcha = { params ->
                        if (params != null) {
                            requestCount++
                            val attempt = requestCount
                            launch {
                                params.second(
                                    Result.success(CaptchaResolution("val-$attempt", resolvedByModel = false))
                                )
                            }
                        }
                    },
                    maxCaptchaAttempts = 2
                ) {
                    true
                }
            }
        }
        assertEquals(2, requestCount)
        assertTrue(thrown.message.orEmpty().contains("滑块验证码"))
    }

    @Test
    fun executeSignWithCaptchaClearsDialogOnCancellation() = runBlocking {
        val requested = CompletableDeferred<Unit>()
        var latestParams: CaptchaHandlerParams<String> = null
        var clearCount = 0

        val job = launch {
            executeSignWithCaptcha(
                signer = "fake-signer",
                onRequestCaptcha = { params ->
                    latestParams = params
                    if (params == null) {
                        clearCount++
                    } else {
                        requested.complete(Unit)
                    }
                }
            ) {
                true
            }
        }

        requested.await()
        job.cancel()
        job.join()

        assertNull(latestParams)
        assertEquals(1, clearCount)
    }

    @Test
    fun executeWithLocationTighteningRejectsNullLocationWhenRequired() = runBlocking {
        val tracker = ChaoxingLocationTighteningTracker()
        var blockInvoked = false

        val result = executeWithLocationTightening(
            phoneNumber = "13800000001",
            currentLocation = null,
            tracker = tracker,
            onInvalidateLocation = {},
            isLocationRequired = true
        ) {
            blockInvoked = true
            ChaoxingSignResult(isCaptchaSigning = false, isCaptchaResolvedByModel = false)
        }

        assertFalse(blockInvoked)
        assertTrue(result.exceptionOrNull() is ChaoxingPredictableException)
    }

    @Test
    fun trackerCurrentLocationConfirmedValidResetsWhenLocationChanges() {
        val tracker = ChaoxingLocationTighteningTracker()
        val locA = ChaoxingLocationSignEntity(34.1234, 108.5678, "教学楼A")
        val locB = ChaoxingLocationSignEntity(34.2234, 108.6678, "教学楼B")

        assertFalse(tracker.isCurrentLocationConfirmedValid())
        tracker.createSnapshot("13800000001", locA)
        assertFalse(tracker.isCurrentLocationConfirmedValid())

        tracker.markSucceeded(locA)
        assertTrue(tracker.isCurrentLocationConfirmedValid())

        tracker.createSnapshot("13800000002", locB)
        assertFalse(tracker.isCurrentLocationConfirmedValid())
    }
}
