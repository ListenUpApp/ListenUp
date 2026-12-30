package com.calypsan.listenup.web.features.readingorder

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.readingorder.PartStarterEvent
import com.calypsan.listenup.client.presentation.readingorder.PartStarterViewModel
import com.calypsan.listenup.web.features.listeninghistory.HistoryWords
import com.calypsan.listenup.web.features.nowplaying.UndoableJump
import com.calypsan.listenup.web.features.nowplaying.toldAs
import com.calypsan.listenup.web.nav.RouteSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import org.koin.core.Koin

/**
 * Plays the parts of books in reading orders. Opened with the shell, not a page: every part is known before one is
 * pressed, and a browser only starts audio inside the press.
 */
class PartStarterSession(
    /** Every start that left another place in its book, once each. */
    val jumps: Flow<UndoableJump>,
    /** Plays the part with this entry from where the listener left it. Call it straight from the press. */
    val onPlay: (entryId: String) -> Unit,
    /** Plays it from its beginning, wherever they left it. Call it straight from the press. */
    val onStartOver: (entryId: String) -> Unit,
    override val close: () -> Unit,
) : RouteSession

typealias OpenPartStarter = () -> PartStarterSession

/** The production source: one [PartStarterViewModel] in a store of its own, cleared on close. */
fun graphPartStarter(koin: Koin): OpenPartStarter =
    {
        val starter = koin.get<PartStarterViewModel>()
        val store = ViewModelStore().apply { put(PART_STARTER_STORE_KEY, starter) }
        PartStarterSession(
            jumps = starter.events.asJumps(),
            // Never asks first: the toast's Undo is the way back to the place the listener had.
            onPlay = { entryId -> starter.play(entryId, askFirst = false) },
            onStartOver = starter::startOver,
            close = store::clear,
        )
    }

/** The starts that left another place in their book, each told with its way back. */
internal fun Flow<PartStarterEvent>.asJumps(): Flow<UndoableJump> = mapNotNull(::jumpOf)

private fun jumpOf(event: PartStarterEvent): UndoableJump? =
    when (event) {
        is PartStarterEvent.Started -> {
            event.left?.let { left ->
                event.undo.toldAs("Playing ${event.name}. You were at ${HistoryWords.place(left)}")
            }
        }

        // Only an asking start announces this, and none here asks.
        is PartStarterEvent.WouldLosePlace -> {
            null
        }
    }

private const val PART_STARTER_STORE_KEY = "part-starter"
