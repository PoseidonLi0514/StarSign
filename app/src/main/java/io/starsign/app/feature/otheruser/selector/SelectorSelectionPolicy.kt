/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser.selector

import io.starsign.app.entity.ChaoxingSignStatus

/**
 * 选人列表与克隆模式状态归属的纯计算规则：
 * - 常规模式：下标 0（主账号）承载预检已签状态，默认勾选下标 0，「全选」包含下标 0；
 * - 克隆模式：被克隆账号所在行承载预检已签状态（不误标主账号），默认勾选被克隆账号，
 *   「全选」仅覆盖代签用户（下标 1..N）并排除主账号，主账号仍可手动单独勾选。
 */
internal object SelectorSelectionPolicy {
    fun resolveCloneRowIndex(
        sortedOtherPhoneNumbers: List<String>,
        isCloneSession: Boolean,
        clonePhoneNumber: String?
    ): Int? {
        if (!isCloneSession || clonePhoneNumber.isNullOrBlank()) return null
        val otherIndex = sortedOtherPhoneNumbers.indexOfFirst { it == clonePhoneNumber }
        return if (otherIndex >= 0) otherIndex + 1 else null
    }

    fun resolvePreMarkedSignedIndex(
        isCloneSession: Boolean,
        isCurrentAlreadySigned: Boolean,
        cloneRowIndex: Int?
    ): Int? {
        if (!isCurrentAlreadySigned) return null
        return if (isCloneSession) cloneRowIndex else 0
    }

    fun buildInitialSelections(
        otherUserCount: Int,
        isCloneSession: Boolean,
        isCurrentAlreadySigned: Boolean,
        cloneRowIndex: Int?
    ): List<Boolean> {
        val totalRows = 1 + otherUserCount.coerceAtLeast(0)
        val defaultSelectedIndex = when {
            isCurrentAlreadySigned -> null
            isCloneSession -> cloneRowIndex?.takeIf { it in 1 until totalRows }
            else -> 0
        }
        return List(totalRows) { index -> index == defaultSelectedIndex }
    }

    fun resolveSelectAllTargetIndices(
        totalRows: Int,
        isCloneSession: Boolean,
        isCurrentAlreadySigned: Boolean,
        preMarkedSignedIndex: Int?,
        signStatuses: List<ChaoxingSignStatus>
    ): List<Int> {
        if (totalRows <= 0) return emptyList()
        val startIndex = if (isCloneSession) 1 else 0
        val effectivePreMarked = if (isCurrentAlreadySigned) preMarkedSignedIndex else null
        return (startIndex until totalRows).filter { index ->
            index != effectivePreMarked && signStatuses.getOrNull(index)?.isSuccess != true
        }
    }

    fun isAllSelected(
        userSelections: List<Boolean>,
        selectAllTargetIndices: List<Int>
    ): Boolean = selectAllTargetIndices.isNotEmpty() &&
        selectAllTargetIndices.all { index -> userSelections.getOrNull(index) == true }
}
