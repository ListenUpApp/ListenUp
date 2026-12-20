package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.contractJson
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException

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
 */
internal data class OutboxChannel<T : Any>(
    val name: String,
    val serializer: KSerializer<T>,
    val ops: Set<OpKind>,
    val idempotent: Boolean,
    val waitsForCreate: CreateDependency<T>? = null,
) {
    /**
     * The id, on [CreateDependency.channel], of the entity whose create an op carrying [payload] waits for, or
     * null when it waits for none. An unreadable payload waits for none: the sender is what judges it.
     */
    fun awaitedCreateId(payload: String): String? {
        val dependency = waitsForCreate ?: return null
        val mutation =
            try {
                contractJson.decodeFromString(serializer, payload)
            } catch (_: SerializationException) {
                return null
            }
        return dependency.entityIdOf(mutation)
    }
}

/**
 * Says that ops carrying a [T] belong to an entity that may itself still be waiting to be created on the server.
 *
 * The queue keeps order per entity only, so without this an op could be sent after its parent's create failed,
 * and be refused for naming something the server has never heard of.
 *
 * @property channel the channel the parent's [OpKind.Create] is queued on.
 * @property entityIdOf the parent's outbox key, read from the op's payload; null when that op has no such parent.
 */
internal data class CreateDependency<in T : Any>(
    val channel: OutboxChannel<*>,
    val entityIdOf: (mutation: T) -> String?,
)
