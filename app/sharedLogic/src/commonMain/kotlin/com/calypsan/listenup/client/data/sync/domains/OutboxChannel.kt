package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.error.AppError
import kotlinx.serialization.KSerializer

/**
 * A declared client→server write channel: the outbox identity (the queue's
 * `domainName`), the queued payload's wire format, and the [OpKind]s the domain
 * has declared. [OutboxChannels.all] is the one rulebook the sender map,
 * [com.calypsan.listenup.client.data.sync.OfflineEditor], and the queue's op
 * validation all derive from — no hand-coordinated string keys.
 *
 * @param idempotent whether re-firing an op on this channel after a provably-sent-but-unconfirmed
 *   drop ([com.calypsan.listenup.api.error.TransportError.OutcomeUnknown]) is safe — i.e. the server
 *   dedupes / last-write-wins, so a second send cannot double-apply. Idempotent → the outbox re-sends;
 *   non-idempotent → the op quarantines to the dead-letter queue for manual resolution.
 * @param waitsForCreate the entity whose still-queued create an op on this channel must not overtake. Null for
 *   a channel whose ops stand on their own, which is every channel keyed by something the server already has.
 * @param sentAfter for a kind of op, the kinds it must not overtake: it is held back while one of those, queued
 *   earlier for the same [waitsForCreate] entity, is still queued. For ops on different rows of one parent where
 *   the server's answer to the later depends on the earlier. The rows can be on several channels, as the whole books
 *   and the parts of one reading order are; those channels then wait for the same parent.
 * @param needsCreates the entities an op must never be sent without: see [NeededCreates]. Null for a channel with no
 *   such op.
 * @param alsoChanges for a kind of op, the names of other mirrored domains whose rows it changes on this device too,
 *   filed there under the op's own key. A refused op owes them a heal as well.
 * @param createNeverLanded true for an error with which the server refuses a create only after finding that it has
 *   no such entity. It settles what an earlier lost reply or server error left open: that attempt didn't land
 *   either. False unless the service checks in that order.
 */
internal data class OutboxChannel<T : Any>(
    val name: String,
    val serializer: KSerializer<T>,
    val ops: Set<OpKind>,
    val idempotent: Boolean,
    val waitsForCreate: CreateDependency<T>? = null,
    val sentAfter: Map<OpKind, Set<OpOn>> = emptyMap(),
    val needsCreates: NeededCreates<T>? = null,
    val alsoChanges: Map<OpKind, Set<String>> = emptyMap(),
    val createNeverLanded: (error: AppError) -> Boolean = { false },
) {
    /** The names of the channels whose ops must stay in one sequence with this one's: its own, and those it waits for. */
    val sequencedWith: Set<String> =
        setOfNotNull(name, waitsForCreate?.takeIf { it.onEveryOp }?.run { channel.name }) +
            sentAfter.values.flatten().map { it.channelName }

    /** The other domains an op of the kind [opWire] changes on this device: see [alsoChanges]. */
    fun alsoChanged(opWire: String): Set<String> =
        alsoChanges.entries
            .firstOrNull { it.key.wire == opWire }
            ?.value
            .orEmpty()

    /**
     * The id, on [CreateDependency.channel], of the entity whose create an op carrying [payload] waits for, or
     * null when it waits for none. An unreadable payload waits for none: the sender is what judges it, and a throw
     * here would stop every later op from draining too.
     */
    fun awaitedCreateId(payload: String): String? {
        val dependency = waitsForCreate ?: return null
        return decoded(payload)?.let { dependency.entityIdOf(it) }
    }

    /** The ids, on [NeededCreates.channelName], of the entities an op carrying [payload] must not be sent without. */
    fun neededCreateIds(payload: String): List<String> {
        val needed = needsCreates ?: return []
        return decoded(payload)?.let { needed.entityIdsOf(it) }.orEmpty()
    }

    private fun decoded(payload: String): T? =
        try {
            contractJson.decodeFromString(serializer, payload)
        } catch (_: IllegalArgumentException) {
            null
        }
}

/** The ops of kind [op] on the channel called [channelName]. By name, because two channels can wait for each other. */
internal data class OpOn(
    val channelName: String,
    val op: OpKind,
)

/**
 * Says that ops carrying a [T] belong to an entity that may itself still be waiting to be created on the server.
 *
 * The queue keeps order per entity only, so without this an op could be sent after its parent's create failed,
 * and be refused for naming something the server has never heard of.
 *
 * @property channel the channel the parent's [OpKind.Create] is queued on.
 * @property onEveryOp true when the op must not overtake anything queued earlier for the parent, not only its create.
 * @property entityIdOf the parent's outbox key, read from the op's payload; null when that op has no such parent.
 */
internal data class CreateDependency<in T : Any>(
    val channel: OutboxChannel<*>,
    val onEveryOp: Boolean = false,
    val entityIdOf: (mutation: T) -> String?,
)

/**
 * Says that an op takes something away that other entities, each with a create of its own, are to replace.
 *
 * It waits while any of those creates is queued. Unlike an op that merely waits for its parent
 * ([OutboxChannel.waitsForCreate]), it also stays back when a create failed and may have arrived: sending it would lose
 * what it takes away if the create had not. It is sent once Retry has delivered them all, and dropped when the user lets
 * go of one.
 *
 * @property channelName the channel their [OpKind.Create]s are queued on. By name, as in [OpOn].
 * @property entityIdsOf their outbox keys, read from the op's payload; empty when that op replaces nothing.
 */
internal data class NeededCreates<in T : Any>(
    val channelName: String,
    val entityIdsOf: (mutation: T) -> List<String>,
)
