/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector

import androidx.compose.runtime.mutableStateListOf
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.replaceSelections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TagFilterTest {
    private val first = OtherUserTagType.newBuilder().setId(1).build()
    private val second = OtherUserTagType.newBuilder().setId(2).build()

    @Test
    fun membershipIsDerivedFromDisplayedOrderAndExcludesTheFirstSelfRow() {
        val a = listOf(1, 2, 1)
        val b = listOf(2)
        val original = tagFilters(listOf(first, second), listOf(a, b))
        assertEquals(setOf(1), original[0].members)
        assertTrue(original[0].isSelected(listOf(false, true, false), emptySet()))
        assertFalse(original[1].isSelected(listOf(false, true, false), emptySet()))

        val reordered = tagFilters(listOf(second, first), listOf(b, a))
        assertEquals(setOf(1, 2), reordered[0].members)
        assertEquals(setOf(2), reordered[1].members)
        assertTrue(reordered[1].isSelected(listOf(false, false, true), emptySet()))
        assertFalse(reordered[1].isSelected(listOf(true), emptySet()))
    }

    @Test
    fun emptyTagStateUsesItsIdNotItsPosition() {
        val (b, a) = tagFilters(listOf(second, first), emptyList())
        assertFalse(b.isSelected(listOf(true), setOf(1)))
        assertTrue(a.isSelected(listOf(true), setOf(1)))
    }

    @Test
    fun parentUpdatesDoNotChangePreviouslyPublishedSelections() {
        val parent = mutableStateListOf(true)
        val snapshot = parent.toList()
        parent.replaceSelections(listOf(false, true, false))
        assertEquals(listOf(true), snapshot)
        assertEquals(listOf(false, true, false), parent.toList())
    }
}
