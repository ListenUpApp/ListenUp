package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.presentation.auth.SignOut
import com.calypsan.listenup.client.presentation.auth.SignOutStep
import com.calypsan.listenup.client.design.signingOutOr
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.profiles_checking
import listenup.composeapp.generated.resources.common_sign_out_unsent_title
import listenup.composeapp.generated.resources.common_sign_out_unsent_text
import listenup.composeapp.generated.resources.common_sign_out_unsent_confirm
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.design.LocalDeviceProfiles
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
    signingOut: SignOut,
) = NoWayInScreen(
    title = stringResource(Res.string.tv_no_library),
    text = stringResource(Res.string.tv_no_library_text),
    onTryAgain = onTryAgain,
    signingOut = signingOut,
)

/** A television that couldn't find out whether its administrator has made a library, with none of it here to show. */
@Composable
internal fun LibraryCheckFailedScreen(
    onTryAgain: () -> Unit,
    signingOut: SignOut,
) = NoWayInScreen(
    title = stringResource(Res.string.startup_setup_check_failed_title),
    text = stringResource(Res.string.startup_setup_check_failed_message),
    onTryAgain = onTryAgain,
    signingOut = signingOut,
)

/** What a television shows instead of choosing folders, for as long as [readiness] hasn't found a library. */
@Composable
internal fun NoLibraryYet(
    readiness: LibraryReadiness,
    onTryAgain: () -> Unit,
    signingOut: SignOut,
) {
    Box(Modifier.keysWait(isWaiting = readiness is LibraryReadiness.Checking)) {
        // Asking again can fail as well.
        if (readiness is LibraryReadiness.CheckFailed) {
            LibraryCheckFailedScreen(onTryAgain = onTryAgain, signingOut = signingOut)
        } else {
            NoLibraryScreen(onTryAgain = onTryAgain, signingOut = signingOut)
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
    signingOut: SignOut,
    library: @Composable () -> Unit,
) {
    val isOpen = readiness is LibraryReadiness.Ready || readiness is LibraryReadiness.Populating
    var wasOpen by rememberSaveable { mutableStateOf(isOpen) }
    LaunchedEffect(readiness) {
        if (isOpen) wasOpen = true
        if (readiness is LibraryReadiness.CheckFailed) wasOpen = false
    }
    if (readiness is LibraryReadiness.CheckFailed) {
        LibraryCheckFailedScreen(onTryAgain = onTryAgain, signingOut = signingOut)
    } else if (isOpen || wasOpen) {
        Box(Modifier.keysWait(isWaiting = !isOpen)) { library() }
    }
}

/**
 * Why there is no library to show on a television: asking again comes first, and signing out is the way elsewhere. Back
 * leads to the others this television is shared with, where there are any.
 *
 * @param signingOut Signs them out of a television of their own. See [signingOutOr].
 */
@Composable
private fun NoWayInScreen(
    title: String,
    text: String,
    onTryAgain: () -> Unit,
    signingOut: SignOut,
) {
    val profiles = LocalDeviceProfiles.current
    val leaving = profiles.signingOutOr(alone = signingOut)
    val step by leaving.step.collectAsStateWithLifecycle()
    PlatformBackHandler(enabled = profiles?.isShared == true) { profiles?.run { switchProfile() } }
    if (step.isQuestion) {
        UnsentChangesQuestion(leaving, isBusy = step.isBusy)
        return
    }
    val isBusy = step == SignOutStep.Working
    RoomMessage(title = title, texts = [text]) {
        MainButton(stringResource(Res.string.common_try_again), onClick = onTryAgain)
        QuietButton(
            text = stringResource(if (isBusy) Res.string.profiles_checking else Res.string.common_sign_out),
            onClick = leaving::start,
            enabled = !isBusy,
        )
    }
}

/** Whether to lose what the server hasn't got. The answer that changes nothing comes first, and Back gives it too. */
@Composable
private fun UnsentChangesQuestion(
    signingOut: SignOut,
    isBusy: Boolean,
) {
    PlatformBackHandler(enabled = true, onBack = signingOut::cancel)
    RoomMessage(
        title = stringResource(Res.string.common_sign_out_unsent_title),
        texts = [stringResource(Res.string.common_sign_out_unsent_text)],
    ) {
        MainButton(stringResource(Res.string.common_cancel), onClick = signingOut::cancel)
        QuietButton(
            text =
                stringResource(
                    if (isBusy) Res.string.profiles_checking else Res.string.common_sign_out_unsent_confirm,
                ),
            onClick = signingOut::goAhead,
            enabled = !isBusy,
        )
    }
}
