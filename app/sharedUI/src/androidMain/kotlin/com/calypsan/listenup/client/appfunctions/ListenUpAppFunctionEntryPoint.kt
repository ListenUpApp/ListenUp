package com.calypsan.listenup.client.appfunctions

import android.app.PendingIntent
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.core.BookId
import org.koin.android.ext.android.inject

/** What happened when an audiobook was asked to play. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AudiobookPlayback(
    /** The ID of the audiobook that was asked to play. */
    val bookId: String,
    /** Whether the audiobook is playing now. */
    val isPlaying: Boolean,
    /** Opens ListenUp and plays the audiobook there; present only when it is not playing yet. */
    val openListenUpToPlay: PendingIntent?,
)

/**
 * ListenUp's assistant functions. KSP generates `ListenUpAppFunctionService` from this class, the service the
 * system binds (`AndroidManifest.xml`), with the function ids and the assets XML it indexes.
 *
 * Every function is declared disabled: [AssistantAccess] turns them on only while the listener who switched "Let
 * assistants use ListenUp" on is the one signed in. The system binds the service after `ListenUp.onCreate`, so Koin
 * is ready.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "ListenUpAppFunctionService",
    appFunctionXmlFileName = "listenup_app_functions",
)
abstract class ListenUpAppFunctionEntryPoint : AppFunctionService() {
    private val playbackStarter: PlaybackStarter by inject()
    private val library: AssistantLibrary by inject()
    private val shelves: AssistantShelves by inject()

    /**
     * Searches the user's ListenUp audiobook library by title, author, narrator or series.
     *
     * @param query The words to look for, such as a title, an author's name or a series name.
     * @return Up to 10 matching audiobooks, best match first, with the user's progress in each. Empty when none match.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun searchAudiobooks(query: String): List<AudiobookMatch> = library.searchAudiobooks(query)

    /**
     * Lists the audiobooks the user has started and not finished, most recently played first.
     *
     * @param limit How many audiobooks to list, from 1 to 20. If null, lists up to 5.
     * @return The audiobooks in progress, with how far through each the user is and how long is left.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun getContinueListening(limit: Int? = null): List<AudiobookInProgress> = library.continueListening(limit)

    /**
     * Gets the user's listening streaks and how much they listened over the last seven days.
     *
     * @return The current and longest listening streaks in days, this week's listening time and top genres.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun getListeningStats(): ListeningStats = library.listeningStats()

    /**
     * Plays an audiobook from the user's ListenUp library, from where they left off.
     *
     * @param bookId The ID of the audiobook to play.
     * @return Whether the audiobook is playing, or an intent that opens ListenUp to play it.
     * @throws AppFunctionElementNotFoundException No audiobook in the library has this ID.
     * @throws AppFunctionInvalidArgumentException The audiobook is waiting in the inbox and can't be played yet.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun playAudiobook(bookId: String): AudiobookPlayback {
        if (bookId.isBlank()) throw AppFunctionInvalidArgumentException("An audiobook ID is needed to play it.")
        // The system lets playback start from the background only while this call is in flight, so the answer
        // waits for audio to move; a start refused or too slow opens ListenUp to play it there instead.
        return audiobookPlaybackAnswer(bookId, playbackStarter.playAndAwait(BookId(bookId))) {
            openListenUpToPlay(this, bookId)
        }
    }

    /**
     * Lists the user's own shelves: lists of audiobooks the user keeps, such as "Want to Read".
     *
     * @return The user's shelves, most recently changed first. Empty when the user has none.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun listMyShelves(): List<UserShelf> = shelves.myShelves()

    /**
     * Adds an audiobook to one of the user's own shelves. Adding an audiobook that is already on the shelf changes
     * nothing.
     *
     * @param bookId The ID of the audiobook to add.
     * @param shelfId The ID of one of the user's own shelves.
     * @return The shelf and audiobook, and whether the audiobook was already on the shelf.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun addToShelf(
        bookId: String,
        shelfId: String,
    ): ShelfAddition = shelves.addToShelf(bookId, shelfId)
}
