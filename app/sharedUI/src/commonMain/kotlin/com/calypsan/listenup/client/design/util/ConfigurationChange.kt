package com.calypsan.listenup.client.design.util

import androidx.compose.runtime.Composable

/**
 * Asks whether the screen is going away only to come straight back, as it does on a rotation. Work meant for a reader
 * leaving, such as saving what they typed, can then wait: the screen and its state return.
 */
@Composable
internal expect fun rememberIsChangingConfigurations(): () -> Boolean
