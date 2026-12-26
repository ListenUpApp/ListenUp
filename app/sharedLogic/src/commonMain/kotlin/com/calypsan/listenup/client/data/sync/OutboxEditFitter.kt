package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.BookMutation
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.ContributorMutation
import com.calypsan.listenup.api.dto.ContributorUpdate
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.dto.profile.UpdateProfileRequest
import com.calypsan.listenup.client.data.connection.ServerAbilities
import com.calypsan.listenup.client.data.connection.ConnectedServerAnswer
import com.calypsan.listenup.client.data.local.db.ContributorDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.PublicProfileDao
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.core.BookId
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerializationException
import kotlin.time.Instant

/** What becomes of a waiting edit when its turn to be sent comes. */
internal sealed interface FittedEdit {
    /** It goes as it was queued. */
    data object Whole : FittedEdit

    /** It can't go before the connected server has said what it supports. */
    data object NotYet : FittedEdit

    /**
     * Some of it would only look saved, because the connected server doesn't keep it.
     *
     * @property payload What is still worth sending, or null when nothing is: the edit is then dropped.
     * @property needsReread Whether this device has to read the entity from the server again to show what it really
     *   has. False when the fitter could put that back itself.
     */
    data class Reduced(
        val payload: String?,
        val needsReread: Boolean,
    ) : FittedEdit
}

/** Decides, right before a waiting edit is sent, how much of it the connected server can keep. */
internal fun interface OutboxEditFitter {
    /** Fits [op]. What it leaves out no longer shows on this device as if it were saved, now or after the re-read. */
    suspend fun fit(op: PendingOperation): FittedEdit
}

/** A server that supports nothing that needs asking about. */
private val BARE_SERVER = ServerAbilities(instanceId = "", version = "", features = emptySet())

/**
 * Leaves out of a waiting edit what the connected server doesn't support ([supportedBy]). Until that server has
 * answered on this connection, an edit it could be too old for waits, and every other goes at once: an answer from an
 * earlier connection may be from before the server was updated, or put back.
 *
 * The app doesn't make such edits. One can still be waiting: from before the app knew what servers support, or because
 * the server was put back to an older version since.
 *
 * A server that doesn't support framing has no frame for any photo, so the one shown here is cleared at once, without
 * asking it. The same goes for a picked start or finish day. Settings, chapters and who narrates a
 * book are read again.
 */
internal class ServerOutboxEditFitter(
    private val server: ConnectedServerAnswer,
    private val contributorDao: ContributorDao,
    private val publicProfileDao: PublicProfileDao,
    private val positionDao: PlaybackPositionDao,
    private val timeZone: () -> TimeZone = { TimeZoneContext.System.currentTimeZone() },
) : OutboxEditFitter {
    override suspend fun fit(op: PendingOperation): FittedEdit =
        try {
            val abilities = server.abilities()
            when {
                op.isKeptBy(BARE_SERVER) -> FittedEdit.Whole
                abilities == null -> FittedEdit.NotYet
                else -> fit(op, abilities)
            }
        } catch (_: SerializationException) {
            // Unreadable here is unreadable to the sender too, and the sender reports it.
            FittedEdit.Whole
        }

    /** Whether [server] keeps everything this edit carries. */
    private fun PendingOperation.isKeptBy(server: ServerAbilities): Boolean =
        when (domainName) {
            OutboxChannels.Preferences.name -> {
                OutboxChannels.Preferences.decode(this).let { it.supportedBy(server) == it }
            }

            OutboxChannels.Books.name -> {
                OutboxChannels.Books.decode(this).let { it.supportedBy(server) == it }
            }

            OutboxChannels.Contributors.name -> {
                val mutation = OutboxChannels.Contributors.decode(this)
                mutation !is ContributorMutation.Update || mutation.patch.supportedBy(server) == mutation.patch
            }

            OutboxChannels.Profile.name -> {
                OutboxChannels.Profile.decode(this).let { it.supportedBy(server) == it }
            }

            OutboxChannels.Positions.name -> {
                OutboxChannels.Positions.decode(this).let { it.supportedBy(server) == it }
            }

            else -> {
                true
            }
        }

    private suspend fun fit(
        op: PendingOperation,
        abilities: ServerAbilities,
    ): FittedEdit =
        when (op.domainName) {
            OutboxChannels.Preferences.name -> fitPreferences(op, abilities)
            OutboxChannels.Books.name -> fitBook(op, abilities)
            OutboxChannels.Contributors.name -> fitContributor(op, abilities)
            OutboxChannels.Profile.name -> fitProfile(op, abilities)
            OutboxChannels.Positions.name -> fitPosition(op, abilities)
            else -> FittedEdit.Whole
        }

    private fun fitPreferences(
        op: PendingOperation,
        abilities: ServerAbilities,
    ): FittedEdit {
        val patch = OutboxChannels.Preferences.decode(op)
        val kept = patch.supportedBy(abilities)
        if (kept == patch) return FittedEdit.Whole
        return OutboxChannels.Preferences.reduced(
            kept.takeUnless { it == UpdateUserPreferencesRequest() },
            needsReread = true,
        )
    }

    private fun fitBook(
        op: PendingOperation,
        abilities: ServerAbilities,
    ): FittedEdit {
        val mutation = OutboxChannels.Books.decode(op)
        val kept = mutation.supportedBy(abilities)
        if (kept == mutation) return FittedEdit.Whole
        return OutboxChannels.Books.reduced(kept.takeUnless { it == NOTHING_TO_UPDATE }, needsReread = true)
    }

    private suspend fun fitContributor(
        op: PendingOperation,
        abilities: ServerAbilities,
    ): FittedEdit {
        val mutation = OutboxChannels.Contributors.decode(op)
        if (mutation !is ContributorMutation.Update) return FittedEdit.Whole
        val kept = mutation.patch.supportedBy(abilities)
        if (kept == mutation.patch) return FittedEdit.Whole
        contributorDao.updateImageFrame(op.entityId, frame = null)
        return OutboxChannels.Contributors.reduced(
            kept.takeUnless { it == ContributorUpdate() }?.let(ContributorMutation::Update),
            needsReread = false,
        )
    }

    private suspend fun fitProfile(
        op: PendingOperation,
        abilities: ServerAbilities,
    ): FittedEdit {
        val patch = OutboxChannels.Profile.decode(op)
        val kept = patch.supportedBy(abilities)
        if (kept == patch) return FittedEdit.Whole
        publicProfileDao.updateAvatarFrame(op.entityId, frame = null)
        return OutboxChannels.Profile.reduced(
            kept.takeUnless { it == UpdateProfileRequest() },
            needsReread = false,
        )
    }

    /**
     * A finish still goes without its days: it is what the listener asked for, and the write carries their place in
     * the book too. The server then dates it by when it was marked, so that is the day this device shows as well.
     */
    private suspend fun fitPosition(
        op: PendingOperation,
        abilities: ServerAbilities,
    ): FittedEdit {
        val request = OutboxChannels.Positions.decode(op)
        val kept = request.supportedBy(abilities)
        if (kept == request) return FittedEdit.Whole
        val bookId = BookId(request.bookId)
        request.finishedAt
            ?.takeIf { kept.finishedAt == null && isPickedFinish(bookId, it) }
            ?.let { positionDao.replaceFinishedAt(bookId, picked = it, marked = request.lastPlayedAt) }
        request.startedAt
            ?.takeIf { kept.startedAt == null }
            ?.let { positionDao.clearStartedAt(bookId, picked = it) }
        return OutboxChannels.Positions.reduced(kept, needsReread = false)
    }

    /**
     * Whether [finishedAt] is a day picked in "Mark as finished" rather than the moment a book was finished. A picked
     * day is stored as its first moment, or as the start of the read when that is later the same day.
     */
    private suspend fun isPickedFinish(
        bookId: BookId,
        finishedAt: Long,
    ): Boolean {
        val zone = timeZone()
        val instant = Instant.fromEpochMilliseconds(finishedAt)
        return instant == instant.toLocalDateTime(zone).date.atStartOfDayIn(zone) ||
            finishedAt == positionDao.get(bookId)?.startedAt
    }
}

/** What is left of a patch that held nothing but fields the server can't keep. */
private val NOTHING_TO_UPDATE = BookMutation.Update(BookUpdate())

/** This change without what [server] can't keep. */
private fun BookMutation.supportedBy(server: ServerAbilities): BookMutation =
    when (this) {
        is BookMutation.SetChapters -> {
            BookMutation.SetChapters(chapters.supportedBy(server))
        }

        is BookMutation.Update -> {
            BookMutation.Update(patch.supportedBy(server))
        }

        is BookMutation.SetContributors,
        is BookMutation.SetSeries,
        is BookMutation.SetGenres,
        is BookMutation.SetTierLabels,
        is BookMutation.SetCollections,
        is BookMutation.DeleteCover,
        -> {
            this
        }
    }

private fun <T : Any> OutboxChannel<T>.decode(op: PendingOperation): T =
    contractJson.decodeFromString(serializer, op.payload)

private fun <T : Any> OutboxChannel<T>.reduced(
    kept: T?,
    needsReread: Boolean,
): FittedEdit.Reduced =
    FittedEdit.Reduced(
        payload = kept?.let { contractJson.encodeToString(serializer, it) },
        needsReread = needsReread,
    )
