package com.calypsan.listenup.client.design.components

import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * A [SliderState] that shows [value]: the caller owns the value, and the state is set to it on every composition.
 *
 * Material3 1.5 deprecated the value-based `Slider` in favour of `Slider(state, onValueChange, …)`. Its own bridge
 * between the two is exactly this sync, so a slider whose value lives in a ViewModel or a drag keeps the same
 * behaviour on the state-based API.
 */
@Composable
internal fun rememberSyncedSliderState(
    value: Float,
    steps: Int = 0,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
): SliderState {
    val state = remember(steps, valueRange) { SliderState(value = value, steps = steps, trackRange = valueRange) }
    state.value = value
    return state
}
