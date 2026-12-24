/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.signer

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingOtherUserHelper
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.entity.ChaoxingSignResult
import io.starsign.app.signer.ChaoxingQRCodeSigner.QRCodeExpiredException
import io.starsign.app.utilities.ChaoxingCaptchaCancelledException
import io.starsign.app.utilities.ChaoxingDeviceCodeDuplicatedSignException
import io.starsign.app.utilities.ChaoxingFaceSignException
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.ChaoxingUserSessionOutdatedException
import io.starsign.app.utilities.ifShouldDeselect
import io.starsign.app.utilities.isSessionObsoletedCausing
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

data class SigningExecutionPlan(
    val targets: List<Int>,
    val standardDelays: List<Duration>,
    val shortDelays: List<Duration>
)

/**
 * 批量签到与连续扫码签到的执行调度器：
 * 仅负责目标随机化排序、防风控延时、重复设备码重试与流程控制，所有状态变更与提示通过 [ChaoxingSignEvent] 向上输出。
 */
class ChaoxingSignHandler<in T>(
    private val onSelfSigning: suspend (value: T) -> Result<ChaoxingSignResult>,
    private val onOtherUserSigning: suspend (value: T, session: ChaoxingOtherUserSession, bypassChecking: Boolean, index: Int) -> Result<ChaoxingSignResult>,
    private val signEndTime: Long?,
    private val onSigningFinished: suspend (value: T, name: String, isOtherUser: Boolean) -> Unit,
    private val isTargetSucceeded: (statusIndex: Int) -> Boolean,
    private val hasAnySucceeded: () -> Boolean,
    private val onEvent: suspend (ChaoxingSignEvent) -> Unit,
    private val getSignRealtimeParameter: (suspend () -> T)? = null,
    private val signTimeSpan: Duration = LONG_SIGN_TIME_SPAN,
    private val selfPhoneNumberProvider: () -> String = { ChaoxingHttpClient.instance!!.phoneNumber },
    private val selfNameProvider: () -> String = { ChaoxingHttpClient.instance!!.name },
    private val onResetSelfDeviceCode: suspend () -> Unit = {},
    private val onResetOtherDeviceCode: suspend (ChaoxingOtherUserSession) -> Unit = {},
    private val onMarkSessionObsoleted: suspend (ChaoxingOtherUserSession) -> Unit = {},
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val delayProvider: suspend (Duration) -> Unit = { delay(it) }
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

        fun <T> createWithAndroidContext(
            context: Context,
            onSelfSigning: suspend (value: T) -> Result<ChaoxingSignResult>,
            onOtherUserSigning: suspend (value: T, session: ChaoxingOtherUserSession, bypassChecking: Boolean, index: Int) -> Result<ChaoxingSignResult>,
            signEndTime: Long?,
            onSigningFinished: suspend (value: T, name: String, isOtherUser: Boolean) -> Unit,
            isTargetSucceeded: (statusIndex: Int) -> Boolean,
            hasAnySucceeded: () -> Boolean,
            onEvent: suspend (ChaoxingSignEvent) -> Unit,
            getSignRealtimeParameter: (suspend () -> T)? = null,
            signTimeSpan: Duration = LONG_SIGN_TIME_SPAN
        ): ChaoxingSignHandler<T> {
            val appContext = context.applicationContext
            return ChaoxingSignHandler(
                onSelfSigning = onSelfSigning,
                onOtherUserSigning = onOtherUserSigning,
                signEndTime = signEndTime,
                onSigningFinished = onSigningFinished,
                isTargetSucceeded = isTargetSucceeded,
                hasAnySucceeded = hasAnySucceeded,
                onEvent = onEvent,
                getSignRealtimeParameter = getSignRealtimeParameter,
                signTimeSpan = signTimeSpan,
                onResetSelfDeviceCode = {
                    val client = ChaoxingHttpClient.instance ?: return@ChaoxingSignHandler
                    client.deviceCode = ChaoxingOtherUserHelper.resetDeviceCodeOnDuplicatedSign(
                        appContext,
                        client.phoneNumber
                    )
                },
                onResetOtherDeviceCode = { session ->
                    ChaoxingOtherUserHelper.resetDeviceCodeOnDuplicatedSign(
                        appContext,
                        session.phoneNumber
                    )
                },
                onMarkSessionObsoleted = { session ->
                    ChaoxingOtherUserHelper.markSessionObsoleted(session, appContext)
                }
            )
        }
    }

    class ChaoxingShouldSignOnceBeforeException :
        ChaoxingPredictableException("请先发起一次签到后再重试")

    @Volatile
    private var storedValue: T? = null
    private val planLock = Any()
    private var precomputedPlan: PrecomputedPlan? = null

    val hasSignRealtimeParameter: Boolean
        get() = getSignRealtimeParameter != null

    private fun isLateNow(): Boolean = signEndTime != null && nowMillis() > signEndTime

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
            delayProvider(plan.standardDelays[stepIndex])
        } else if (isCaptchaResolvedByModel) {
            delayProvider(plan.shortDelays[stepIndex])
        }
    }

    private suspend fun markRemainingTargetsFailed(
        plan: SigningExecutionPlan,
        fromStepIndex: Int,
        throwable: Throwable
    ) {
        for (pos in (fromStepIndex + 1) until plan.targets.size) {
            val remainingTarget = plan.targets[pos]
            val statusIndex = if (remainingTarget == -1) 0 else remainingTarget + 1
            if (!isTargetSucceeded(statusIndex)) {
                onEvent(ChaoxingSignEvent.StatusFailed(statusIndex, throwable))
            }
        }
    }

    private suspend fun signSelfWithDeviceCodeReset(value: T): Result<ChaoxingSignResult> {
        val result = runCatching { onSelfSigning(value) }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            return Result.failure(throwable)
        }
        if (result.exceptionOrNull() !is ChaoxingDeviceCodeDuplicatedSignException) return result
        runCatching { onResetSelfDeviceCode() }.exceptionOrNull()?.let { throwable ->
            if (throwable is CancellationException) throw throwable
            return Result.failure(throwable)
        }
        return runCatching { onSelfSigning(value) }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            Result.failure(throwable)
        }
    }

    private suspend fun signOtherUserWithDeviceCodeReset(
        value: T,
        session: ChaoxingOtherUserSession,
        bypassChecking: Boolean,
        index: Int
    ): Result<ChaoxingSignResult> {
        val result = runCatching {
            onOtherUserSigning(value, session, bypassChecking, index)
        }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            return Result.failure(throwable)
        }
        if (result.exceptionOrNull() !is ChaoxingDeviceCodeDuplicatedSignException) return result
        runCatching { onResetOtherDeviceCode(session) }.exceptionOrNull()?.let { throwable ->
            if (throwable is CancellationException) throw throwable
            return Result.failure(throwable)
        }
        return runCatching {
            onOtherUserSigning(value, session, bypassChecking, index)
        }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            Result.failure(throwable)
        }
    }

    private suspend fun markSessionObsoletedSafely(session: ChaoxingOtherUserSession) {
        runCatching { onMarkSessionObsoleted(session) }
            .onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                // 会话过期落库异常不应阻断失败状态展示与批量终态复位
            }
    }

    suspend fun retryOtherUserSigning(
        session: ChaoxingOtherUserSession,
        index: Int,
        bypassChecking: Boolean
    ): Result<ChaoxingSignResult> {
        val realtimeParameterProvider = getSignRealtimeParameter
        val fallbackValue = storedValue
        val statusIndex = 1 + index
        return runCatching {
            val value = realtimeParameterProvider?.invoke() ?: fallbackValue
                ?: throw ChaoxingShouldSignOnceBeforeException()
            signOtherUserWithDeviceCodeReset(value, session, bypassChecking, index).getOrThrow()
                .also { signResult ->
                    onEvent(
                        ChaoxingSignEvent.StatusSucceeded(
                            statusIndex = statusIndex,
                            isLate = isLateNow(),
                            isCaptchaResolvedByModel = signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel
                        )
                    )
                    onEvent(ChaoxingSignEvent.DeselectTarget(statusIndex))
                    onSigningFinished(value, session.name, true)
                }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
            if (throwable is ChaoxingShouldSignOnceBeforeException) {
                onEvent(ChaoxingSignEvent.StatusLoadingCleared(statusIndex))
            } else {
                val isObsolete = throwable.isSessionObsoletedCausing
                if (isObsolete) {
                    markSessionObsoletedSafely(session)
                }
                onEvent(
                    ChaoxingSignEvent.StatusFailed(
                        statusIndex = statusIndex,
                        throwable = throwable,
                        isSessionObsoleted = isObsolete
                    )
                )
                onEvent(ChaoxingSignEvent.ErrorReport(throwable, "重试签到失败"))
            }
        }
    }

    fun startContinuousSigning(
        isSelf: Boolean,
        otherUserSessionList: List<ChaoxingOtherUserSession?>,
        coroutineScope: CoroutineScope,
        getFreshEnc: suspend () -> T,
        executionPlan: SigningExecutionPlan? = null,
        retryOnQRCodeExpired: Boolean = true
    ): Job {
        val plan = executionPlan ?: prepareExecutionPlan(isSelf, otherUserSessionList)
        return coroutineScope.launch {
            var hasEmittedAllFinished = false
            var isCancelled = false
            var activeStatusIndex: Int? = null
            try {
                runCatching {
                    var isCaptchaSigning = false
                    var isCaptchaResolvedByModel = false
                    var isAnySkipped = false
                    var isFirstExecuted = true
                    val selfPhoneNumber = selfPhoneNumberProvider()
                    for ((stepIndex, target) in plan.targets.withIndex()) {
                        val statusIndex = if (target == -1) 0 else target + 1
                        if (isTargetSucceeded(statusIndex)) continue
                        val session = if (target == -1) null else (otherUserSessionList.getOrNull(target) ?: continue)
                        val targetName = session?.name ?: selfNameProvider()
                        val targetPhoneNumber = session?.phoneNumber ?: selfPhoneNumber

                        onEvent(ChaoxingSignEvent.CurrentTargetChanged(target))
                        activeStatusIndex = statusIndex
                        onEvent(ChaoxingSignEvent.StatusLoading(statusIndex))
                        delayBeforeStep(
                            stepIndex = stepIndex,
                            plan = plan,
                            isFirstExecuted = isFirstExecuted,
                            isCaptchaSigning = isCaptchaSigning,
                            isCaptchaResolvedByModel = isCaptchaResolvedByModel
                        )
                        isFirstExecuted = false
                        while (true) {
                            val value = getFreshEnc()
                            storedValue = value
                            val result = if (session == null) {
                                signSelfWithDeviceCodeReset(value)
                            } else {
                                signOtherUserWithDeviceCodeReset(value, session, false, target)
                            }
                            val failure = result.exceptionOrNull()
                            if (failure is CancellationException) throw failure
                            if (result.isSuccess) {
                                val signResult = result.getOrNull()!!
                                isCaptchaSigning = signResult.isCaptchaSigning
                                isCaptchaResolvedByModel =
                                    signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel
                                activeStatusIndex = null
                                onEvent(
                                    ChaoxingSignEvent.StatusSucceeded(
                                        statusIndex = statusIndex,
                                        isLate = isLateNow(),
                                        isCaptchaResolvedByModel = isCaptchaResolvedByModel
                                    )
                                )
                                onEvent(ChaoxingSignEvent.DeselectTarget(statusIndex))
                                onEvent(
                                    ChaoxingSignEvent.FaceOutcome(
                                        phoneNumber = targetPhoneNumber,
                                        isSuccess = true,
                                        isFaceException = false,
                                        otherUserSessionList = otherUserSessionList
                                    )
                                )
                                onSigningFinished(value, targetName, session != null)
                                break
                            } else {
                                val throwable = failure!!
                                if (throwable is QRCodeExpiredException && retryOnQRCodeExpired) {
                                    delayProvider(500.milliseconds)
                                    continue
                                }
                                val isObsolete = session != null && throwable.isSessionObsoletedCausing
                                if (session != null && isObsolete) {
                                    markSessionObsoletedSafely(session)
                                }
                                onEvent(
                                    ChaoxingSignEvent.FaceOutcome(
                                        phoneNumber = targetPhoneNumber,
                                        isSuccess = false,
                                        isFaceException = throwable is ChaoxingFaceSignException,
                                        otherUserSessionList = otherUserSessionList
                                    )
                                )
                                activeStatusIndex = null
                                onEvent(
                                    ChaoxingSignEvent.StatusFailed(
                                        statusIndex = statusIndex,
                                        throwable = throwable,
                                        isSessionObsoleted = isObsolete
                                    )
                                )
                                var isDeselected = false
                                throwable.ifShouldDeselect {
                                    isDeselected = true
                                }
                                if (isDeselected) {
                                    onEvent(ChaoxingSignEvent.DeselectTarget(statusIndex))
                                }
                                if (throwable is QRCodeExpiredException) {
                                    markRemainingTargetsFailed(plan, stepIndex, throwable)
                                    onEvent(
                                        ChaoxingSignEvent.SnackbarMessage(
                                            message = "签到二维码已过期，请重新扫码",
                                            haptic = SignHapticType.REJECT
                                        )
                                    )
                                    onEvent(ChaoxingSignEvent.CurrentTargetChanged(null))
                                    hasEmittedAllFinished = true
                                    onEvent(ChaoxingSignEvent.AllFinished(false))
                                    return@runCatching
                                }
                                if (throwable.isSkippableInContinuousSigning) {
                                    onEvent(
                                        ChaoxingSignEvent.ErrorReport(
                                            throwable = throwable,
                                            prefix = "为${targetName}签到失败，已跳过"
                                        )
                                    )
                                    isAnySkipped = true
                                    break
                                }
                                if (throwable is ChaoxingSigner.WrongPositionException &&
                                    throwable.isAlreadyDisabledRandomizedLocation &&
                                    !hasAnySucceeded()
                                ) {
                                    markRemainingTargetsFailed(plan, stepIndex, throwable)
                                    onEvent(
                                        ChaoxingSignEvent.SnackbarMessage(
                                            message = "签到位置超出范围，请重新选择位置",
                                            haptic = SignHapticType.REJECT
                                        )
                                    )
                                } else if (throwable !is ChaoxingCaptchaCancelledException) {
                                    onEvent(
                                        ChaoxingSignEvent.ErrorReport(
                                            throwable = throwable,
                                            prefix = "为${targetName}签到失败"
                                        )
                                    )
                                }
                                onEvent(ChaoxingSignEvent.CurrentTargetChanged(null))
                                hasEmittedAllFinished = true
                                onEvent(ChaoxingSignEvent.AllFinished(false))
                                return@runCatching
                            }
                        }
                    }
                    onEvent(ChaoxingSignEvent.CurrentTargetChanged(null))
                    hasEmittedAllFinished = true
                    onEvent(ChaoxingSignEvent.AllFinished(!isAnySkipped))
                }.onFailure { throwable ->
                    if (throwable is CancellationException) {
                        isCancelled = true
                        throw throwable
                    }
                    activeStatusIndex?.let { index ->
                        activeStatusIndex = null
                        onEvent(ChaoxingSignEvent.StatusFailed(index, throwable))
                    }
                    onEvent(ChaoxingSignEvent.ErrorReport(throwable, "签到流程异常中断"))
                }
            } finally {
                if (!isCancelled && !hasEmittedAllFinished) {
                    activeStatusIndex?.let { index ->
                        onEvent(ChaoxingSignEvent.StatusLoadingCleared(index))
                    }
                    onEvent(ChaoxingSignEvent.CurrentTargetChanged(null))
                    onEvent(ChaoxingSignEvent.AllFinished(false))
                }
            }
        }
    }

    fun startSigning(
        value: T,
        isSelf: Boolean,
        otherUserSessionList: List<ChaoxingOtherUserSession?>,
        coroutineScope: CoroutineScope,
        executionPlan: SigningExecutionPlan? = null
    ): Job {
        val plan = executionPlan ?: prepareExecutionPlan(isSelf, otherUserSessionList)
        storedValue = value
        return coroutineScope.launch {
            var hasEmittedAllFinished = false
            var isCancelled = false
            var activeStatusIndex: Int? = null
            try {
                runCatching {
                    val selfPhoneNumber = selfPhoneNumberProvider()
                    var isCaptchaSigning = false
                    var isCaptchaResolvedByModel = false
                    var isFirstExecuted = true
                    var isAnyHardFailure = false
                    for ((stepIndex, target) in plan.targets.withIndex()) {
                        val statusIndex = if (target == -1) 0 else target + 1
                        if (isTargetSucceeded(statusIndex)) continue
                        val session = if (target == -1) null else (otherUserSessionList.getOrNull(target) ?: continue)
                        val targetName = session?.name ?: selfNameProvider()
                        val targetPhoneNumber = session?.phoneNumber ?: selfPhoneNumber

                        activeStatusIndex = statusIndex
                        onEvent(ChaoxingSignEvent.StatusLoading(statusIndex))
                        delayBeforeStep(
                            stepIndex = stepIndex,
                            plan = plan,
                            isFirstExecuted = isFirstExecuted,
                            isCaptchaSigning = isCaptchaSigning,
                            isCaptchaResolvedByModel = isCaptchaResolvedByModel
                        )
                        isFirstExecuted = false
                        val result = if (session == null) {
                            signSelfWithDeviceCodeReset(value)
                        } else {
                            signOtherUserWithDeviceCodeReset(value, session, false, target)
                        }
                        result.onSuccess { signResult ->
                            isCaptchaSigning = signResult.isCaptchaSigning
                            isCaptchaResolvedByModel =
                                signResult.isCaptchaSigning && signResult.isCaptchaResolvedByModel
                            activeStatusIndex = null
                            onEvent(
                                ChaoxingSignEvent.StatusSucceeded(
                                    statusIndex = statusIndex,
                                    isLate = isLateNow(),
                                    isCaptchaResolvedByModel = isCaptchaResolvedByModel
                                )
                            )
                            onEvent(ChaoxingSignEvent.DeselectTarget(statusIndex))
                            onEvent(
                                ChaoxingSignEvent.FaceOutcome(
                                    phoneNumber = targetPhoneNumber,
                                    isSuccess = true,
                                    isFaceException = false,
                                    otherUserSessionList = otherUserSessionList
                                )
                            )
                            onSigningFinished(value, targetName, session != null)
                        }.onFailure { throwable ->
                            if (throwable is CancellationException) throw throwable
                            val isObsolete = session != null && throwable.isSessionObsoletedCausing
                            if (session != null && isObsolete) {
                                markSessionObsoletedSafely(session)
                            }
                            onEvent(
                                ChaoxingSignEvent.FaceOutcome(
                                    phoneNumber = targetPhoneNumber,
                                    isSuccess = false,
                                    isFaceException = throwable is ChaoxingFaceSignException,
                                    otherUserSessionList = otherUserSessionList
                                )
                            )
                            activeStatusIndex = null
                            onEvent(
                                ChaoxingSignEvent.StatusFailed(
                                    statusIndex = statusIndex,
                                    throwable = throwable,
                                    isSessionObsoleted = isObsolete
                                )
                            )
                            var isDeselected = false
                            throwable.ifShouldDeselect {
                                isDeselected = true
                            }
                            if (isDeselected) {
                                onEvent(ChaoxingSignEvent.DeselectTarget(statusIndex))
                            }
                            if (!isDeselected) isAnyHardFailure = true
                            if (throwable is QRCodeExpiredException) {
                                markRemainingTargetsFailed(plan, stepIndex, throwable)
                                onEvent(
                                    ChaoxingSignEvent.SnackbarMessage(
                                        message = "签到二维码已过期，请重新扫码",
                                        haptic = SignHapticType.REJECT
                                    )
                                )
                                hasEmittedAllFinished = true
                                onEvent(ChaoxingSignEvent.AllFinished(false))
                                return@runCatching
                            } else if (throwable is ChaoxingSigner.WrongPositionException &&
                                throwable.isAlreadyDisabledRandomizedLocation &&
                                !hasAnySucceeded()
                            ) {
                                markRemainingTargetsFailed(plan, stepIndex, throwable)
                                onEvent(
                                    ChaoxingSignEvent.SnackbarMessage(
                                        message = "签到位置超出范围，请重新选择位置",
                                        haptic = SignHapticType.REJECT
                                    )
                                )
                                hasEmittedAllFinished = true
                                onEvent(ChaoxingSignEvent.AllFinished(false))
                                return@runCatching
                            } else if (throwable !is ChaoxingCaptchaCancelledException) {
                                onEvent(
                                    ChaoxingSignEvent.ErrorReport(
                                        throwable = throwable,
                                        prefix = "为${targetName}签到失败"
                                    )
                                )
                            }
                        }
                    }
                    hasEmittedAllFinished = true
                    onEvent(ChaoxingSignEvent.AllFinished(!isAnyHardFailure))
                }.onFailure { throwable ->
                    if (throwable is CancellationException) {
                        isCancelled = true
                        throw throwable
                    }
                    activeStatusIndex?.let { index ->
                        activeStatusIndex = null
                        onEvent(ChaoxingSignEvent.StatusFailed(index, throwable))
                    }
                    onEvent(ChaoxingSignEvent.ErrorReport(throwable, "签到流程异常中断"))
                }
            } finally {
                if (!isCancelled && !hasEmittedAllFinished) {
                    activeStatusIndex?.let { index ->
                        onEvent(ChaoxingSignEvent.StatusLoadingCleared(index))
                    }
                    onEvent(ChaoxingSignEvent.AllFinished(false))
                }
            }
        }
    }
}

private val Throwable.isSkippableInContinuousSigning: Boolean
    get() = this is ChaoxingSigner.AlreadySignedException ||
        this is ChaoxingSigner.PredictedAlreadySignedException ||
        this is ChaoxingSigner.SignActivityNoPermissionException ||
        this is ChaoxingUserSessionOutdatedException
