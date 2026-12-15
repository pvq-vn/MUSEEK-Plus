package com.museek.app.view

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Pure scroll state machine for a collapsible secondary header with a deliberate upward-scroll
 * reveal threshold ([revealThresholdPx]) so light reverse touches/scrolls never accidentally pop
 * the header back into view, while reaching the very top of the list always reveals cleanly.
 */
class CollapsibleHeaderScrollLogic(
    val revealThresholdPx: Float
) {
    var headerHeightPx: Float = 0f
    var offsetPx: Float = 0f
    var accumulatedRevealPx: Float = 0f
    var isRevealUnlocked: Boolean = false

    val collapsedFraction: Float
        get() = if (headerHeightPx > 0f) (-offsetPx / headerHeightPx).coerceIn(0f, 1f) else 0f

    fun reset() {
        offsetPx = 0f
        accumulatedRevealPx = 0f
        isRevealUnlocked = false
    }

    /**
     * Handles vertical pre-scroll delta:
     * - [deltaY] < 0f: finger swiping UP (scrolling down the list) -> collapse header smoothly.
     * - [deltaY] > 0f: finger swiping DOWN (scrolling up toward top) -> require [revealThresholdPx]
     *   of continuous upward scroll (or reaching [isAtTopOfList]) before smoothly revealing header.
     * Returns the consumed Y delta.
     */
    fun onPreScrollY(
        deltaY: Float,
        canCollapse: Boolean,
        isAtTopOfList: Boolean
    ): Float {
        val maxCollapse = headerHeightPx
        if (maxCollapse <= 0f || deltaY == 0f) return 0f

        if (deltaY < 0f) {
            accumulatedRevealPx = 0f
            isRevealUnlocked = false
            if (!canCollapse || offsetPx <= -maxCollapse) {
                return 0f
            }
            val old = offsetPx
            val next = (old + deltaY).coerceIn(-maxCollapse, 0f)
            offsetPx = next
            return next - old
        } else {
            if (offsetPx >= 0f) {
                accumulatedRevealPx = 0f
                isRevealUnlocked = false
                return 0f
            }

            if (isAtTopOfList) {
                isRevealUnlocked = true
            }

            val isFullyHidden = offsetPx <= -maxCollapse + 1f
            if (isFullyHidden && !isRevealUnlocked) {
                accumulatedRevealPx += deltaY
                if (accumulatedRevealPx < revealThresholdPx) {
                    return 0f
                }
                val overflow = accumulatedRevealPx - revealThresholdPx
                isRevealUnlocked = true
                accumulatedRevealPx = revealThresholdPx
                if (overflow <= 0f) return 0f
                val old = offsetPx
                val next = (old + overflow).coerceIn(-maxCollapse, 0f)
                offsetPx = next
                return next - old
            }

            val old = offsetPx
            val next = (old + deltaY).coerceIn(-maxCollapse, 0f)
            offsetPx = next
            if (next >= 0f) {
                accumulatedRevealPx = 0f
                isRevealUnlocked = false
            }
            return next - old
        }
    }

    fun computeSnapTarget(flingVelocityY: Float): Float? {
        val maxCollapse = headerHeightPx
        if (maxCollapse <= 0f || offsetPx >= 0f || offsetPx <= -maxCollapse) return null
        return when {
            flingVelocityY < -150f -> -maxCollapse
            flingVelocityY > 150f -> 0f
            offsetPx < -maxCollapse * 0.5f -> -maxCollapse
            else -> 0f
        }
    }
}

class CollapsibleHeaderController(
    private val logic: CollapsibleHeaderScrollLogic,
    private val animScope: CoroutineScope,
    private val listStateProvider: () -> LazyListState
) {
    var headerOffsetPx by mutableFloatStateOf(0f)
        private set

    var headerHeightPx by mutableIntStateOf(0)
        private set

    val collapsedFraction: Float
        get() = if (headerHeightPx > 0) (-headerOffsetPx / headerHeightPx.toFloat()).coerceIn(0f, 1f) else 0f

    private var snapJob: Job? = null

    fun updateMeasuredHeight(fullHeight: Int) {
        if (fullHeight > 0 && fullHeight != headerHeightPx) {
            headerHeightPx = fullHeight
            logic.headerHeightPx = fullHeight.toFloat()
            val clamped = logic.offsetPx.coerceIn(-fullHeight.toFloat(), 0f)
            logic.offsetPx = clamped
            headerOffsetPx = clamped
        }
    }

    fun reset() {
        snapJob?.cancel()
        logic.reset()
        headerOffsetPx = 0f
    }

    val nestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val deltaY = available.y
            if (deltaY == 0f || headerHeightPx <= 0) return Offset.Zero
            if (snapJob?.isActive == true) {
                snapJob?.cancel()
            }
            val listState = listStateProvider()
            val canCollapse = listState.canScrollForward ||
                listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > 0 ||
                logic.offsetPx < 0f
            val isAtTop = !listState.canScrollBackward ||
                (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0)

            val consumedY = logic.onPreScrollY(
                deltaY = deltaY,
                canCollapse = canCollapse,
                isAtTopOfList = isAtTop
            )
            headerOffsetPx = logic.offsetPx
            return if (consumedY == 0f) Offset.Zero else Offset(0f, consumedY)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // If the list just hit its very top (available.y > 0f unconsumed), unlock and glide header open seamlessly!
            if (available.y > 0f && headerHeightPx > 0 && logic.offsetPx < 0f) {
                val consumedY = logic.onPreScrollY(
                    deltaY = available.y,
                    canCollapse = false,
                    isAtTopOfList = true
                )
                headerOffsetPx = logic.offsetPx
                return if (consumedY == 0f) Offset.Zero else Offset(0f, consumedY)
            }
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            val target = logic.computeSnapTarget(consumed.y) ?: return Velocity.Zero
            snapJob?.cancel()
            val start = logic.offsetPx
            snapJob = animScope.launch {
                animate(
                    initialValue = start,
                    targetValue = target,
                    animationSpec = tween(durationMillis = 180)
                ) { value, _ ->
                    logic.offsetPx = value
                    headerOffsetPx = value
                }
                if (target >= 0f) {
                    logic.accumulatedRevealPx = 0f
                    logic.isRevealUnlocked = false
                }
            }
            return Velocity.Zero
        }
    }
}

val DEFAULT_HEADER_REVEAL_THRESHOLD_DP: Dp = 140.dp

@Composable
fun rememberCollapsibleHeaderController(
    listState: LazyListState,
    revealThreshold: Dp = DEFAULT_HEADER_REVEAL_THRESHOLD_DP
): CollapsibleHeaderController {
    val density = LocalDensity.current
    val thresholdPx = with(density) { revealThreshold.toPx() }
    val animScope = rememberCoroutineScope()
    val currentListState by rememberUpdatedState(listState)
    return remember(thresholdPx) {
        CollapsibleHeaderController(
            logic = CollapsibleHeaderScrollLogic(thresholdPx),
            animScope = animScope,
            listStateProvider = { currentListState }
        )
    }
}

@Composable
fun CollapsibleHeaderBox(
    controller: CollapsibleHeaderController,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                val fullH = placeable.height
                controller.updateMeasuredHeight(fullH)
                val clampedOffset = controller.headerOffsetPx.coerceIn(-fullH.toFloat(), 0f)
                val visibleHeight = (fullH + clampedOffset).roundToInt().coerceIn(0, fullH)
                layout(placeable.width, visibleHeight) {
                    placeable.placeRelative(0, clampedOffset.roundToInt())
                }
            }
    ) {
        content()
    }
}
