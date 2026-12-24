/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.entity

import io.starsign.app.signer.ChaoxingSigner
import io.starsign.app.utilities.ChaoxingPredictableException

/**
 * 单个目标（本人或代签用户）的只读签到状态快照；展示渲染与触感反馈已迁至 UI 层。
 */
data class ChaoxingSignStatus(
    val isSuccess: Boolean? = null,
    val error: String = "",
    val isLoading: Boolean = false,
    val isObsoleteSession: Boolean = false,
    val isCaptchaResolvedByModel: Boolean = false,
    val errorException: Throwable? = null
) {
    val isBypassCheckingRequired: Boolean
        get() = errorException is ChaoxingSigner.SignActivityNoPermissionException ||
            errorException is ChaoxingSigner.PredictedAlreadySignedException

    fun asLoading(): ChaoxingSignStatus = copy(
        isSuccess = null,
        error = "",
        errorException = null,
        isLoading = true
    )

    fun asLoadingCleared(): ChaoxingSignStatus = copy(isLoading = false)

    fun asRetrying(): ChaoxingSignStatus = copy(
        isSuccess = null,
        errorException = null,
        error = "",
        isLoading = true
    )

    fun asSuccess(
        isCaptchaResolvedByModel: Boolean = this.isCaptchaResolvedByModel
    ): ChaoxingSignStatus = copy(
        isSuccess = true,
        error = "",
        errorException = null,
        isLoading = false,
        isObsoleteSession = false,
        isCaptchaResolvedByModel = isCaptchaResolvedByModel
    )

    fun asSuccessForLate(
        isCaptchaResolvedByModel: Boolean = this.isCaptchaResolvedByModel
    ): ChaoxingSignStatus = copy(
        isSuccess = null,
        isLoading = false,
        error = LATE_SIGN_MESSAGE,
        errorException = null,
        isObsoleteSession = false,
        isCaptchaResolvedByModel = isCaptchaResolvedByModel
    )

    fun asFailed(
        throwable: Throwable,
        isMarkObsoleteSession: Boolean = false
    ): ChaoxingSignStatus = copy(
        isSuccess = false,
        isLoading = false,
        isObsoleteSession = isObsoleteSession || isMarkObsoleteSession,
        errorException = throwable,
        error = resolveErrorMessage(throwable)
    )

    fun withObsoleteSessionCleared(): ChaoxingSignStatus = copy(isObsoleteSession = false)

    companion object {
        const val ALREADY_SIGNED_MESSAGE = "您已签到过了"
        const val LATE_SIGN_MESSAGE = "疑似迟到"

        fun resolveErrorMessage(throwable: Throwable): String = when (throwable) {
            is ChaoxingSigner.AlreadySignedException -> ALREADY_SIGNED_MESSAGE
            is ChaoxingPredictableException -> throwable.message ?: "签到失败"
            else -> throwable.message ?: "预期外错误签到失败"
        }
    }
}
