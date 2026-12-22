/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.signer

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingOtherUserHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignResult
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignStatus
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingQRCodeSigner.QRCodeExpiredException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingCaptchaCancelledException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingDeviceCodeDuplicatedSignException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingFaceSignException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingPredictableException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingUserSessionOutdatedException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.FaceRecognitionData
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ifShouldDeselect
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.isSessionObsoletedCausing
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

@Immutable
data class SigningExecutionPlan(
    val targets: List<Int>,
    val standardDelays: List<Duration>,
    val shortDelays: List<Duration>
)

@Immutable
class ChaoxingSignHandler<in T>(
    private val onSelfSigning: suspend (value: T) -> Result<ChaoxingSignResult>,
    private val onOtherUserSigning: suspend (value: T, session: ChaoxingOtherUserSession, bypassChecking: Boolean, index: Int) -> Result<ChaoxingSignResult>,
    private val destination: SignDestination,
    private val onSigningFinished: suspend (value: T, name: String, isOtherUser: Boolean) -> Unit,
    private val onAllSigningFinished: suspend (isSuccessful: Boolean) -> Unit,
    private val userSelections: SnapshotStateList<Boolean>,
    private val signStatus: MutableList<ChaoxingSignStatus>,
    private val context: Context,
    private val faceRecognitionData: FaceRecognitionData? = null,
    private val getSignRealtimeParameter: (suspend () -> T)? = null,
    private val signTimeSpan: Duration = LONG_SIGN_TIME_SPAN
) {
    private data class PrecomputedPlan(
        val otherUserCount: Int,
        val orderedTargets: List<Int>,
        val standardDelaysByTarget: Map<Int, Duration>,
        val shortDelaysByTarget: Map<Int, Duration>
    )

    companion object {
        val SHORT_SIGN_TIME_SPAN = 50.milliseconds
        val LONG_SIGN_TIME_SPAN = 200.milliseconds
        private val SHORT_SIGN_MIN_DELAY = 80.milliseconds
        private val SHORT_SIGN_MAX_DELAY = 350.milliseconds
        private val LONG_SIGN_MIN_DELAY = 350.milliseconds
        private val LONG_SIGN_MAX_DELAY = 1450.milliseconds
        private const val LONG_PAUSE_PROBABILITY = 0.2
        private val LONG_PAUSE_MIN_EXTRA_DELAY = 400.milliseconds
        private val LONG_PAUSE_MAX_EXTRA_DELAY = 1200.milliseconds
    }

    class ChaoxingShouldSignOnceBeforeException :
        ChaoxingPredictableException("请先发起一次签到后再重试")

    private var storedValue: T? = null
    private val planLock = Any()
    private var precomputedPlan: PrecomputedPlan? = null

    val hasSignRealtimeParameter: Boolean
        get() = getSignRealtimeParameter != null

    private fun generateShortDelay(): Duration =
        Random.nextLong(
            SHORT_SIGN_MIN_DELAY.inWholeMilliseconds,
            SHORT_SIGN_MAX_DELAY.inWholeMilliseconds + 1
        ).milliseconds

    private fun generateLongDelay(): Duration {
        val baseDelayMs = Random.nextLong(
            LONG_SIGN_MIN_DELAY.inWholeMilliseconds,
            LONG_SIGN_MAX_DELAY.inWholeMilliseconds + 1
        )
        val extraDelayMs = if (Random.nextDouble() < LONG_PAUSE_PROBABILITY) {
            Random.nextLong(
                LONG_PAUSE_MIN_EXTRA_DELAY.inWholeMilliseconds,
                LONG_PAUSE_MAX_EXTRA_DELAY.inWholeMilliseconds + 1
            )
        } else {
            0L
        }
        return (baseDelayMs + extraDelayMs).milliseconds
    }

    private fun generateStandardDelay(): Duration =
        if (signTimeSpan <= SHORT_SIGN_TIME_SPAN) generateShortDelay() else generateLongDelay()

    private fun getOrCreatePrecomputedPlan(otherUserCount: Int): PrecomputedPlan =
        synchronized(planLock) {
            val current = precomputedPlan
            if (current != null && current.otherUserCount >= otherUserCount) {
                return@synchronized current
            }
            if (current == null) {
                val orderedTargets = (-1 until otherUserCount).toList().shuffled()
                val standardDelaysByTarget = orderedTargets.associateWith { generateStandardDelay() }
                val shortDelaysByTarget = orderedTargets.associateWith { generateShortDelay() }
                return@synchronized PrecomputedPlan(
                    otherUserCount = otherUserCount,
                    orderedTargets = orderedTargets,
                    standardDelaysByTarget = standardDelaysByTarget,
                    shortDelaysByTarget = shortDelaysByTarget
                ).also { precomputedPlan = it }
            }
            val existingTargets = current.orderedTargets.toMutableList()
            val extraTargets = (current.otherUserCount until otherUserCount).toList().shuffled()
            extraTargets.forEach { target ->
                val insertIndex = Random.nextInt(existingTargets.size + 1)
                existingTargets.add(insertIndex, target)
            }
            val mergedStandardDelays = current.standardDelaysByTarget.toMutableMap()
            val mergedShortDelays = current.shortDelaysByTarget.toMutableMap()
            extraTargets.forEach { target ->
                mergedStandardDelays[target] = generateStandardDelay()
                mergedShortDelays[target] = generateShortDelay()
            }
            PrecomputedPlan(
                otherUserCount = otherUserCount,
                orderedTargets = existingTargets.toList(),
                standardDelaysByTarget = mergedStandardDelays.toMap(),
                shortDelaysByTarget = mergedShortDelays.toMap()
            ).also { precomputedPlan = it }
        }

    fun prepareExecutionPlan(
        isSelf: Boolean,
        otherUserSessionList: List<ChaoxingOtherUserSession?>
    ): SigningExecutionPlan {
        val plan = getOrCreatePrecomputedPlan(otherUserSessionList.size)
        val selectedTargets = buildSet {
            if (isSelf) add(-1)
            otherUserSessionList.forEachIndexed { index, session ->
                if (session != null) add(index)
            }
        }
        val targets = plan.orderedTargets.filter { it in selectedTargets }
        val standardDelays = targets.map { target ->
            plan.standardDelaysByTarget[target] ?: generateStandardDelay()
        }
        val shortDelays = targets.map { target ->
            plan.shortDelaysByTarget[target] ?: generateShortDelay()
        }
        return SigningExecutionPlan(
            targets = targets,
            standardDelays = standardDelays,
            shortDelays = shortDelays
        )
    }

    private suspend fun delayBeforeStep(
        stepIndex: Int,
        plan: SigningExecutionPlan,
        isFirstExecuted: Boolean,
        isCaptchaSigning: Boolean,
        isCaptchaResolvedByModel: Boolean
    ) {
        if (isFirstExecuted) return
        if (!isCaptchaSigning) {
            delay(plan.standardDelays[stepIndex])
        } else if (isCaptchaResolvedByModel) {
            delay(plan.shortDelays[stepIndex])
        }
    }

    private fun markRemainingTargetsFailed(
        plan: SigningExecutionPlan,
        fromStepIndex: Int,
        throwable: Throwable
    ) {
        for (pos in (fromStepIndex + 1) until plan.targets.size) {
            val remainingTarget = plan.targets[pos]
            val statusIndex = if (remainingTarget == -1) 0 else remainingTarget + 1
            if (signStatus[statusIndex].isSuccess.value != true) {
                signStatus[statusIndex].failed(throwable)
            }
        }
    }

    private suspend fun signSelfWithDeviceCodeReset(value: T): Result<ChaoxingSignResult> {
        val result = onSelfSigning(value)
        if (result.exceptionOrNull() !is ChaoxingDeviceCodeDuplicatedSignException) return result
        val client = ChaoxingHttpClient.instance ?: return result
        client.deviceCode = ChaoxingOtherUserHelper.resetDeviceCodeOnDuplicatedSign(
            context,
            client.phoneNumber
        )
        return onSelfSigning(value)
    }

    private suspend fun signOtherUserWithDeviceCodeReset(
        value: T,
        session: ChaoxingOtherUserSession,
        bypassChecking: Boolean,
        index: Int
    ): Result<ChaoxingSignResult> {
        val result = onOtherUserSigning(value, session, bypassChecking, index)
        if (result.exceptionOrNull() !is ChaoxingDeviceCodeDuplicatedSignException) return result
        ChaoxingOtherUserHelper.resetDeviceCodeOnDuplicatedSign(context, session.phoneNumber)
        return onOtherUserSigning(value, session, bypassChecking, index)
    }

    suspend fun retryOtherUserSigning(
        session: ChaoxingOtherUserSession,
        index: Int,
        bypassChecking: Boolean,
        hapticFeedback: HapticFeedback,
        coroutineScope: CoroutineScope,
        snackbarHost: SnackbarHostState
    ): Result<ChaoxingSignResult> {
        val realtimeParameterProvider = getSignRealtimeParameter
        val fallbackValue = storedValue
        return runCatching {
            val value = realtimeParameterProvider?.invoke() ?: fallbackValue
            ?: throw ChaoxingShouldSignOnceBeforeException()
            signOtherUserWithDeviceCodeReset(value, session, bypassChecking, index).getOrThrow()
                .also { signResult ->
                    if (signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel)
                        signStatus[1 + index].markCaptchaResolvedByModel()
                    signStatus[1 + index].isObsoleteSession.value = false
                    if (destination.endTime != null && System.currentTimeMillis() > destination.endTime!!)
                        signStatus[1 + index].successForLate()
                    else
                        signStatus[1 + index].success()
                    userSelections[index + 1] = false
                    onSigningFinished(value, session.name, true)
                }
        }.onFailure {
            if (it is CancellationException) throw it
            if (it is ChaoxingShouldSignOnceBeforeException) {
                signStatus[1 + index].isLoading.value = false
            } else {
                if (it.isSessionObsoletedCausing)
                    ChaoxingOtherUserHelper.markSessionObsoleted(session, context)
                signStatus[1 + index].failed(it)
                it.snackbarReport(
                    snackbarHost,
                    coroutineScope,
                    "重试签到失败",
                    hapticFeedback
                )
            }
        }
    }

    fun startContinuousSigning(
        isSelf: Boolean,
        otherUserSessionList: List<ChaoxingOtherUserSession?>,
        hapticFeedback: HapticFeedback,
        coroutineScope: CoroutineScope,
        snackbarHost: SnackbarHostState,
        getFreshEnc: suspend () -> T,
        onCurrentTargetChanged: (Int?) -> Unit,
        executionPlan: SigningExecutionPlan? = null
    ): Job {
        val plan = executionPlan ?: prepareExecutionPlan(isSelf, otherUserSessionList)
        return coroutineScope.launch {
            var isCaptchaSigning = false
            var isCaptchaResolvedByModel = false
            var isAnySkipped = false
            var isFirstExecuted = true
            val selfPhoneNumber = ChaoxingHttpClient.instance!!.phoneNumber
            for ((stepIndex, target) in plan.targets.withIndex()) {
                if (target == -1 && signStatus[0].isSuccess.value == true) continue
                if (target >= 0 && signStatus[target + 1].isSuccess.value == true) continue
                onCurrentTargetChanged(target)
                if (target == -1) {
                    signStatus[0].loading()
                    delayBeforeStep(
                        stepIndex,
                        plan,
                        isFirstExecuted,
                        isCaptchaSigning,
                        isCaptchaResolvedByModel
                    )
                    isFirstExecuted = false
                    while (true) {
                        val value = getFreshEnc()
                        storedValue = value
                        val result = signSelfWithDeviceCodeReset(value)
                        val failure = result.exceptionOrNull()
                        if (failure is CancellationException) throw failure
                        if (result.isSuccess) {
                            val signResult = result.getOrNull()!!
                            isCaptchaSigning = signResult.isCaptchaSigning
                            isCaptchaResolvedByModel =
                                signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel
                            if (signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel)
                                signStatus[0].markCaptchaResolvedByModel()
                            userSelections[0] = false
                            faceRecognitionData?.markSuccess(selfPhoneNumber, otherUserSessionList)
                            faceRecognitionData?.reportUsage(context, selfPhoneNumber, false)
                            if (destination.endTime != null && System.currentTimeMillis() > destination.endTime!!)
                                signStatus[0].successForLate()
                            else
                                signStatus[0].success()
                            onSigningFinished(
                                value,
                                ChaoxingHttpClient.instance!!.name,
                                false
                            )
                            break
                        } else {
                            val throwable = failure!!
                            if (throwable is QRCodeExpiredException) {
                                delay(500.milliseconds)
                                continue
                            }
                            if (throwable is ChaoxingFaceSignException)
                                faceRecognitionData?.markFailure(
                                    selfPhoneNumber,
                                    otherUserSessionList
                                )
                            faceRecognitionData?.reportUsage(
                                context,
                                selfPhoneNumber,
                                throwable is ChaoxingFaceSignException
                            )
                            signStatus[0].failed(throwable)
                            throwable.ifShouldDeselect {
                                userSelections[0] = false
                            }
                            if (throwable.isSkippableInContinuousSigning) {
                                throwable.snackbarReport(
                                    snackbarHost,
                                    coroutineScope,
                                    "为${ChaoxingHttpClient.instance!!.name}签到失败，已跳过",
                                    hapticFeedback
                                )
                                isAnySkipped = true
                                break
                            }
                            if (throwable is ChaoxingSigner.WrongPositionException &&
                                throwable.isAlreadyDisabledRandomizedLocation &&
                                signStatus.none { it.isSuccess.value == true }
                            ) {
                                markRemainingTargetsFailed(plan, stepIndex, throwable)
                                snackbarHost.displaySnackbar(
                                    "签到位置超出范围，请重新选择位置",
                                    coroutineScope
                                )
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            } else if (throwable !is ChaoxingCaptchaCancelledException) {
                                throwable.snackbarReport(
                                    snackbarHost,
                                    coroutineScope,
                                    "为${ChaoxingHttpClient.instance!!.name}签到失败",
                                    hapticFeedback
                                )
                            }
                            onCurrentTargetChanged(null)
                            onAllSigningFinished(false)
                            return@launch
                        }
                    }
                } else {
                    val session = otherUserSessionList.getOrNull(target) ?: continue
                    signStatus[target + 1].loading()
                    delayBeforeStep(
                        stepIndex,
                        plan,
                        isFirstExecuted,
                        isCaptchaSigning,
                        isCaptchaResolvedByModel
                    )
                    isFirstExecuted = false
                    while (true) {
                        val value = getFreshEnc()
                        storedValue = value
                        val result = signOtherUserWithDeviceCodeReset(value, session, false, target)
                        val failure = result.exceptionOrNull()
                        if (failure is CancellationException) throw failure
                        if (result.isSuccess) {
                            val signResult = result.getOrNull()!!
                            isCaptchaSigning = signResult.isCaptchaSigning
                            isCaptchaResolvedByModel =
                                signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel
                            if (signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel)
                                signStatus[1 + target].markCaptchaResolvedByModel()
                            signStatus[1 + target].isObsoleteSession.value = false
                            if (destination.endTime != null && System.currentTimeMillis() > destination.endTime!!)
                                signStatus[1 + target].successForLate()
                            else
                                signStatus[1 + target].success()
                            userSelections[target + 1] = false
                            faceRecognitionData?.markSuccess(
                                session.phoneNumber,
                                otherUserSessionList
                            )
                            faceRecognitionData?.reportUsage(context, session.phoneNumber, false)
                            onSigningFinished(value, session.name, true)
                            break
                        } else {
                            val throwable = failure!!
                            if (throwable is QRCodeExpiredException) {
                                delay(500.milliseconds)
                                continue
                            }
                            if (throwable.isSessionObsoletedCausing) {
                                signStatus[target + 1].markSessionObsoleted()
                                ChaoxingOtherUserHelper.markSessionObsoleted(session, context)
                            }
                            if (throwable is ChaoxingFaceSignException)
                                faceRecognitionData?.markFailure(
                                    session.phoneNumber,
                                    otherUserSessionList
                                )
                            faceRecognitionData?.reportUsage(
                                context,
                                session.phoneNumber,
                                throwable is ChaoxingFaceSignException
                            )
                            signStatus[target + 1].failed(throwable)
                            throwable.ifShouldDeselect {
                                userSelections[target + 1] = false
                            }
                            if (throwable.isSkippableInContinuousSigning) {
                                throwable.snackbarReport(
                                    snackbarHost,
                                    coroutineScope,
                                    "为${session.name}签到失败，已跳过",
                                    hapticFeedback
                                )
                                isAnySkipped = true
                                break
                            }
                            if (throwable is ChaoxingSigner.WrongPositionException &&
                                throwable.isAlreadyDisabledRandomizedLocation &&
                                signStatus.none { it.isSuccess.value == true }
                            ) {
                                markRemainingTargetsFailed(plan, stepIndex, throwable)
                                snackbarHost.displaySnackbar(
                                    "签到位置超出范围，请重新选择位置",
                                    coroutineScope
                                )
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            } else if (throwable !is ChaoxingCaptchaCancelledException) {
                                throwable.snackbarReport(
                                    snackbarHost,
                                    coroutineScope,
                                    "为${session.name}签到失败",
                                    hapticFeedback
                                )
                            }
                            onCurrentTargetChanged(null)
                            onAllSigningFinished(false)
                            return@launch
                        }
                    }
                }
            }
            onCurrentTargetChanged(null)
            onAllSigningFinished(!isAnySkipped)
        }
    }

    fun startSigning(
        value: T,
        isSelf: Boolean,
        otherUserSessionList: List<ChaoxingOtherUserSession?>,
        hapticFeedback: HapticFeedback,
        coroutineScope: CoroutineScope,
        snackbarHost: SnackbarHostState,
        executionPlan: SigningExecutionPlan? = null
    ) {
        val plan = executionPlan ?: prepareExecutionPlan(isSelf, otherUserSessionList)
        storedValue = value
        val selfPhoneNumber = ChaoxingHttpClient.instance!!.phoneNumber
        coroutineScope.launch {
            var isCaptchaSigning = false
            var isCaptchaResolvedByModel = false
            var isFirstExecuted = true
            var isAnyHardFailure = false
            for ((stepIndex, target) in plan.targets.withIndex()) {
                if (target == -1) {
                    if (signStatus[0].isSuccess.value == true) continue
                    signStatus[0].loading()
                    delayBeforeStep(
                        stepIndex,
                        plan,
                        isFirstExecuted,
                        isCaptchaSigning,
                        isCaptchaResolvedByModel
                    )
                    isFirstExecuted = false
                    signSelfWithDeviceCodeReset(value).onSuccess { signResult ->
                        isCaptchaSigning = signResult.isCaptchaSigning
                        isCaptchaResolvedByModel =
                            signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel
                        if (isCaptchaResolvedByModel)
                            signStatus[0].markCaptchaResolvedByModel()
                        userSelections[0] = false
                        faceRecognitionData?.markSuccess(selfPhoneNumber, otherUserSessionList)
                        faceRecognitionData?.reportUsage(context, selfPhoneNumber, false)
                        if (destination.endTime != null && System.currentTimeMillis() > destination.endTime!!)
                            signStatus[0].successForLate()
                        else
                            signStatus[0].success()
                        onSigningFinished(value, ChaoxingHttpClient.instance!!.name, false)
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
                        if (throwable is ChaoxingFaceSignException)
                            faceRecognitionData?.markFailure(selfPhoneNumber, otherUserSessionList)
                        faceRecognitionData?.reportUsage(
                            context,
                            selfPhoneNumber,
                            throwable is ChaoxingFaceSignException
                        )
                        signStatus[0].failed(throwable)
                        var isDeselected = false
                        throwable.ifShouldDeselect {
                            userSelections[0] = false
                            isDeselected = true
                        }
                        if (!isDeselected) isAnyHardFailure = true
                        if (throwable is QRCodeExpiredException) {
                            markRemainingTargetsFailed(plan, stepIndex, throwable)
                            snackbarHost.displaySnackbar(
                                "签到二维码已过期，请重新扫码",
                                coroutineScope
                            )
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            onAllSigningFinished(false)
                            return@launch
                        } else if (throwable is ChaoxingSigner.WrongPositionException &&
                            throwable.isAlreadyDisabledRandomizedLocation &&
                            signStatus.none { it.isSuccess.value == true }
                        ) {
                            markRemainingTargetsFailed(plan, stepIndex, throwable)
                            snackbarHost.displaySnackbar(
                                "签到位置超出范围，请重新选择位置",
                                coroutineScope
                            )
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            onAllSigningFinished(false)
                            return@launch
                        } else if (throwable !is ChaoxingCaptchaCancelledException) {
                            throwable.snackbarReport(
                                snackbarHost,
                                coroutineScope,
                                "为${ChaoxingHttpClient.instance!!.name}签到失败",
                                hapticFeedback
                            )
                        }
                    }
                } else {
                    val session = otherUserSessionList.getOrNull(target) ?: continue
                    if (signStatus[target + 1].isSuccess.value == true) continue
                    signStatus[target + 1].loading()
                    delayBeforeStep(
                        stepIndex,
                        plan,
                        isFirstExecuted,
                        isCaptchaSigning,
                        isCaptchaResolvedByModel
                    )
                    isFirstExecuted = false
                    signOtherUserWithDeviceCodeReset(value, session, false, target).onSuccess {
                        isCaptchaSigning = it.isCaptchaSigning
                        isCaptchaResolvedByModel =
                            it.isCaptchaSigning && it.isCaptchaResolvedByModel
                        if (isCaptchaResolvedByModel)
                            signStatus[1 + target].markCaptchaResolvedByModel()
                        signStatus[1 + target].isObsoleteSession.value = false
                        if (destination.endTime != null && System.currentTimeMillis() > destination.endTime!!)
                            signStatus[1 + target].successForLate()
                        else
                            signStatus[1 + target].success()
                        userSelections[target + 1] = false
                        faceRecognitionData?.markSuccess(session.phoneNumber, otherUserSessionList)
                        faceRecognitionData?.reportUsage(context, session.phoneNumber, false)
                        onSigningFinished(value, session.name, true)
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
                        if (throwable.isSessionObsoletedCausing) {
                            signStatus[target + 1].markSessionObsoleted()
                            ChaoxingOtherUserHelper.markSessionObsoleted(session, context)
                        }
                        if (throwable is ChaoxingFaceSignException)
                            faceRecognitionData?.markFailure(
                                session.phoneNumber,
                                otherUserSessionList
                            )
                        faceRecognitionData?.reportUsage(
                            context,
                            session.phoneNumber,
                            throwable is ChaoxingFaceSignException
                        )
                        if (throwable !is ChaoxingCaptchaCancelledException) {
                            throwable.snackbarReport(
                                snackbarHost,
                                coroutineScope,
                                "为${session.name}签到失败",
                                hapticFeedback
                            )
                        }
                        var isDeselected = false
                        throwable.ifShouldDeselect {
                            userSelections[target + 1] = false
                            isDeselected = true
                        }
                        if (!isDeselected) isAnyHardFailure = true
                        signStatus[target + 1].failed(throwable)
                        if (throwable is QRCodeExpiredException) {
                            markRemainingTargetsFailed(plan, stepIndex, throwable)
                            snackbarHost.displaySnackbar(
                                "签到二维码已过期，请重新扫码",
                                coroutineScope
                            )
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            onAllSigningFinished(false)
                            return@launch
                        } else if (throwable is ChaoxingSigner.WrongPositionException &&
                            throwable.isAlreadyDisabledRandomizedLocation &&
                            signStatus.none { it.isSuccess.value == true }
                        ) {
                            markRemainingTargetsFailed(plan, stepIndex, throwable)
                            snackbarHost.displaySnackbar(
                                "签到位置超出范围，请重新选择位置",
                                coroutineScope
                            )
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            onAllSigningFinished(false)
                            return@launch
                        }
                    }
                }
            }
            onAllSigningFinished(!isAnyHardFailure)
        }
    }
}

private val Throwable.isSkippableInContinuousSigning: Boolean
    get() = this is ChaoxingSigner.AlreadySignedException ||
            this is ChaoxingSigner.PredictedAlreadySignedException ||
            this is ChaoxingSigner.SignActivityNoPermissionException ||
            this is ChaoxingUserSessionOutdatedException
