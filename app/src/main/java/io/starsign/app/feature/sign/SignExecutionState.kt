/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.sign

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import io.starsign.app.entity.ChaoxingSignStatus
import io.starsign.app.signer.ChaoxingSignEvent
import io.starsign.app.signer.SignHapticType
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 一次性 UI 副作用队列条目：通过单调递增 [id] 确保每条提示或触感仅被消费一次，不随重组重放。
 */
sealed interface SignUiEffect {
    val id: Long

    data class Haptic(
        override val id: Long,
        val type: SignHapticType
    ) : SignUiEffect

    data class SnackbarMessage(
        override val id: Long,
        val message: String,
        val haptic: SignHapticType? = null
    ) : SignUiEffect

    data class ErrorReport(
        override val id: Long,
        val throwable: Throwable,
        val prefix: String
    ) : SignUiEffect
}

data class SignExecutionUiState(
    val statuses: List<ChaoxingSignStatus> = listOf(ChaoxingSignStatus()),
    val currentTarget: Int? = null,
    val pendingEffects: List<SignUiEffect> = emptyList()
)

/**
 * 签到页面共用的纯 Kotlin 状态持有者：
 * 承接 [ChaoxingSignEvent] 归约只读状态列表，并将 Snackbar/触感反馈排入一次性副作用队列。
 */
class SignExecutionStateHolder(
    initialSelfStatus: ChaoxingSignStatus = ChaoxingSignStatus()
) {
    private val nextEffectId = AtomicLong(1L)
    private val succeededIndicesInSession = ConcurrentHashMap.newKeySet<Int>()
    @Volatile
    private var preMarkedAlreadySignedIndex: Int? = null
    private val _uiState = MutableStateFlow(
        SignExecutionUiState(statuses = listOf(initialSelfStatus))
    )
    val uiState: StateFlow<SignExecutionUiState> = _uiState.asStateFlow()

    val statuses: List<ChaoxingSignStatus>
        get() = _uiState.value.statuses

    fun initializeStatuses(
        otherUserCount: Int,
        isCurrentAlreadySigned: Boolean,
        preMarkedSignedIndex: Int? = if (isCurrentAlreadySigned) 0 else null
    ) {
        _uiState.update { state ->
            val totalCount = 1 + otherUserCount.coerceAtLeast(0)
            val effectivePreMarkedIndex = if (isCurrentAlreadySigned) {
                preMarkedSignedIndex?.takeIf { it in 0 until totalCount }
            } else {
                null
            }
            preMarkedAlreadySignedIndex = effectivePreMarkedIndex?.takeIf {
                it !in succeededIndicesInSession
            }
            val resized = List(totalCount) { index ->
                val existing = state.statuses.getOrNull(index)
                val hasProgressed = existing != null &&
                    (existing.isLoading || existing.isSuccess != null || existing.error.isNotEmpty())
                when {
                    index == effectivePreMarkedIndex -> {
                        (existing ?: ChaoxingSignStatus()).copy(isSuccess = true)
                    }
                    index == 0 && existing != null && hasProgressed -> existing
                    index == 0 -> (existing ?: ChaoxingSignStatus()).copy(isSuccess = null)
                    else -> ChaoxingSignStatus()
                }
            }
            state.copy(statuses = resized)
        }
    }

    fun markRetrying(statusIndex: Int) {
        updateStatusAt(statusIndex) { it.asRetrying() }
    }

    fun clearObsoleteSession(statusIndex: Int) {
        updateStatusAt(statusIndex) { it.withObsoleteSessionCleared() }
    }

    fun clearPendingLoading() {
        _uiState.update { state ->
            state.copy(
                statuses = state.statuses.map { it.asLoadingCleared() },
                currentTarget = null
            )
        }
    }

    fun isTargetSucceeded(statusIndex: Int): Boolean =
        _uiState.value.statuses.getOrNull(statusIndex)?.isSuccess == true

    /**
     * 排除进入页面时预置的“已签到”标记（常规模式为主账号，克隆模式为被克隆账号），仅统计本轮实际签到成功的目标。
     */
    fun hasAnySucceeded(): Boolean {
        val preMarkedIndex = preMarkedAlreadySignedIndex
        return _uiState.value.statuses.withIndex().any { (index, status) ->
            status.isSuccess == true && index != preMarkedIndex
        }
    }

    fun applyEvent(event: ChaoxingSignEvent) {
        when (event) {
            is ChaoxingSignEvent.StatusLoading -> {
                updateStatusAt(event.statusIndex) { it.asLoading() }
            }

            is ChaoxingSignEvent.StatusLoadingCleared -> {
                updateStatusAt(event.statusIndex) { it.asLoadingCleared() }
            }

            is ChaoxingSignEvent.StatusSucceeded -> {
                if (!event.isLate) {
                    succeededIndicesInSession.add(event.statusIndex)
                    if (preMarkedAlreadySignedIndex == event.statusIndex) {
                        preMarkedAlreadySignedIndex = null
                    }
                }
                val hapticType = if (event.isLate) SignHapticType.REJECT else SignHapticType.CONFIRM
                val effect = SignUiEffect.Haptic(nextEffectId.getAndIncrement(), hapticType)
                _uiState.update { state ->
                    val updatedStatuses = state.statuses.updateIndex(event.statusIndex) { current ->
                        if (event.isLate) {
                            current.asSuccessForLate(event.isCaptchaResolvedByModel)
                        } else {
                            current.asSuccess(event.isCaptchaResolvedByModel)
                        }
                    }
                    state.copy(
                        statuses = updatedStatuses,
                        pendingEffects = state.pendingEffects + effect
                    )
                }
            }

            is ChaoxingSignEvent.StatusFailed -> {
                updateStatusAt(event.statusIndex) { current ->
                    current.asFailed(
                        throwable = event.throwable,
                        isMarkObsoleteSession = event.isSessionObsoleted
                    )
                }
            }

            is ChaoxingSignEvent.CurrentTargetChanged -> {
                _uiState.update { it.copy(currentTarget = event.target) }
            }

            is ChaoxingSignEvent.SnackbarMessage -> {
                val effect = SignUiEffect.SnackbarMessage(
                    id = nextEffectId.getAndIncrement(),
                    message = event.message,
                    haptic = event.haptic
                )
                _uiState.update { it.copy(pendingEffects = it.pendingEffects + effect) }
            }

            is ChaoxingSignEvent.ErrorReport -> {
                val effect = SignUiEffect.ErrorReport(
                    id = nextEffectId.getAndIncrement(),
                    throwable = event.throwable,
                    prefix = event.prefix
                )
                _uiState.update { it.copy(pendingEffects = it.pendingEffects + effect) }
            }

            is ChaoxingSignEvent.DeselectTarget,
            is ChaoxingSignEvent.FaceOutcome,
            is ChaoxingSignEvent.AllFinished -> Unit
        }
    }

    /**
     * 原子消费指定 [effectId] 对应的一次性副作用；若已消费或不存在则返回 null。
     */
    fun consumeEffect(effectId: Long): SignUiEffect? {
        var consumed: SignUiEffect? = null
        _uiState.update { state ->
            val target = state.pendingEffects.firstOrNull { it.id == effectId }
            if (target == null) {
                consumed = null
                state
            } else {
                consumed = target
                state.copy(pendingEffects = state.pendingEffects.filterNot { it.id == effectId })
            }
        }
        return consumed
    }

    private fun updateStatusAt(
        statusIndex: Int,
        transform: (ChaoxingSignStatus) -> ChaoxingSignStatus
    ) {
        _uiState.update { state ->
            if (statusIndex !in state.statuses.indices) {
                state
            } else {
                state.copy(statuses = state.statuses.updateIndex(statusIndex, transform))
            }
        }
    }

    private fun List<ChaoxingSignStatus>.updateIndex(
        index: Int,
        transform: (ChaoxingSignStatus) -> ChaoxingSignStatus
    ): List<ChaoxingSignStatus> {
        if (index !in indices) return this
        return toMutableList().apply {
            this[index] = transform(this[index])
        }
    }
}
