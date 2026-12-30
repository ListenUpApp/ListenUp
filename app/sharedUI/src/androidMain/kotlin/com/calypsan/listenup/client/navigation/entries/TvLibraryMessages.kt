package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.design.signOutOr
import listenup.composeapp.generated.resources.startup_setup_check_failed_title
import listenup.composeapp.generated.resources.startup_setup_check_failed_message
import com.calypsan.listenup.client.presentation.startup.LibraryReadiness
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.Modifier
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.features.profiles.MainButton
import com.calypsan.listenup.client.features.profiles.QuietButton
import com.calypsan.listenup.client.features.profiles.RoomMessage
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_sign_out
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.tv_no_library
import listenup.composeapp.generated.resources.tv_no_library_text
import org.jetbrains.compose.resources.stringResource

/** A television whose administrator hasn't made a library yet. */
@Composable
internal fun NoLibraryScreen(
    onTryAgain: () -> Unit,
    onSignOut: () -> Unit,
) = NoWayInScreen(
    title = stringResource(Res.string.tv_no_library),
    text = stringResource(Res.string.tv_no_library_text),
    onTryAgain = onTryAgain,
    onSignOut = onSignOut,
)

/** A television that couldn't find out whether its administrator has made a library, with none of it here to show. */
@Composable
internal fun LibraryCheckFailedScreen(
    onTryAgain: () -> Unit,
    onSignOut: () -> Unit,
) = NoWayInScreen(
    title = stringResource(Res.string.startup_setup_check_failed_title),
    text = stringResource(Res.string.startup_setup_check_failed_message),
    onTryAgain = onTryAgain,
    onSignOut = onSignOut,
)

/** What a television shows instead of choosing folders, for as long as [readiness] hasn't found a library. */
@Composable
internal fun NoLibraryYet(
    readiness: LibraryReadiness,
    onTryAgain: () -> Unit,
    onSignOut: () -> Unit,
) {
    Box(Modifier.keysWait(isWaiting = readiness is LibraryReadiness.Checking)) {
        // Asking again can fail as well.
        if (readiness is LibraryReadiness.CheckFailed) {
            LibraryCheckFailedScreen(onTryAgain = onTryAgain, onSignOut = onSignOut)
        } else {
            NoLibraryScreen(onTryAgain = onTryAgain, onSignOut = onSignOut)
        }
    }
}

/** Takes the keys from a page that a loader covers while [isWaiting]: nobody sees what they would do. Back still leaves. */
private fun Modifier.keysWait(isWaiting: Boolean): Modifier = onPreviewKeyEvent { isWaiting && it.key != Key.Back }

/**
 * Keeps [library] back on a television until [readiness] says there is one, and says so in its place when that can't be
 * found out. Laid over it instead, the remote would go on working a page nobody can see.
 *
 * A library already in view stays while it is checked again, so that they come back to the book they were on, but its
 * keys do nothing until then. Back still leaves.
 */
@Composable
internal fun TvLibraryGate(
    readiness: LibraryReadiness,
    onTryAgain: () -> Unit,
    onSignOut: () -> Unit,
    library: @Composable () -> Unit,
) {
    val isOpen = readiness is LibraryReadiness.Ready || readiness is LibraryReadiness.Populating
    var wasOpen by rememberSaveable { mutableStateOf(isOpen) }
    LaunchedEffect(readiness) {
        if (isOpen) wasOpen = true
        if (readiness is LibraryReadiness.CheckFailed) wasOpen = false
    }
    if (readiness is LibraryReadiness.CheckFailed) {
        LibraryCheckFailedScreen(onTryAgain = onTryAgain, onSignOut = onSignOut)
    } else if (isOpen || wasOpen) {
        Box(Modifier.keysWait(isWaiting = !isOpen)) { library() }
    }
}

/**
 * Why there is no library to show on a television: asking again comes first, and signing out is the way elsewhere. Back
 * leads to the others this television is shared with, where there are any.
 */
@Composable
private fun NoWayInScreen(
    title: String,
    text: String,
    onTryAgain: () -> Unit,
    onSignOut: () -> Unit,
) {
    val profiles = LocalDeviceProfiles.current
    PlatformBackHandler(enabled = profiles?.isShared == true) { profiles?.switchProfile?.invoke() }
    RoomMessage(title = title, texts = [text]) {
        MainButton(stringResource(Res.string.common_try_again), onClick = onTryAgain)
        QuietButton(stringResource(Res.string.common_sign_out), onClick = profiles.signOutOr(alone = onSignOut))
    }
}
