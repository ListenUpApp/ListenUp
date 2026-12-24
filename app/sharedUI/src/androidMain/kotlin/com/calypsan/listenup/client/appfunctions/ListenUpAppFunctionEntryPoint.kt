package com.calypsan.listenup.client.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.client.di.openProfileGraph

/**
 * ListenUp's assistant functions. KSP generates `ListenUpAppFunctionService` from this class, the service the
 * system binds (`AndroidManifest.xml`), with the function ids and the assets XML it indexes.
 *
 * Every function is declared disabled: [AssistantAccess] turns them on only while the listener who switched "Let
 * assistants use ListenUp" on is the one signed in, and every call asks [AssistantAccessGate] for that listener first,
 * in case the system's record of which are on is stale. The system binds the service after `ListenUp.onCreate`, so
 * Koin is ready, though nothing else may have run: the collaborators decide the sign-in and wait for the restored
 * player themselves ([com.calypsan.listenup.client.assistant.AssistantReadiness]), and a call that plays connects the
 * player for as long as it waits on the start
 * ([com.calypsan.listenup.client.assistant.AssistantPlayerConnection]). Each function only declares itself; the work
 * is in the collaborators [assistantFunctionsModule] binds, where it is tested.
 *
 * Each function's KDoc is what an assistant reads to choose and call it (the call order across functions is in
 * `res/xml/app_metadata.xml`): it says what the function does and answers, never how an assistant should behave.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "ListenUpAppFunctionService",
    appFunctionXmlFileName = "listenup_app_functions",
)
abstract class ListenUpAppFunctionEntryPoint : AppFunctionService() {
    // Asked for at each call: the system may keep this service bound while ListenUp moves to another profile.
    private val playback: AssistantPlayback get() = fromOpenProfile()
    private val library: AssistantLibrary get() = fromOpenProfile()
    private val shelves: AssistantShelves get() = fromOpenProfile()
    private val player: AssistantPlayerControls get() = fromOpenProfile()

    /**
     * Plays the user's current audiobook: the one loaded in ListenUp, else the one they played most recently. It goes
     * on from where they stopped; a finished audiobook starts again from the beginning.
     *
     * @return The audiobook that was resumed and whether it is playing, or an intent that opens ListenUp to play it.
     *   The audiobook's ID and title are null when the user has nothing to resume.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun resumeListening(): ListeningResumption =
        // As with playAudiobook, the answer waits for audio to move while the call holds the window to start it.
        playback.resumeListening { bookId -> openListenUpToPlay(this, bookId.value) }

    /**
     * Searches the user's ListenUp audiobook library by title, author, narrator or series.
     *
     * @param query The words to look for, such as a title, an author's name or a series name.
     * @return Up to 10 matching audiobooks, best match first, with the user's progress in each. Empty when none match.
     * @throws AppFunctionInvalidArgumentException The query is blank.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun searchAudiobooks(query: String): List<AudiobookMatch> = library.searchAudiobooks(query)

    /**
     * Lists the audiobooks the user has started and not finished, most recently played first.
     *
     * @param limit How many audiobooks to list, from 1 to 20. If null, lists up to 5.
     * @return The audiobooks in progress, with how far through each the user is and how long is left.
     * @throws AppFunctionInvalidArgumentException The limit is below 1 or above 20.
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
     * Plays an audiobook from the user's ListenUp library, from where they stopped; a finished audiobook starts again
     * from the beginning.
     *
     * @param bookId The ID of the audiobook to play.
     * @return Whether the audiobook is playing, or an intent that opens ListenUp to play it.
     * @throws AppFunctionElementNotFoundException No audiobook in the library has this ID.
     * @throws AppFunctionInvalidArgumentException The ID is blank, or the audiobook is waiting in the inbox and can't
     *   be played yet.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun playAudiobook(bookId: String): AudiobookPlayback =
        // The system lets playback start from the background only while this call is in flight, so the answer
        // waits for audio to move; a start refused or too slow opens ListenUp to play it there instead.
        playback.playAudiobook(bookId) { openListenUpToPlay(this, it) }

    /**
     * Lists the user's own shelves: lists of audiobooks the user keeps, such as "Want to Read".
     *
     * @return The user's shelves, most recently changed first. Empty when the user has none.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun listMyShelves(): List<UserShelf> = shelves.myShelves()

    /**
     * Adds an audiobook to one of the user's own shelves.
     * Adding an audiobook that is already on the shelf changes nothing.
     *
     * @param bookId The ID of the audiobook to add.
     * @param shelfId The ID of one of the user's own shelves.
     * @return The shelf and audiobook, and whether the audiobook was already on the shelf.
     * @throws AppFunctionElementNotFoundException The shelf is not one of the user's own, or no audiobook in the
     *   library has this ID.
     * @throws AppFunctionInvalidArgumentException An ID is blank, or the audiobook is waiting in the inbox and can't be
     *   shelved yet.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun addToShelf(
        bookId: String,
        shelfId: String,
    ): ShelfAddition = shelves.addToShelf(bookId, shelfId)

    /**
     * Sets a sleep timer that pauses the audiobook currently in ListenUp's player after some minutes or at the
     * chapter's end. After ListenUp restarts, that audiobook is the most recent one in progress. Fails when no
     * audiobook is loaded, and the chapter's end is refused for an audiobook with no chapters.
     *
     * @param minutes Minutes until playback pauses, from 1 to 720. Null when untilEndOfChapter is true.
     * @param untilEndOfChapter If true, playback pauses when the current chapter ends. Null or false when minutes is
     *   given.
     * @return The sleep timer as it was set, and the audiobook it was set for.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun setSleepTimer(
        minutes: Int? = null,
        untilEndOfChapter: Boolean? = null,
    ): SleepTimerSetting = player.setSleepTimer(minutes, untilEndOfChapter)

    /**
     * Sets how fast the audiobook currently in ListenUp's player plays, and keeps that speed for the audiobook. After
     * ListenUp restarts, that audiobook is the most recent one in progress. Fails when no audiobook is loaded, and
     * when the loaded one isn't playing yet: not played since ListenUp opened, still starting, or paused long enough
     * for the player to set it aside.
     *
     * @param speed The playback speed, from 0.5 to 3.0, where 1.0 is normal speed.
     * @return The audiobook and the speed it now plays at.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun setPlaybackSpeed(speed: Float): PlaybackSpeed = player.setPlaybackSpeed(speed)

    /**
     * Moves the audiobook currently in ListenUp's player to the start of one of its chapters. After ListenUp restarts,
     * that audiobook is the most recent one in progress. Fails when no audiobook is loaded, when the audiobook is
     * finished (moving it would play it again), when it has no chapters, and when it has no chapter with that number.
     *
     * @param chapterNumber The chapter's number, counting from 1 for the first chapter, up to the audiobook's chapter
     *   count.
     * @return The audiobook, the chapter playback moved to, and how many chapters the audiobook has.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true, isEnabled = false)
    suspend fun goToChapter(chapterNumber: Int): ChapterPosition = player.goToChapter(chapterNumber)
}

/** What answers a call, from the open profile. Between two profiles the assistant is told to try again. */
private inline fun <reified T : Any> fromOpenProfile(): T =
    openProfileGraph()?.get<T>()
        ?: throw AuthError.CredentialsUnavailable(debugInfo = "no profile is open").toAppFunctionException()
