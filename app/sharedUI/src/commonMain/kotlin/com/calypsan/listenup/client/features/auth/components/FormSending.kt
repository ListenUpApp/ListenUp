package com.calypsan.listenup.client.features.auth.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import com.calypsan.listenup.client.design.LocalDeviceContext

/** Where the focus goes when a form is sent, which takes it off the fields and so puts the keyboard away. */
@Stable
internal class FormSending(
    private val focusManager: FocusManager,
    private val isLeanback: Boolean,
) {
    /** For the button that sends the form, which keeps the focus while it does. */
    val button = FocusRequester()

    /** Leaves the fields: for the button where a remote moves the focus, since without one it is stranded. */
    fun leaveFields() {
        if (isLeanback) button.requestFocus() else focusManager.clearFocus()
    }
}

@Composable
internal fun rememberFormSending(): FormSending {
    val focusManager = LocalFocusManager.current
    val isLeanback = LocalDeviceContext.current.isLeanback
    return remember(focusManager, isLeanback) { FormSending(focusManager, isLeanback) }
}
