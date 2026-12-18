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
}
