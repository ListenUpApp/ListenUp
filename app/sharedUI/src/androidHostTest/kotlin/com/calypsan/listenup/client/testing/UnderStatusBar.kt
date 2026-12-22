package com.calypsan.listenup.client.testing

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat

/** Shows [content] in a window with a status bar of [height], which Robolectric's own windows don't have. */
@Composable
fun UnderStatusBar(
    height: Dp,
    content: @Composable () -> Unit,
) {
    val top = with(LocalDensity.current) { height.roundToPx() }
    val insets =
        WindowInsetsCompat
            .Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, top, 0, 0))
            .build()
    DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets), content)
}
