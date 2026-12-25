/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.otheruser.selector

import io.starsign.app.entity.ChaoxingSignStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectorSelectionPolicyTest {
    @Test
    fun normalModeUnsignedDefaultsToSelfAndSelectAllIncludesSelf() {
        val cloneRow = SelectorSelectionPolicy.resolveCloneRowIndex(
            sortedOtherPhoneNumbers = listOf("13900000001", "13900000002"),
            isCloneSession = false,
            clonePhoneNumber = null
        )
        val preMarked = SelectorSelectionPolicy.resolvePreMarkedSignedIndex(
            isCloneSession = false,
            isCurrentAlreadySigned = false,
            cloneRowIndex = cloneRow
        )
        val initial = SelectorSelectionPolicy.buildInitialSelections(
            otherUserCount = 2,
            isCloneSession = false,
            isCurrentAlreadySigned = false,
            cloneRowIndex = cloneRow
        )
        val selectAllTargets = SelectorSelectionPolicy.resolveSelectAllTargetIndices(
            totalRows = 3,
            isCloneSession = false,
            isCurrentAlreadySigned = false,
            preMarkedSignedIndex = preMarked,
            signStatuses = List(3) { ChaoxingSignStatus() }
        )

        assertNull(cloneRow)
        assertNull(preMarked)
        assertEquals(listOf(true, false, false), initial)
        assertEquals(listOf(0, 1, 2), selectAllTargets)
        assertFalse(SelectorSelectionPolicy.isAllSelected(initial, selectAllTargets))
        assertTrue(SelectorSelectionPolicy.isAllSelected(listOf(true, true, true), selectAllTargets))
    }

    @Test
    fun normalModeAlreadySignedMarksSelfAndExcludesSelfFromSelectAll() {
        val preMarked = SelectorSelectionPolicy.resolvePreMarkedSignedIndex(
            isCloneSession = false,
            isCurrentAlreadySigned = true,
            cloneRowIndex = null
        )
        val initial = SelectorSelectionPolicy.buildInitialSelections(
            otherUserCount = 2,
            isCloneSession = false,
            isCurrentAlreadySigned = true,
            cloneRowIndex = null
        )
        val statuses = listOf(
            ChaoxingSignStatus(isSuccess = true),
            ChaoxingSignStatus(),
            ChaoxingSignStatus()
        )
        val selectAllTargets = SelectorSelectionPolicy.resolveSelectAllTargetIndices(
            totalRows = 3,
            isCloneSession = false,
            isCurrentAlreadySigned = true,
            preMarkedSignedIndex = preMarked,
            signStatuses = statuses
        )

        assertEquals(0, preMarked)
        assertEquals(listOf(false, false, false), initial)
        assertEquals(listOf(1, 2), selectAllTargets)
        assertTrue(SelectorSelectionPolicy.isAllSelected(listOf(false, true, true), selectAllTargets))
    }

    @Test
    fun cloneModeUnsignedDefaultsToClonedUserAndExcludesSelfFromSelectAll() {
        val cloneRow = SelectorSelectionPolicy.resolveCloneRowIndex(
            sortedOtherPhoneNumbers = listOf("13900000001", "13900000002", "13900000003"),
            isCloneSession = true,
            clonePhoneNumber = "13900000001"
        )
        val preMarked = SelectorSelectionPolicy.resolvePreMarkedSignedIndex(
            isCloneSession = true,
            isCurrentAlreadySigned = false,
            cloneRowIndex = cloneRow
        )
        val initial = SelectorSelectionPolicy.buildInitialSelections(
            otherUserCount = 3,
            isCloneSession = true,
            isCurrentAlreadySigned = false,
            cloneRowIndex = cloneRow
        )
        val selectAllTargets = SelectorSelectionPolicy.resolveSelectAllTargetIndices(
            totalRows = 4,
            isCloneSession = true,
            isCurrentAlreadySigned = false,
            preMarkedSignedIndex = preMarked,
            signStatuses = List(4) { ChaoxingSignStatus() }
        )

        assertEquals(1, cloneRow)
        assertNull(preMarked)
        assertEquals(listOf(false, true, false, false), initial)
        assertEquals(listOf(1, 2, 3), selectAllTargets)
        assertFalse(SelectorSelectionPolicy.isAllSelected(initial, selectAllTargets))
        assertTrue(
            SelectorSelectionPolicy.isAllSelected(listOf(false, true, true, true), selectAllTargets)
        )
    }

    @Test
    fun cloneModeAlreadySignedMarksClonedRowNotSelfAndExcludesBothFromSelectAll() {
        val cloneRow = SelectorSelectionPolicy.resolveCloneRowIndex(
            sortedOtherPhoneNumbers = listOf("13900000001", "13900000002", "13900000003"),
            isCloneSession = true,
            clonePhoneNumber = "13900000001"
        )
        val preMarked = SelectorSelectionPolicy.resolvePreMarkedSignedIndex(
            isCloneSession = true,
            isCurrentAlreadySigned = true,
            cloneRowIndex = cloneRow
        )
        val initial = SelectorSelectionPolicy.buildInitialSelections(
            otherUserCount = 3,
            isCloneSession = true,
            isCurrentAlreadySigned = true,
            cloneRowIndex = cloneRow
        )
        val statuses = listOf(
            ChaoxingSignStatus(),
            ChaoxingSignStatus(isSuccess = true),
            ChaoxingSignStatus(),
            ChaoxingSignStatus()
        )
        val selectAllTargets = SelectorSelectionPolicy.resolveSelectAllTargetIndices(
            totalRows = 4,
            isCloneSession = true,
            isCurrentAlreadySigned = true,
            preMarkedSignedIndex = preMarked,
            signStatuses = statuses
        )

        assertEquals(1, preMarked)
        assertEquals(listOf(false, false, false, false), initial)
        assertEquals(listOf(2, 3), selectAllTargets)
        assertTrue(
            SelectorSelectionPolicy.isAllSelected(listOf(false, false, true, true), selectAllTargets)
        )
    }

    @Test
    fun cloneModeWhenOnlyClonedUserAlreadySignedDoesNotReportAllSelected() {
        val selectAllTargets = SelectorSelectionPolicy.resolveSelectAllTargetIndices(
            totalRows = 2,
            isCloneSession = true,
            isCurrentAlreadySigned = true,
            preMarkedSignedIndex = 1,
            signStatuses = listOf(ChaoxingSignStatus(), ChaoxingSignStatus(isSuccess = true))
        )

        assertEquals(emptyList<Int>(), selectAllTargets)
        assertFalse(SelectorSelectionPolicy.isAllSelected(listOf(false, false), selectAllTargets))
    }

    @Test
    fun cloneModeMissingClonedUserNeverPreMarksSelf() {
        val cloneRow = SelectorSelectionPolicy.resolveCloneRowIndex(
            sortedOtherPhoneNumbers = listOf("13900000002"),
            isCloneSession = true,
            clonePhoneNumber = "13900000001"
        )
        val preMarked = SelectorSelectionPolicy.resolvePreMarkedSignedIndex(
            isCloneSession = true,
            isCurrentAlreadySigned = true,
            cloneRowIndex = cloneRow
        )
        val initial = SelectorSelectionPolicy.buildInitialSelections(
            otherUserCount = 1,
            isCloneSession = true,
            isCurrentAlreadySigned = false,
            cloneRowIndex = cloneRow
        )

        assertNull(cloneRow)
        assertNull(preMarked)
        assertEquals(listOf(false, false), initial)
    }
}
