/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignResult
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignStatus
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingQRCodeSigner
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSignEvent
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSignHandler
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingSigner
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.SignHapticType
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.SigningExecutionPlan
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingCaptchaCancelledException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingPredictableException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingUserSessionOutdatedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class SignExecutionFlowTest {
    private fun fakeOtherUser(phone: String, name: String): ChaoxingOtherUserSession =
        ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber(phone)
            .setName(name)
            .build()

    @Test
    fun loadingSuccessAndOneShotEffectsConsumedOnlyOnce() = runBlocking {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.initializeStatuses(otherUserCount = 1, isCurrentAlreadySigned = false)
        val deselected = mutableListOf<Int>()
        val finishedFlags = mutableListOf<Boolean>()
        val recordedLoadingStates = mutableListOf<Boolean>()

        val handler = ChaoxingSignHandler<String>(
            onSelfSigning = {
                recordedLoadingStates.add(stateHolder.statuses[0].isLoading)
                Result.success(ChaoxingSignResult(isCaptchaSigning = true, isCaptchaResolvedByModel = true))
            },
            onOtherUserSigning = { _, _, _, _ ->
                recordedLoadingStates.add(stateHolder.statuses[1].isLoading)
                Result.success(ChaoxingSignResult(isCaptchaSigning = false, isCaptchaResolvedByModel = false))
            },
            signEndTime = 2000L,
            onSigningFinished = { _, _, _ -> },
            isTargetSucceeded = stateHolder::isTargetSucceeded,
            hasAnySucceeded = stateHolder::hasAnySucceeded,
            onEvent = { event ->
                stateHolder.applyEvent(event)
                when (event) {
                    is ChaoxingSignEvent.DeselectTarget -> deselected.add(event.statusIndex)
                    is ChaoxingSignEvent.AllFinished -> finishedFlags.add(event.isSuccessful)
                    else -> Unit
                }
            },
            selfPhoneNumberProvider = { "13800000000" },
            selfNameProvider = { "本人" },
            nowMillis = { 1000L },
            delayProvider = {}
        )

        val plan = SigningExecutionPlan(
            targets = listOf(-1, 0),
            standardDelays = listOf(0.milliseconds, 0.milliseconds),
            shortDelays = listOf(0.milliseconds, 0.milliseconds)
        )
        val other = fakeOtherUser("13900000001", "甲")
        handler.startSigning("CODE", true, listOf(other), this, plan).join()

        assertEquals(listOf(true, true), recordedLoadingStates)
        assertEquals(true, stateHolder.statuses[0].isSuccess)
        assertTrue(stateHolder.statuses[0].isCaptchaResolvedByModel)
        assertEquals(true, stateHolder.statuses[1].isSuccess)
        assertEquals(listOf(0, 1), deselected)
        assertEquals(listOf(true), finishedFlags)

        val effects = stateHolder.uiState.value.pendingEffects
        assertEquals(2, effects.size)
        effects.forEach { effect ->
            assertTrue(effect is SignUiEffect.Haptic && effect.type == SignHapticType.CONFIRM)
            val consumedFirst = stateHolder.consumeEffect(effect.id)
            assertNotNull(consumedFirst)
            val consumedSecond = stateHolder.consumeEffect(effect.id)
            assertNull(consumedSecond)
        }
        assertTrue(stateHolder.uiState.value.pendingEffects.isEmpty())
    }

    @Test
    fun lateSignSetsLateMessageAndRejectHapticWithoutMarkingSuccessTrue() = runBlocking {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.initializeStatuses(otherUserCount = 0, isCurrentAlreadySigned = false)

        val handler = ChaoxingSignHandler<String>(
            onSelfSigning = { Result.success(ChaoxingSignResult(false, false)) },
            onOtherUserSigning = { _, _, _, _ -> error("unused") },
            signEndTime = 1000L,
            onSigningFinished = { _, _, _ -> },
            isTargetSucceeded = stateHolder::isTargetSucceeded,
            hasAnySucceeded = stateHolder::hasAnySucceeded,
            onEvent = { stateHolder.applyEvent(it) },
            selfPhoneNumberProvider = { "13800000000" },
            selfNameProvider = { "本人" },
            nowMillis = { 2500L },
            delayProvider = {}
        )

        val plan = SigningExecutionPlan(listOf(-1), listOf(0.milliseconds), listOf(0.milliseconds))
        handler.startSigning("CODE", true, emptyList(), this, plan).join()

        val status = stateHolder.statuses[0]
        assertNull(status.isSuccess)
        assertFalse(status.isLoading)
        assertEquals(ChaoxingSignStatus.LATE_SIGN_MESSAGE, status.error)
        val effect = stateHolder.uiState.value.pendingEffects.single() as SignUiEffect.Haptic
        assertEquals(SignHapticType.REJECT, effect.type)
    }

    @Test
    fun qrCodeExpiredFailsRemainingTargetsAndEmitsSingleSnackbarEffect() = runBlocking {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.initializeStatuses(otherUserCount = 1, isCurrentAlreadySigned = false)
        val finished = mutableListOf<Boolean>()

        val handler = ChaoxingSignHandler<String>(
            onSelfSigning = { Result.failure(ChaoxingQRCodeSigner.QRCodeExpiredException()) },
            onOtherUserSigning = { _, _, _, _ -> error("should not run after QR expired") },
            signEndTime = null,
            onSigningFinished = { _, _, _ -> },
            isTargetSucceeded = stateHolder::isTargetSucceeded,
            hasAnySucceeded = stateHolder::hasAnySucceeded,
            onEvent = { event ->
                stateHolder.applyEvent(event)
                if (event is ChaoxingSignEvent.AllFinished) finished.add(event.isSuccessful)
            },
            selfPhoneNumberProvider = { "13800000000" },
            selfNameProvider = { "本人" },
            delayProvider = {}
        )

        val plan = SigningExecutionPlan(
            targets = listOf(-1, 0),
            standardDelays = listOf(0.milliseconds, 0.milliseconds),
            shortDelays = listOf(0.milliseconds, 0.milliseconds)
        )
        handler.startSigning("ENC", true, listOf(fakeOtherUser("13900000001", "甲")), this, plan).join()

        assertEquals(false, stateHolder.statuses[0].isSuccess)
        assertEquals(false, stateHolder.statuses[1].isSuccess)
        assertEquals(listOf(false), finished)
        val snackbarEffect = stateHolder.uiState.value.pendingEffects.single() as SignUiEffect.SnackbarMessage
        assertEquals("签到二维码已过期，请重新扫码", snackbarEffect.message)
        assertEquals(SignHapticType.REJECT, snackbarEffect.haptic)
        assertNotNull(stateHolder.consumeEffect(snackbarEffect.id))
        assertNull(stateHolder.consumeEffect(snackbarEffect.id))
    }

    @Test
    fun captchaCancelledDoesNotEnqueueErrorReport() = runBlocking {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.initializeStatuses(otherUserCount = 0, isCurrentAlreadySigned = false)

        val handler = ChaoxingSignHandler<String>(
            onSelfSigning = { Result.failure(ChaoxingCaptchaCancelledException()) },
            onOtherUserSigning = { _, _, _, _ -> error("unused") },
            signEndTime = null,
            onSigningFinished = { _, _, _ -> },
            isTargetSucceeded = stateHolder::isTargetSucceeded,
            hasAnySucceeded = stateHolder::hasAnySucceeded,
            onEvent = { stateHolder.applyEvent(it) },
            selfPhoneNumberProvider = { "13800000000" },
            selfNameProvider = { "本人" },
            delayProvider = {}
        )

        val plan = SigningExecutionPlan(listOf(-1), listOf(0.milliseconds), listOf(0.milliseconds))
        handler.startSigning("CODE", true, emptyList(), this, plan).join()

        assertEquals(false, stateHolder.statuses[0].isSuccess)
        assertTrue(stateHolder.uiState.value.pendingEffects.isEmpty())
    }

    @Test
    fun cancellationPropagatesWithoutErrorReportOrCompletionEvent() = runBlocking {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.initializeStatuses(otherUserCount = 0, isCurrentAlreadySigned = false)
        val started = CompletableDeferred<Unit>()
        val blocker = CompletableDeferred<Unit>()
        val events = mutableListOf<ChaoxingSignEvent>()

        val handler = ChaoxingSignHandler<String>(
            onSelfSigning = {
                started.complete(Unit)
                blocker.await()
                Result.success(ChaoxingSignResult(false, false))
            },
            onOtherUserSigning = { _, _, _, _ -> error("unused") },
            signEndTime = null,
            onSigningFinished = { _, _, _ -> },
            isTargetSucceeded = stateHolder::isTargetSucceeded,
            hasAnySucceeded = stateHolder::hasAnySucceeded,
            onEvent = {
                events.add(it)
                stateHolder.applyEvent(it)
            },
            selfPhoneNumberProvider = { "13800000000" },
            selfNameProvider = { "本人" },
            delayProvider = {}
        )

        val plan = SigningExecutionPlan(listOf(-1), listOf(0.milliseconds), listOf(0.milliseconds))
        val job = handler.startSigning("CODE", true, emptyList(), this, plan)
        started.await()
        job.cancel()
        job.join()

        assertTrue(events.none { it is ChaoxingSignEvent.ErrorReport || it is ChaoxingSignEvent.AllFinished || it is ChaoxingSignEvent.StatusFailed })
        assertTrue(stateHolder.uiState.value.pendingEffects.isEmpty())
        stateHolder.clearPendingLoading()
        assertFalse(stateHolder.statuses[0].isLoading)
    }

    @Test
    fun retryWithoutPriorSignClearsLoadingAndRetryWithObsoleteMarksSession() = runBlocking {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.initializeStatuses(otherUserCount = 1, isCurrentAlreadySigned = false)
        val obsoletedPhones = mutableListOf<String>()
        var otherCallCount = 0

        val handler = ChaoxingSignHandler<String>(
            onSelfSigning = { Result.success(ChaoxingSignResult(false, false)) },
            onOtherUserSigning = { _, _, _, _ ->
                otherCallCount++
                if (otherCallCount == 1) {
                    Result.failure(ChaoxingPredictableException("首次失败"))
                } else {
                    Result.failure(ChaoxingUserSessionOutdatedException())
                }
            },
            signEndTime = null,
            onSigningFinished = { _, _, _ -> },
            isTargetSucceeded = stateHolder::isTargetSucceeded,
            hasAnySucceeded = stateHolder::hasAnySucceeded,
            onEvent = { stateHolder.applyEvent(it) },
            selfPhoneNumberProvider = { "13800000000" },
            selfNameProvider = { "本人" },
            onMarkSessionObsoleted = { obsoletedPhones.add(it.phoneNumber) },
            delayProvider = {}
        )

        val other = fakeOtherUser("13900000001", "甲")
        stateHolder.markRetrying(1)
        val beforeSign = handler.retryOtherUserSigning(other, 0, bypassChecking = false)
        assertTrue(beforeSign.exceptionOrNull() is ChaoxingSignHandler.ChaoxingShouldSignOnceBeforeException)
        assertFalse(stateHolder.statuses[1].isLoading)
        assertTrue(stateHolder.uiState.value.pendingEffects.isEmpty())

        // 发起一次签到以记录 storedValue，并触发首次失败
        val plan = SigningExecutionPlan(listOf(0), listOf(0.milliseconds), listOf(0.milliseconds))
        handler.startSigning("CODE", false, listOf(other), this, plan).join()
        stateHolder.uiState.value.pendingEffects.forEach { stateHolder.consumeEffect(it.id) }

        // 再次重试触发会话过期
        stateHolder.markRetrying(1)
        handler.retryOtherUserSigning(other, 0, bypassChecking = false)
        assertTrue(stateHolder.statuses[1].isObsoleteSession)
        assertEquals(listOf("13900000001"), obsoletedPhones)
        val errorEffect = stateHolder.uiState.value.pendingEffects.single() as SignUiEffect.ErrorReport
        assertEquals("重试签到失败", errorEffect.prefix)
    }

    @Test
    fun wrongPositionMarksRemainingTargetsFailedWhenNoneSucceeded() = runBlocking {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.initializeStatuses(otherUserCount = 1, isCurrentAlreadySigned = false)

        val handler = ChaoxingSignHandler<String>(
            onSelfSigning = {
                Result.failure(
                    ChaoxingSigner.WrongPositionException(isAlreadyDisabledRandomizedLocation = true)
                )
            },
            onOtherUserSigning = { _, _, _, _ -> error("should not execute") },
            signEndTime = null,
            onSigningFinished = { _, _, _ -> },
            isTargetSucceeded = stateHolder::isTargetSucceeded,
            hasAnySucceeded = stateHolder::hasAnySucceeded,
            onEvent = { stateHolder.applyEvent(it) },
            selfPhoneNumberProvider = { "13800000000" },
            selfNameProvider = { "本人" },
            delayProvider = {}
        )

        val plan = SigningExecutionPlan(
            targets = listOf(-1, 0),
            standardDelays = listOf(0.milliseconds, 0.milliseconds),
            shortDelays = listOf(0.milliseconds, 0.milliseconds)
        )
        handler.startSigning("POS", true, listOf(fakeOtherUser("13900000001", "甲")), this, plan).join()

        assertEquals(false, stateHolder.statuses[0].isSuccess)
        assertEquals(false, stateHolder.statuses[1].isSuccess)
        val snackbar = stateHolder.uiState.value.pendingEffects.single() as SignUiEffect.SnackbarMessage
        assertEquals("签到位置超出范围，请重新选择位置", snackbar.message)
    }

    @Test
    fun initializeStatusesPreservesInProgressSelfStatus() {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.applyEvent(ChaoxingSignEvent.StatusLoading(0))
        stateHolder.initializeStatuses(otherUserCount = 2, isCurrentAlreadySigned = false)

        assertEquals(3, stateHolder.statuses.size)
        assertTrue(stateHolder.statuses[0].isLoading)
        assertNull(stateHolder.statuses[0].isSuccess)
    }

    @Test
    fun continuousSigningRetriesOnExpiredQrCodeAndCompletesAllTargets() = runBlocking {
        val stateHolder = SignExecutionStateHolder()
        stateHolder.initializeStatuses(otherUserCount = 1, isCurrentAlreadySigned = false)
        val visitedTargets = mutableListOf<Int?>()
        val finishedFlags = mutableListOf<Boolean>()
        var qrAttempts = 0
        var selfAttempts = 0

        val handler = ChaoxingSignHandler<String>(
            onSelfSigning = { code ->
                selfAttempts++
                if (code == "OLD_ENC") {
                    Result.failure(ChaoxingQRCodeSigner.QRCodeExpiredException())
                } else {
                    Result.success(ChaoxingSignResult(false, false))
                }
            },
            onOtherUserSigning = { code, _, _, _ ->
                assertEquals("FRESH_ENC", code)
                Result.success(ChaoxingSignResult(false, false))
            },
            signEndTime = null,
            onSigningFinished = { _, _, _ -> },
            isTargetSucceeded = stateHolder::isTargetSucceeded,
            hasAnySucceeded = stateHolder::hasAnySucceeded,
            onEvent = { event ->
                stateHolder.applyEvent(event)
                when (event) {
                    is ChaoxingSignEvent.CurrentTargetChanged -> visitedTargets.add(event.target)
                    is ChaoxingSignEvent.AllFinished -> finishedFlags.add(event.isSuccessful)
                    else -> Unit
                }
            },
            selfPhoneNumberProvider = { "13800000000" },
            selfNameProvider = { "本人" },
            delayProvider = {}
        )

        val plan = SigningExecutionPlan(
            targets = listOf(-1, 0),
            standardDelays = listOf(0.milliseconds, 0.milliseconds),
            shortDelays = listOf(0.milliseconds, 0.milliseconds)
        )
        val other = fakeOtherUser("13900000001", "甲")
        handler.startContinuousSigning(
            isSelf = true,
            otherUserSessionList = listOf(other),
            coroutineScope = this,
            getFreshEnc = {
                qrAttempts++
                if (qrAttempts == 1) "OLD_ENC" else "FRESH_ENC"
            },
            executionPlan = plan
        ).join()

        assertEquals(2, selfAttempts)
        assertEquals(true, stateHolder.statuses[0].isSuccess)
        assertEquals(true, stateHolder.statuses[1].isSuccess)
        assertEquals(listOf(true), finishedFlags)
        assertEquals(listOf(-1, 0, null), visitedTargets)
    }
}
