package com.calypsan.listenup.client.features.tv

import androidx.compose.ui.input.key.KeyEvent

/** Whether a key goes down once more because it is held, and not because it was pressed again. */
internal expect val KeyEvent.isRepeat: Boolean
