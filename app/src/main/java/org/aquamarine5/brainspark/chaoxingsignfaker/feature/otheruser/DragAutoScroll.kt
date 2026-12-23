/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.calvin.reorderable.DragGestureDetector
import kotlin.time.TimeSource

@Composable
internal fun rememberDragAutoScroll(scroll: ScrollState): DragAutoScroll {
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    val controller = remember(scroll, scope, threshold) {
        DragAutoScroll(scope, threshold) { amount -> scroll.scrollBy(amount) }
    }
    DisposableEffect(controller) { onDispose(controller::stop) }
    return controller
}

/** 滚动量同时补偿给拖拽库，避免列表滚动后手柄偏离手指。 */
internal class DragAutoScroll(
    private val scope: CoroutineScope,
    private val threshold: Float,
    private val scrollBy: suspend (Float) -> Float
) {
    var bounds = Rect.Zero
    private var job: Job? = null
    private var direction = 0
    private var onScrolled: ((Float) -> Unit)? = null

    fun stop() {
        job?.cancel()
        job = null
        direction = 0
        onScrolled = null
    }

    fun update(pointerY: Float, onDelta: (Float) -> Unit) {
        val next = when {
            bounds.isEmpty -> 0
            pointerY < bounds.top + threshold -> -1
            pointerY > bounds.bottom - threshold -> 1
            else -> 0
        }
        if (next == 0) return stop()
        if (next == direction && job?.isActive == true) {
            onScrolled = onDelta
            return
        }
        stop()
        direction = next
        onScrolled = onDelta
        job = scope.launch {
            val started = TimeSource.Monotonic.markNow()
            while (true) {
                val fast = next < 0 && started.elapsedNow().inWholeMilliseconds >= 1_500
                val delta = scrollBy(next * if (fast) 32f else 16f)
                if (delta == 0f) break
                onScrolled?.invoke(delta)
                delay(16)
            }
        }
    }

    fun detector(handleY: () -> Float) = DragGestureDetector { start, end, cancel, drag ->
        var isDragging = false
        fun finish() {
            isDragging = false
            stop()
        }
        try {
            detectDragGestures(
                onDragStart = {
                    stop()
                    isDragging = true
                    start(it)
                },
                onDragEnd = { finish(); end() },
                onDragCancel = { finish(); cancel() },
                onDrag = { change, amount ->
                    drag(change, amount)
                    update(handleY() + change.position.y) { drag(change, Offset(0f, it)) }
                }
            )
        } finally {
            // 行在拖拽中移出组合时，指针协程可能先于手势取消回调结束。
            if (isDragging) stop()
        }
    }
}
