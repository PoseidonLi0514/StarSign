/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DragAutoScrollTest {
    @Test
    fun centerStopsTheOnlyJobAndReversingCancelsPreviousDirection() {
        val job = Job()
        val requests = mutableListOf<Float>()
        var stopped = 0
        val drag = DragAutoScroll(CoroutineScope(job + Dispatchers.Unconfined), 10f) {
            requests += it
            try {
                awaitCancellation()
            } finally {
                stopped++
            }
        }
        try {
            drag.update(0f) {}
            assertEquals(emptyList<Float>(), requests)
            drag.bounds = Rect(0f, 0f, 100f, 100f)
            drag.update(1f) {}
            drag.update(2f) {}
            assertEquals(listOf(-16f), requests)
            drag.update(98f) {}
            assertEquals(listOf(-16f, 16f), requests)
            assertEquals(1, stopped)
            drag.update(50f) {}
            assertEquals(2, stopped)
            assertFalse(job.children.any())
            drag.update(99f) {}
            drag.stop()
            drag.stop()
            assertEquals(3, stopped)
            assertFalse(job.children.any())
        } finally {
            job.cancel()
        }
    }

    @Test
    fun reachedBoundaryDoesNotSendPhantomDeltas() {
        val job = Job()
        val deltas = mutableListOf<Float>()
        val drag = DragAutoScroll(CoroutineScope(job + Dispatchers.Unconfined), 10f) { 0f }
        drag.bounds = Rect(0f, 0f, 100f, 100f)
        drag.update(1f) { deltas += it }
        assertEquals(emptyList<Float>(), deltas)
        assertFalse(job.children.any())
        job.cancel()
    }
}
