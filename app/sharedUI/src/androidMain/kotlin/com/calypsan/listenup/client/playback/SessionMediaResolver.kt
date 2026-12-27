package com.calypsan.listenup.client.playback

import android.os.Bundle
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.getOrElse
import com.calypsan.listenup.api.result.getOrNull
import com.calypsan.listenup.client.automotive.BrowseTree
import com.calypsan.listenup.client.automotive.BrowseTreeProvider
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.voice.MediaFocus
import com.calypsan.listenup.client.voice.PlaybackIntent
import com.calypsan.listenup.client.voice.VoiceHints
import com.calypsan.listenup.client.voice.VoiceIntentResolver
import com.calypsan.listenup.core.BookId
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

/** What a start with no screen of its own (the car, the Assistant, a headset, the resume card) resolved to. */
internal sealed interface StartResolution {
    /** [items] to play. [prepared] is the book they belong to, or null when the request named no book. */
    data class Ready(
        val items: List<MediaItem>,
        val prepared: PlaybackManager.PrepareResult?,
    ) : StartResolution

    /** Nothing to play, because of [reason]. */
    data class Refused(
        val reason: StartRefusal,
    ) : StartResolution
}

/** Why a start with no screen of its own can't happen. */
internal sealed interface StartRefusal {
    /** Resumption was asked for and no book is loaded: nothing went wrong, so there is nothing to tell the listener. */
    data object NothingLoaded : StartRefusal

    /** Several books fit what was asked for and the screen now shows them to choose from, which is answer enough. */
    data object ShownToChoose : StartRefusal

    /** A reason the listener is waiting to hear: they asked for a book and it isn't coming. */
    sealed interface Tellable : StartRefusal

    /** What the listener asked for names no book they can play. */
    data object NothingMatched : Tellable

    /** The book, or the listener's place in the library, couldn't be loaded: [error]. */
    data class Failed(
        val error: AppError,
    ) : Tellable
}

/**
 * Resolves browse/voice search queries, controller-requested [MediaItem]s, and system playback
 * resumption into playable [MediaItem] timelines for [ListenUpSessionCallback].
 *
 * @param showMatches Shows what fits a spoken request on the screen, and says whether it could. Nowhere to show them,
 *   the best guess plays.
 */
internal class SessionMediaResolver(
    private val playbackManager: PlaybackManager,
    private val browseTreeProvider: BrowseTreeProvider,
    private val voiceIntentResolver: VoiceIntentResolver,
    private val homeRepository: HomeRepository,
    private val loadedBookRepository: LoadedBookRepository,
    private val transport: PlaybackTransport,
    private val failedStartReasons: FailedStartReasons,
    private val showMatches: (words: String) -> Boolean = { false },
) {
    /** Resolves a search [query] + optional MediaStore [extras] into browse items. */
    suspend fun search(
        query: String,
        extras: Bundle?,
    ): List<MediaItem> {
        val hints = extractVoiceHints(extras)
        logger.debug { "Search hints: ${hints.logLine()}" }

        val intent = voiceIntentResolver.resolve(query, hints)
        logger.info { "Search resolved to: $intent" }

        return when (intent) {
            is PlaybackIntent.PlayBook -> {
                // Single match - return as playable item
                listOfNotNull(browseTreeProvider.getBookItem(intent.bookId))
            }

            is PlaybackIntent.Resume -> {
                // Resume - get the last played book
                val lastBook =
                    homeRepository
                        .getContinueListening(1)
                        .getOrNull()
                        ?.firstOrNull()
                if (lastBook != null) {
                    listOfNotNull(browseTreeProvider.getBookItem(lastBook.bookId))
                } else {
                    []
                }
            }

            is PlaybackIntent.PlaySeriesFrom -> {
                // Series navigation - return the target book
                listOfNotNull(browseTreeProvider.getBookItem(intent.startBookId))
            }

            is PlaybackIntent.Ambiguous -> {
                // Multiple matches - return all candidates
                intent.candidates.mapNotNull { match ->
                    browseTreeProvider.getBookItem(match.bookId)
                }
            }

            is PlaybackIntent.NotFound -> {
                logger.warn { "No search results for: $query" }
                []
            }
        }
    }

    /**
     * Resolves controller-requested [MediaItem]s (voice-search queries and/or book mediaIds) to the actual playable
     * [MediaItem]s Media3 needs. Shared by [ListenUpSessionCallback.onAddMediaItems] and
     * [ListenUpSessionCallback.onSetMediaItems].
     *
     * Refused, for the first item's reason, only when something was asked for and none of it resolved. An empty
     * request is a controller clearing the queue, and is ready as it is.
     */
    suspend fun resolveMediaItems(mediaItems: List<MediaItem>): StartResolution {
        val resolutions = mediaItems.map { resolveMediaItem(it) }
        val ready = resolutions.filterIsInstance<StartResolution.Ready>()
        val refused = resolutions.firstOrNull { it is StartResolution.Refused }
        if (ready.isEmpty() && refused != null) return refused

        return StartResolution.Ready(
            items = ready.flatMap { it.items },
            prepared = ready.mapNotNull { it.prepared }.lastOrNull(),
        )
    }

    private suspend fun resolveMediaItem(item: MediaItem): StartResolution {
        // Voice search arrives as a query on the item (Media3 pattern)
        val searchQuery = item.requestMetadata.searchQuery
        if (searchQuery != null) return resolveVoiceSearch(searchQuery, item.requestMetadata.extras)

        // Not a book ID: pass the item through as-is
        val bookId =
            BrowseTree.extractBookId(item.mediaId)
                ?: return StartResolution.Ready(items = [item], prepared = null)
        return resolveBook(BookId(bookId), "Browse selection")
    }

    /**
     * Resolves system playback resumption to this device's loaded book. With nothing loaded it is refused, so a book
     * the reader closed is not resurrected by the resumption card after a reboot.
     */
    suspend fun resolveResumption(): StartResolution {
        val bookId = loadedBookRepository.loadedBookId()
        if (bookId == null) {
            logger.info { "Nothing is loaded; refusing playback resumption" }
            return StartResolution.Refused(StartRefusal.NothingLoaded)
        }
        return resolveBook(bookId, "Resumption")
    }

    /** Resolves a voice search from Android Auto / Google Assistant to the one book it best names. */
    private suspend fun resolveVoiceSearch(
        searchQuery: String,
        extras: Bundle?,
    ): StartResolution {
        val hints = extractVoiceHints(extras)
        logger.debug { "Voice hints: ${hints.logLine()}" }

        val intent = voiceIntentResolver.resolve(searchQuery, hints)
        logger.info { "Voice search '$searchQuery' resolved to: $intent" }

        val bookId =
            when (intent) {
                is PlaybackIntent.PlayBook -> {
                    intent.bookId
                }

                is PlaybackIntent.Resume -> {
                    homeRepository
                        .getContinueListening(1)
                        .getOrElse { return StartResolution.Refused(StartRefusal.Failed(it)) }
                        .firstOrNull()
                        ?.bookId
                }

                is PlaybackIntent.PlaySeriesFrom -> {
                    intent.startBookId
                }

                is PlaybackIntent.Ambiguous -> {
                    if (showMatches(searchQuery)) return StartResolution.Refused(StartRefusal.ShownToChoose)
                    intent.bestGuess?.bookId
                }

                is PlaybackIntent.NotFound -> {
                    null
                }
            }

        if (bookId == null) {
            logger.warn { "No book to play for voice query: $searchQuery" }
            return StartResolution.Refused(StartRefusal.NothingMatched)
        }
        return resolveBook(BookId(bookId), "Voice playback")
    }

    /**
     * Prepares [bookId] for a start that has no on-screen surface to report to (Android Auto browse,
     * voice, media-button resumption), at the book's own saved speed. A book that can't be prepared is
     * refused for what stands in its way ([FailedStartReasons]), as the player says it, else for the
     * choke point's own typed refusal or failure.
     *
     * Another book still playing is paused first, as the in-app switch does before it prepares
     * (`ManagedPlayerEngine.beginLoad`). Preparing hands the manager the new book's timeline while
     * the old one still sounds, and its pause would otherwise arrive after the switch: filed under
     * the new book at the new book's place, with the old book's listening span closed there too and
     * everything since its last periodic save lost. Paused here, on the main thread, the local
     * player reports it at once, while everything still names the outgoing book; a cast receiver
     * that reports late is caught by the recorder, which closes the outgoing span at its own last
     * known position whatever book the pause names. If the new book then can't be prepared, the
     * outgoing one stays loaded and paused, a press of Play away.
     */
    private suspend fun resolveBook(
        bookId: BookId,
        startedBy: String,
    ): StartResolution {
        logger.info { "$startedBy: preparing ${bookId.value}" }
        silenceOutgoingBook(incoming = bookId)
        val prepared =
            playbackManager.prepareForPlayback(bookId, PlaybackStart.Resume).getOrElse { error ->
                logger.warn { "$startedBy not started for ${bookId.value}: ${error.code}" }
                return StartResolution.Refused(StartRefusal.Failed(failedStartReasons.reasonFor(bookId, error)))
            }
        transport.applyResumeSpeed(prepared.resumeSpeed)
        return StartResolution.Ready(items = buildBookMediaItems(prepared), prepared = prepared)
    }

    private fun silenceOutgoingBook(incoming: BookId) {
        val outgoing = playbackManager.currentBookId.value ?: return
        if (outgoing == incoming) return
        val player = transport.activeTransportPlayer() ?: return
        if (player.playWhenReady) player.pause()
    }

    private fun extractVoiceHints(extras: Bundle?): VoiceHints =
        VoiceHints(
            title = extras?.getString(MediaStore.EXTRA_MEDIA_TITLE),
            artist = extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST),
            album = extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM),
            focus = extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS)?.toMediaFocus(),
        )

    private fun buildBookMediaItems(prepareResult: PlaybackManager.PrepareResult): List<MediaItem> =
        prepareResult.timeline.files.map { file ->
            MediaItem
                .Builder()
                .setMediaId(file.audioFileId)
                .setUri(file.playbackUri)
                .setMediaMetadata(
                    MediaMetadata
                        .Builder()
                        .setTitle(prepareResult.bookTitle)
                        .setArtist(prepareResult.bookAuthor)
                        .setAlbumTitle(prepareResult.seriesName)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                        .build(),
                ).build()
        }
}

/** Convert Android's EXTRA_MEDIA_FOCUS string to our MediaFocus enum. */
private fun String.toMediaFocus(): MediaFocus? =
    when (this) {
        MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE -> MediaFocus.ARTIST
        MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE -> MediaFocus.ALBUM
        MediaStore.Audio.Media.ENTRY_CONTENT_TYPE -> MediaFocus.TITLE
        else -> MediaFocus.UNSPECIFIED
    }

/** The hints a voice search arrived with, for the debug log; an absent hint reads "none", not "null". */
private fun VoiceHints.logLine(): String =
    "title=${title ?: "none"}, artist=${artist ?: "none"}, focus=${focus ?: "none"}"
