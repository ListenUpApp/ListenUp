package com.calypsan.listenup.client.features.shell.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.surfacedLogLine
import com.calypsan.listenup.client.design.components.ErrorSnackbarVisuals
import com.calypsan.listenup.client.design.components.LocalOpenOverlays
import com.calypsan.listenup.client.presentation.error.localizedString
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.first
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_retry
import org.jetbrains.compose.resources.getString
import org.koin.compose.koinInject
import com.calypsan.listenup.api.error.BookError
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.calypsan.listenup.client.design.util.rememberIsChangingConfigurations
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.calypsan.listenup.api.error.SyncError
import com.calypsan.listenup.client.design.components.OpenOverlays
import com.calypsan.listenup.client.design.components.OverlayErrors
import androidx.compose.runtime.withFrameNanos

private val logger = KotlinLogging.logger {}

/**
 * Collects errors from [ErrorBus] and displays them as snackbars.
 *
 * Drop this into any screen that has a [SnackbarHostState] — but the
 * primary usage is in [AppShell] for global error display.
 *
 * The Retry action is shown ONLY when the caller both supplies [onRetry] and confirms via
 * [canRetry] that it can actually act on this specific error. An error's [AppError.isRetryable]
 * flag alone is not enough: it means "a retry middleware *could* re-fire the call," not "this
 * snackbar has a handler wired." Showing a Retry button that does nothing is a dishonest
 * affordance, so the button appears only when a real handler exists.
 *
 * @param snackbarHostState The snackbar host to show messages on
 * @param onRetry Invoked when the user taps Retry on an error [canRetry] accepted
 * @param canRetry Predicate naming which errors the caller can actually retry; defaults to none
 */
@Composable
fun GlobalErrorSnackbar(
    snackbarHostState: SnackbarHostState,
    onRetry: ((AppError) -> Unit)? = null,
    canRetry: (AppError) -> Boolean = { false },
    errorBus: ErrorBus = koinInject(),
) {
    val pending = viewModel { PendingErrors() }
    val isRotating = rememberIsChangingConfigurations()
    val overlays = LocalOpenOverlays.current
    DisposableEffect(pending, errorBus, overlays) {
        pending.listenTo(errorBus, overlays)
        onDispose { if (!isRotating()) pending.stopListening() }
    }
    val currentOnRetry by rememberUpdatedState(onRetry)
    val currentCanRetry by rememberUpdatedState(canRetry)
    LaunchedEffect(pending, overlays) {
        while (true) {
            val reported = pending.awaitReported()
            // A sheet opened or closed by the tap that failed is up or gone only from the next frame.
            repeat(2) { withFrameNanos {} }
            val inOverlay = reported.error?.let(overlays::errorsFor)
            pending.settled(reported, inOverlay)
        }
    }
    LaunchedEffect(pending, overlays) {
        while (true) {
            val [error, message] = pending.awaitNext()
            // Drawn beneath any sheet or dialog, it would be gone before it could be seen: it waits for them to close.
            // One opened since says only its own errors, so this is never its to say.
            snapshotFlow { overlays.isAnyOpen }.first { !it }

            val retry = currentOnRetry?.takeIf { error != null && currentCanRetry(error) }
            val result =
                snackbarHostState.showSnackbar(
                    ErrorSnackbarVisuals(
                        message = message,
                        actionLabel = retry?.let { getString(Res.string.common_retry) },
                        duration = if (retry != null) SnackbarDuration.Long else SnackbarDuration.Short,
                    ),
                )
            pending.shown()

            if (result == SnackbarResult.ActionPerformed) error?.let { retry?.invoke(it) }
        }
    }
}

/** The words the reader will see, and the error they are for; null for words a sheet or dialog handed back. */
private data class PendingError(
    val error: AppError?,
    val message: String,
)

/** Past this many the oldest still waiting goes, since the newest is about what the reader just did. */
private const val MAX_PENDING = 4

/**
 * The errors the reader has yet to see, oldest first. It outlives the activity, as turning the device recreates it: an
 * error waiting for a sheet to close, on screen at the time, or reported in between is still shown afterwards.
 *
 * Each is first only [reported], until it is clear which sheets and dialogs are up. An open one that says errors itself
 * takes it then; if none does it is [waiting] for the snackbar.
 */
private class PendingErrors : ViewModel() {
    private val reported = MutableStateFlow<List<PendingError>>([])
    private val waiting = MutableStateFlow<List<PendingError>>([])
    private var listening: Job? = null

    fun listenTo(
        errorBus: ErrorBus,
        overlays: OpenOverlays,
    ) {
        if (listening?.isActive == true) return
        listening =
            viewModelScope.launch {
                launch { overlays.unread.collect { waiting.add(PendingError(error = null, message = it)) } }
                errorBus.errors.collect { error ->
                    // WARN, debugInfo included: DEBUG never reaches the on-device log a user shares, and the
                    // per-instance detail is the only part of the line that says why.
                    logger.warn { error.surfacedLogLine() }
                    if (!error.isShownByItsScreen) reported.add(PendingError(error, error.snackbarMessage()))
                }
            }
    }

    /** The first in line may be on screen, and [shown] takes it off, so it is never the one to go. */
    private fun MutableStateFlow<List<PendingError>>.add(next: PendingError) =
        update { pending ->
            when {
                pending.any { it.message == next.message } -> pending
                pending.size < MAX_PENDING -> pending + next
                else -> pending.take(1) + pending.drop(2) + next
            }
        }

    /** The app's messages are gone for good, as signing out takes them: nothing left over greets the next reader. */
    fun stopListening() {
        listening?.cancel()
        listening = null
        reported.value = []
        waiting.value = []
    }

    /** The oldest error whose place isn't settled. It stays first in line until [settled]. */
    suspend fun awaitReported(): PendingError = reported.first { it.isNotEmpty() }.first()

    /** [next] is said in the sheet or dialog that has [inOverlay], or waits for the snackbar where there is none. */
    fun settled(
        next: PendingError,
        inOverlay: OverlayErrors?,
    ) {
        if (inOverlay != null) inOverlay.show(next.message) else waiting.add(next)
        reported.update { it.drop(1) }
    }

    /** The oldest error waiting. It stays first in line until [shown]. */
    suspend fun awaitNext(): PendingError = waiting.first { it.isNotEmpty() }.first()

    fun shown() = waiting.update { it.drop(1) }
}

/** Errors the screen that caused them explains itself, naming what is in the way: Book Detail's delete dialog. */
private val AppError.isShownByItsScreen: Boolean get() = this is BookError.FolderNotExclusive

/**
 * The open sheet or dialog that says [error] itself, if any. The live connection dropping is no answer to what a sheet
 * asked, and the app offers to reconnect, so that one is never a sheet's to say.
 */
private fun OpenOverlays.errorsFor(error: AppError): OverlayErrors? =
    errors.takeUnless { error is SyncError.RealtimeDisconnected }

/**
 * The user-facing snackbar text for [this] error. For [AuthError.RateLimited] it surfaces the
 * server's `retryAfterSeconds` (otherwise unused despite its contract KDoc) so the user knows how
 * long to wait; every other error uses its localized string.
 */
internal suspend fun AppError.snackbarMessage(): String =
    if (this is AuthError.RateLimited) {
        rateLimitedSnackbarMessage(retryAfterSeconds)
    } else {
        localizedString()
    }

/** Pure, testable rate-limit message carrying the concrete wait time. */
internal fun rateLimitedSnackbarMessage(retryAfterSeconds: Int): String =
    "Too many attempts. Try again in ${retryAfterSeconds}s."
