package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.features.shell.components.ConnectionHealthBanner
import com.calypsan.listenup.client.presentation.connection.ConnectionHealthUi

/**
 * A television's [page] with the connection banner above it, in room of its own: laid over the page it would hide
 * buttons that a remote still goes through. Up from the top of the page reaches it and Down leaves it. It never takes
 * the focus itself, and gives the page the focus when it goes.
 *
 * @param isCovered Whether something over the page has the whole screen, and the banner has no place there.
 */
@Composable
internal fun UnderTvBanner(
    state: ConnectionHealthUi,
    isCovered: Boolean,
    onSignIn: () -> Unit,
    onDismiss: () -> Unit,
    page: @Composable () -> Unit,
) {
    val isShown = state != ConnectionHealthUi.Hidden && !isCovered
    val pageFocus = remember { FocusRequester() }
    var isOnBanner by remember { mutableStateOf(false) }
    LaunchedEffect(isShown) { if (!isShown && isOnBanner) pageFocus.requestFocus() }

    Column(Modifier.fillMaxSize()) {
        if (isShown) {
            // The room of every page made for a television is dark, whatever theme was chosen on a phone.
            ListenUpTheme(darkTheme = true, dynamicColor = false) {
                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                    ConnectionHealthBanner(
                        state = state,
                        onSignIn = onSignIn,
                        onDismiss = onDismiss,
                        modifier =
                            Modifier
                                .padding(start = TvEdge, top = PageTop, end = TvEdge)
                                .onFocusChanged { if (it.hasFocus) isOnBanner = true },
                    )
                }
            }
        }
        Box(
            Modifier
                .weight(1f)
                .onFocusChanged { if (it.hasFocus) isOnBanner = false }
                .focusRequester(pageFocus)
                .focusGroup(),
        ) { page() }
    }
}
