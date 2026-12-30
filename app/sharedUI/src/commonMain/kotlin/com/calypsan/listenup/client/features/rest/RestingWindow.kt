package com.calypsan.listenup.client.features.rest

import androidx.compose.runtime.Composable

/**
 * Makes the window of the dialog this is in one that can be seen through until something is drawn in it, and that comes
 * and goes without a movement of its own.
 *
 * @param staysOn Whether the system leaves the screen on, and its own screensaver off, for as long as nobody presses anything.
 */
@Composable
internal expect fun RestingWindow(staysOn: Boolean)
