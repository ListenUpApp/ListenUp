package com.calypsan.listenup.api.dto

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The offline-first outbox payload for a reading order's lifecycle (#962), riding the `reading_orders`
 * outbox channel keyed by the order's client-minted id. Unlike shelves, create is modelled here: the
 * client mints the id, so the server can replay a create idempotently.
 */
@Serializable
sealed interface ReadingOrderMutation {
    /**
     * Make the order, under the id the op is keyed by — maps to
     * [com.calypsan.listenup.api.ReadingOrderService.createReadingOrder].
     *
     * @property seriesId the series the order belongs to.
     * @property name its display name.
     */
    @Serializable
    @SerialName("ReadingOrderMutation.Create")
    data class Create(
        @SerialName("seriesId") val seriesId: String,
        @SerialName("name") val name: String,
    ) : ReadingOrderMutation

    /**
     * Rename it — maps to [com.calypsan.listenup.api.ReadingOrderService.renameReadingOrder].
     *
     * @property name the new display name.
     */
    @Serializable
    @SerialName("ReadingOrderMutation.Rename")
    data class Rename(
        @SerialName("name") val name: String,
    ) : ReadingOrderMutation

    /**
     * Delete it; its memberships and everyone's follows of it go too — maps to
     * [com.calypsan.listenup.api.ReadingOrderService.deleteReadingOrder].
     */
    @Serializable
    @SerialName("ReadingOrderMutation.Delete")
    data object Delete : ReadingOrderMutation
}

/**
 * The offline-first outbox payload for a reading order's entries (#962), riding the `reading_order_books`
 * channel. Add and remove are keyed by the entry id; reorder is keyed by the order id and coalesces, and
 * the server merges it tolerantly, so it may land either side of an add or remove.
 */
@Serializable
sealed interface ReadingOrderBookMutation {
    /**
     * Append [bookId] to [readingOrderId] as a new entry under the client-minted [entryId] — maps to
     * [com.calypsan.listenup.api.ReadingOrderService.addBookToReadingOrder]. Replaying it is Success.
     *
     * @property entryId the opaque entry id the client minted; the server stores the entry under it.
     * @property readingOrderId the order gaining the entry.
     * @property bookId the book.
     */
    @Serializable
    @SerialName("ReadingOrderBookMutation.Add")
    data class Add(
        @SerialName("entryId") val entryId: String,
        @SerialName("readingOrderId") val readingOrderId: String,
        @SerialName("bookId") val bookId: String,
    ) : ReadingOrderBookMutation

    /**
     * Take the entry [entryId] out of [readingOrderId] — maps to
     * [com.calypsan.listenup.api.ReadingOrderService.removeReadingOrderEntry]. Idempotent.
     *
     * @property entryId the entry to remove.
     * @property readingOrderId the order losing it.
     * @property replacedBy the entry ids of the parts that take the book's place, when it was split into them. The book
     *   goes only once the server has them all.
     */
    @Serializable
    @SerialName("ReadingOrderBookMutation.Remove")
    data class Remove(
        @SerialName("entryId") val entryId: String,
        @SerialName("readingOrderId") val readingOrderId: String,
        @SerialName("replacedBy") val replacedBy: List<String> = [],
    ) : ReadingOrderBookMutation

    /**
     * Set the order's whole sequence to [orderedEntryIds] — maps to
     * [com.calypsan.listenup.api.ReadingOrderService.reorderReadingOrder]. Last-write-wins, so the
     * outbox coalesces these.
     *
     * @property readingOrderId the order being rearranged.
     * @property orderedEntryIds the entries the device knew of, first to last. One it doesn't name stays right
     *   behind the entry it followed.
     */
    @Serializable
    @SerialName("ReadingOrderBookMutation.Reorder")
    data class Reorder(
        @SerialName("readingOrderId") val readingOrderId: String,
        @SerialName("orderedEntryIds") val orderedEntryIds: List<String>,
    ) : ReadingOrderBookMutation
}

/**
 * The offline-first outbox payload for the parts of books in a reading order (#1728), riding the `reading_order_parts`
 * channel, keyed by the entry id. Rearranging goes through [ReadingOrderBookMutation.Reorder], which names the entries
 * of both kinds.
 */
@Serializable
sealed interface ReadingOrderPartMutation {
    /** The part's entry id. */
    val entryId: String

    /** The order the part is in. */
    val readingOrderId: String

    /**
     * Append [part] — maps to [com.calypsan.listenup.api.ReadingOrderService.addReadingOrderPart]. Replaying it is Success.
     *
     * @property part the book, the name and the chapters.
     */
    @Serializable
    @SerialName("ReadingOrderPartMutation.Add")
    data class Add(
        @SerialName("entryId") override val entryId: String,
        @SerialName("readingOrderId") override val readingOrderId: String,
        @SerialName("part") val part: ReadingOrderPart,
    ) : ReadingOrderPartMutation

    /**
     * Give it another name or other chapters — maps to
     * [com.calypsan.listenup.api.ReadingOrderService.changeReadingOrderPart]. Last write wins.
     *
     * @property part the whole part as it becomes.
     */
    @Serializable
    @SerialName("ReadingOrderPartMutation.Change")
    data class Change(
        @SerialName("entryId") override val entryId: String,
        @SerialName("readingOrderId") override val readingOrderId: String,
        @SerialName("part") val part: ReadingOrderPart,
    ) : ReadingOrderPartMutation

    /** Take it out — maps to [com.calypsan.listenup.api.ReadingOrderService.removeReadingOrderEntry]. Idempotent. */
    @Serializable
    @SerialName("ReadingOrderPartMutation.Remove")
    data class Remove(
        @SerialName("entryId") override val entryId: String,
        @SerialName("readingOrderId") override val readingOrderId: String,
    ) : ReadingOrderPartMutation

    /** Put it back — maps to [com.calypsan.listenup.api.ReadingOrderService.restoreReadingOrderPart]. Idempotent. */
    @Serializable
    @SerialName("ReadingOrderPartMutation.Restore")
    data class Restore(
        @SerialName("entryId") override val entryId: String,
        @SerialName("readingOrderId") override val readingOrderId: String,
    ) : ReadingOrderPartMutation
}

/**
 * The offline-first outbox payload for the caller's mark on one part (#1728), riding the `reading_order_part_marks`
 * channel keyed by the mark's id — maps to [com.calypsan.listenup.api.ReadingOrderService.markReadingOrderPart]. It
 * carries the whole terminal state, so the queue coalesces a mark and its undo into one.
 *
 * @property entryId the part.
 * @property finishedAt when they marked it as finished, epoch ms, or null.
 * @property countsFrom only listening from here on counts, epoch ms, or null for all of it.
 */
@Serializable
@SerialName("ReadingOrderPartMarkMutation")
data class ReadingOrderPartMarkMutation(
    @SerialName("entryId") val entryId: String,
    @SerialName("finishedAt") val finishedAt: Long? = null,
    @SerialName("countsFrom") val countsFrom: Long? = null,
)

/**
 * The offline-first outbox payload for the caller's choice of order on one series (#962), riding the
 * `reading_order_follows` channel keyed by the follow id. Both variants carry the whole terminal state
 * for that series, under one op kind, so the queue coalesces them — the [BookRatingMutation] precedent.
 */
@Serializable
sealed interface ReadingOrderFollowMutation {
    /** The series this mutation is about. */
    val seriesId: String

    /**
     * Follow [kind] (with [readingOrderId] for ORDER) on [seriesId] — maps to
     * [com.calypsan.listenup.api.ReadingOrderService.chooseReadingOrder].
     *
     * @property kind which kind of order; defaults to SERIES so an unknown kind coerces safely.
     * @property readingOrderId the followed user-made order; set iff [kind] is ORDER.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("ReadingOrderFollowMutation.Choose")
    data class Choose(
        @SerialName("seriesId") override val seriesId: String,
        /** Always encoded, so an app built before this default existed still finds the key. */
        @SerialName("kind")
        @EncodeDefault(EncodeDefault.Mode.ALWAYS)
        val kind: ReadingOrderChoiceKind = ReadingOrderChoiceKind.SERIES,
        @SerialName("readingOrderId") val readingOrderId: String? = null,
    ) : ReadingOrderFollowMutation

    /**
     * Clear the choice on [seriesId], so it inherits again — maps to
     * [com.calypsan.listenup.api.ReadingOrderService.clearReadingOrderChoice].
     */
    @Serializable
    @SerialName("ReadingOrderFollowMutation.Clear")
    data class Clear(
        @SerialName("seriesId") override val seriesId: String,
    ) : ReadingOrderFollowMutation
}
