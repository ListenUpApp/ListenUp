package com.calypsan.listenup.client.features.tv

import androidx.compose.ui.input.key.KeyEvent

internal actual val KeyEvent.isRepeat: Boolean get() = nativeKeyEvent.repeatCount > 0
