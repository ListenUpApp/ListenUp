package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.nav.DAY_QUERY_KEY
import com.calypsan.listenup.web.nav.Route
import com.calypsan.listenup.web.nav.RouteChange
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.lastRouteChange
import com.calypsan.listenup.web.nav.rememberSession
import com.calypsan.listenup.web.nav.savedScrollFor
import kotlinx.coroutines.CoroutineScope

/** What outlives a visit to a history page: the toast its last jump left, and how each list was laid out. */
internal class HistoryMemory(
    scope: CoroutineScope,
    showToast: ShowActionToast,
    tell: (String) -> Unit,
) {
    val jumpToast = JumpToast(scope, showToast, tell)

    private val lists = HashMap<String?, HistoryListMemory>()

    /** The list of [bookId]'s listening, or of everything when null. */
    fun listFor(bookId: String?): HistoryListMemory = lists.getOrPut(bookId) { HistoryListMemory() }
}

/** The shell's one [HistoryMemory]. */
@Composable
internal fun rememberHistoryMemory(
    onActionToast: ShowActionToast,
    onToast: (String) -> Unit,
): HistoryMemory {
    val showToast by rememberUpdatedState(onActionToast)
    val tell by rememberUpdatedState(onToast)
    val scope = rememberCoroutineScope()
    val memory =
        remember { HistoryMemory(scope, { text, tone, action -> showToast(text, tone, action) }) { tell(it) } }
    // Toasts outlive the shell, which signing out takes down: nobody else gets to undo this reader's jump.
    DisposableEffect(memory) { onDispose { memory.jumpToast.withdraw() } }
    return memory
}

/** `/history` and `/book/{id}/history`, either of them at one day with `?day=2026-12-15`. */
@Composable
internal fun ListeningHistoryRoute(
    route: Route,
    router: Router,
    bookId: String?,
    openHistory: OpenListeningHistory,
    memory: HistoryMemory,
) {
    val day = route.query[DAY_QUERY_KEY]?.takeIf(::isDate)
    val session = rememberSession(bookId, day) { openHistory(bookId, day) }
    LaunchedEffect(session) { session.jumps.collect(memory.jumpToast::offerUndo) }
    // Asked once an arrival: later the answer is about wherever the reader went next.
    val isReturning =
        remember(route) { lastRouteChange() == RouteChange.POP && savedScrollFor(route) != null }
    HistoryPage(
        state = session.state.collectAsState().value,
        bookId = bookId,
        actions =
            HistoryActions(
                onOpenHome = { router.navigate(Routes.home) },
                onOpenLibrary = { router.navigate(Routes.library) },
                onOpenBook = { id -> router.navigate(Routes.Book.detail(id)) },
                onOpenBookHistory = { id -> router.navigate(Routes.Book.history(id)) },
                onRetry = session.onRetry,
                onOpenSitting = session.onOpenSitting,
                onCloseSitting = session.onCloseSitting,
                onPlayFrom = session.onPlayFrom,
            ),
        memory = memory.listFor(bookId),
        landsOnDay = !isReturning,
    )
}

/** A date the history can compare with its own. An address typed by hand can hold anything, and then opens at the top. */
private fun isDate(text: String): Boolean = ISO_DATE.matches(text)

private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")
