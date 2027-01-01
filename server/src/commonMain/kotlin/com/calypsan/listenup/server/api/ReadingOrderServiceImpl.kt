package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.flatMap
import com.calypsan.listenup.api.sync.ReadingOrderFollowSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.domain.readingorder.ReadingOrderName
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.OpenToAllMembers
import com.calypsan.listenup.server.auth.PermissionPolicy
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.auth.isAdmin
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.sync.EntryEdit
import com.calypsan.listenup.server.sync.FirehoseSuppressed
import com.calypsan.listenup.server.sync.OrderCreate
import com.calypsan.listenup.server.sync.ReadingOrderBookRepository
import com.calypsan.listenup.server.sync.ReadingOrderEntries
import com.calypsan.listenup.server.sync.ReadingOrderFollowRepository
import com.calypsan.listenup.server.sync.ReadingOrderPartMarkRepository
import com.calypsan.listenup.server.sync.ReadingOrderPartRepository
import com.calypsan.listenup.server.sync.ReadingOrderRepository
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import com.calypsan.listenup.server.auth.requirePermission

/**
 * [ReadingOrderService] (#962). Every mutation is idempotent on replay, because clients write through the
 * outbox. The caller is always the bound [principal] (the route's [copyWith]), never a request field.
 *
 * Who may do what:
 * - make an order: [Permission.MAKE_READING_ORDERS] (ROOT/ADMIN implicit);
 * - change one: ROOT/ADMIN, or its maker while the maker still holds the permission ([requireEditor]);
 * - learn how many follow one: whoever may change it, since only they are asked to confirm deleting it;
 * - follow one: anyone — a follow only changes the caller's own Home and Up next;
 * - mark a part: anyone who can see its book — a mark only says how far the caller is.
 *
 * An order whose series is not live (deleted, merged away or purged) is dormant: every write to it is
 * [ReadingOrderError.NotFound], and it applies again if its series comes back. No hook runs when a series
 * dies; a merge moves the source's orders instead (see `SeriesMergeReceipts`).
 */
internal class ReadingOrderServiceImpl(
    private val orders: ReadingOrderRepository,
    private val members: ReadingOrderBookRepository,
    private val parts: ReadingOrderPartRepository,
    private val marks: ReadingOrderPartMarkRepository,
    private val follows: ReadingOrderFollowRepository,
    private val seriesRepo: SeriesRepository,
    private val sqlDb: ListenUpDatabase,
    private val accessPolicy: BookAccessPolicy,
    private val permissionPolicy: PermissionPolicy,
    private val principal: PrincipalProvider,
    private val clock: Clock = Clock.System,
) : ReadingOrderService {
    private val entries =
        ReadingOrderEntries(db = sqlDb, orders = orders, books = members, parts = parts, marks = marks)

    private val membership = ReadingOrderMembership(entries = entries, parts = parts, accessPolicy = accessPolicy)

    /** A copy bound to the authenticated caller — called by the RPC route per request. */
    fun copyWith(principal: PrincipalProvider): ReadingOrderServiceImpl =
        ReadingOrderServiceImpl(
            orders = orders,
            members = members,
            parts = parts,
            marks = marks,
            follows = follows,
            seriesRepo = seriesRepo,
            sqlDb = sqlDb,
            accessPolicy = accessPolicy,
            permissionPolicy = permissionPolicy,
            principal = principal,
            clock = clock,
        )

    override suspend fun createReadingOrder(
        id: ReadingOrderId,
        seriesId: SeriesId,
        name: String,
    ): AppResult<Unit> {
        principal
            .requirePermission(
                permissionPolicy,
                Permission.MAKE_READING_ORDERS,
            )?.let { return AppResult.Failure(it) }
        val caller = principal.current() ?: return notFound(NO_PRINCIPAL)
        orders.findAny(id.value)?.let { existing -> return replayOfCreate(existing, caller) }
        if (!seriesIsLive(seriesId.value)) return notFound("series=${seriesId.value}")
        val valid = ReadingOrderName.validate(name) ?: return AppResult.Failure(ReadingOrderError.InvalidName())
        val now = clock.now().toEpochMilliseconds()
        val outcome =
            orders.create(
                ReadingOrderSyncPayload(
                    id = id.value,
                    seriesId = seriesId.value,
                    name = valid,
                    createdBy = caller.userId.value,
                    revision = 0,
                    updatedAt = now,
                    createdAt = now,
                    deletedAt = null,
                ),
            )
        return when (outcome) {
            is OrderCreate.Created -> AppResult.Success(Unit)
            is OrderCreate.IdTaken -> replayOfCreate(outcome.existing, caller)
            is OrderCreate.NameTaken -> AppResult.Failure(ReadingOrderError.NameAlreadyExists())
        }
    }

    /**
     * A create naming an id that already exists. The maker replaying their own live create is the outbox
     * retrying after a lost ack, so it succeeds unchanged. Their own deleted order is gone; anyone else's
     * id is not theirs to claim.
     */
    private fun replayOfCreate(
        existing: ReadingOrderSyncPayload,
        caller: UserPrincipal,
    ): AppResult<Unit> =
        when {
            existing.createdBy != caller.userId.value -> AppResult.Failure(ReadingOrderError.Forbidden())
            existing.deletedAt != null -> notFound("order=${existing.id} deleted")
            else -> AppResult.Success(Unit)
        }

    override suspend fun renameReadingOrder(
        id: ReadingOrderId,
        name: String,
    ): AppResult<Unit> {
        val order =
            when (val gate = requireEditor(id)) {
                is EditGate.Denied -> return gate.failure
                is EditGate.Allowed -> gate.order
            }
        val valid = ReadingOrderName.validate(name) ?: return AppResult.Failure(ReadingOrderError.InvalidName())
        val clash = orders.liveIdForName(order.seriesId, valid)
        if (clash != null && clash != order.id) return AppResult.Failure(ReadingOrderError.NameAlreadyExists())
        if (order.name == valid) return AppResult.Success(Unit)
        // Patches what is there now: the order may have been deleted, or moved to another series, since the gate.
        return orders.patchLive(id) { it.copy(name = valid) }.flatMap { patched ->
            if (patched == null) notFound("order=${id.value}") else AppResult.Success(Unit)
        }
    }

    override suspend fun deleteReadingOrder(id: ReadingOrderId): AppResult<Unit> {
        val order =
            when (val gate = requireEditor(id)) {
                is EditGate.Denied -> return gate.failure
                is EditGate.Allowed -> gate.order
            }
        val suppressed = currentCoroutineContext()[FirehoseSuppressed.Key] != null
        // One transaction: the order, its entries of both kinds and every user's follow of it go together, so no
        // device ever sees a follow pointing at a deleted order or members of an order that is gone.
        suspendTransaction(sqlDb) {
            entries.removeAll(order.id, EntryEdit(this, suppressed, capture = null))
            with(follows) { tombstoneFollowsOf(order.id, suppressed) }
            with(orders) { tombstoneOrder(ReadingOrderId(order.id), suppressed) }
        }
        return AppResult.Success(Unit)
    }

    override suspend fun addBookToReadingOrder(
        id: ReadingOrderId,
        bookId: BookId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> =
        when (val gate = requireEditor(id)) {
            is EditGate.Denied -> {
                gate.failure
            }

            is EditGate.Allowed -> {
                membership.add(
                    order = gate.order,
                    caller = gate.caller,
                    bookId = bookId,
                    entryId = entryId,
                )
            }
        }

    override suspend fun addReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> =
        when (val gate = requireEditor(id)) {
            is EditGate.Denied -> {
                gate.failure
            }

            is EditGate.Allowed -> {
                membership
                    .addPart(order = gate.order, caller = gate.caller, entryId = entryId, part = part)
            }
        }

    override suspend fun changeReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> =
        when (val gate = requireEditor(id)) {
            is EditGate.Denied -> {
                gate.failure
            }

            is EditGate.Allowed -> {
                membership
                    .changePart(order = gate.order, caller = gate.caller, entryId = entryId, part = part)
            }
        }

    override suspend fun restoreReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> =
        when (val gate = requireEditor(id)) {
            is EditGate.Denied -> gate.failure
            is EditGate.Allowed -> membership.restorePart(gate.order, gate.caller, entryId)
        }

    @OpenToAllMembers("A mark is the caller's own row; it only says how far they are in a part they can see.")
    override suspend fun markReadingOrderPart(
        entryId: ReadingOrderEntryId,
        finishedAt: Long?,
        countsFrom: Long?,
    ): AppResult<Unit> {
        val caller = principal.current() ?: return notFound(NO_PRINCIPAL)
        val part = parts.findAny(entryId)
        val isVisible =
            part != null &&
                orders.findLive(part.readingOrderId)?.let { seriesIsLive(it.seriesId) } == true &&
                accessPolicy.canAccess(caller.userId.value, caller.role, part.bookId)
        if (!isVisible) return notFound("entry=${entryId.value}")
        val now = clock.now().toEpochMilliseconds()
        val isStored =
            marks.mark(
                entryId = entryId.value,
                userId = caller.userId.value,
                finishedAt = finishedAt?.coerceAtMost(now),
                countsFrom = countsFrom?.coerceAtMost(now),
            )
        return if (isStored) AppResult.Success(Unit) else notFound("entry=${entryId.value}")
    }

    override suspend fun removeReadingOrderEntry(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> =
        when (val gate = requireEditor(id)) {
            is EditGate.Denied -> gate.failure
            is EditGate.Allowed -> membership.remove(gate.order, entryId)
        }

    override suspend fun reorderReadingOrder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> =
        when (val gate = requireEditor(id)) {
            is EditGate.Denied -> gate.failure
            is EditGate.Allowed -> membership.reorder(gate.order, orderedEntryIds)
        }

    @OpenToAllMembers("A follow is the caller's own row; it only changes their own Home and Up next.")
    override suspend fun chooseReadingOrder(
        seriesId: SeriesId,
        choice: ReadingOrderChoice,
    ): AppResult<Unit> {
        val caller = principal.current() ?: return notFound(NO_PRINCIPAL)
        if (!seriesIsLive(seriesId.value)) return notFound("series=${seriesId.value}")
        val orderId = choice.readingOrderIdOrNull()
        if (orderId != null) {
            val order = orders.findLive(orderId.value)
            val reachable = seriesRepo.liveTree().ancestorsOf(seriesId.value) + seriesId.value
            if (order == null || order.seriesId !in reachable) {
                return AppResult.Failure(ReadingOrderError.ChoiceUnavailable())
            }
        }
        val now = clock.now().toEpochMilliseconds()
        val followId = follows.followId(caller.userId.value, seriesId.value)
        val isStored =
            follows.choose(
                ReadingOrderFollowSyncPayload(
                    id = followId,
                    seriesId = seriesId.value,
                    choice = choice.kind,
                    readingOrderId = orderId?.value,
                    revision = 0,
                    updatedAt = now,
                    createdAt = now,
                    deletedAt = null,
                ),
                userId = caller.userId.value,
            )
        return if (isStored) AppResult.Success(Unit) else AppResult.Failure(ReadingOrderError.ChoiceUnavailable())
    }

    @OpenToAllMembers("A follow is the caller's own row; it only changes their own Home and Up next.")
    override suspend fun clearReadingOrderChoice(seriesId: SeriesId): AppResult<Unit> {
        val caller = principal.current() ?: return notFound(NO_PRINCIPAL)
        val followId = follows.followId(caller.userId.value, seriesId.value)
        // No live choice is already the state the caller asked for.
        if (follows.findLive(followId) == null) return AppResult.Success(Unit)
        return follows.softDelete(followId, userId = caller.userId.value)
    }

    override suspend fun followerCount(id: ReadingOrderId): AppResult<Int> =
        when (val gate = requireEditor(id)) {
            is EditGate.Denied -> {
                gate.failure
            }

            is EditGate.Allowed -> {
                AppResult.Success(follows.countFollowers(gate.order.id))
            }
        }

    /**
     * The live order [id], when the caller may change it: ROOT/ADMIN always; its maker only while they
     * still hold the permission (an admin turning it off keeps their orders, but freezes them), and without it
     * they hear that, not that the order is someone else's. An order that is gone, or whose series is not live, is
     * [ReadingOrderError.NotFound].
     */
    private suspend fun requireEditor(id: ReadingOrderId): EditGate {
        val caller = principal.current() ?: return EditGate.Denied(notFound(NO_PRINCIPAL))
        val order =
            orders.findLive(id.value)?.takeIf { seriesIsLive(it.seriesId) }
                ?: return EditGate.Denied(notFound("order=${id.value}"))
        if (caller.role.isAdmin()) return EditGate.Allowed(order, caller)
        if (order.createdBy != caller.userId.value) {
            return EditGate.Denied(AppResult.Failure(ReadingOrderError.Forbidden()))
        }
        principal
            .requirePermission(permissionPolicy, Permission.MAKE_READING_ORDERS)
            ?.let { return EditGate.Denied(AppResult.Failure(it)) }
        return EditGate.Allowed(order, caller)
    }

    private suspend fun seriesIsLive(seriesId: String): Boolean =
        seriesRepo.findById(seriesId)?.let { it.deletedAt == null } == true

    private fun notFound(debugInfo: String): AppResult.Failure =
        AppResult.Failure(ReadingOrderError.NotFound(debugInfo = debugInfo))

    /** The outcome of [requireEditor]. */
    private sealed interface EditGate {
        /** The caller may change [order]. */
        data class Allowed(
            val order: ReadingOrderSyncPayload,
            val caller: UserPrincipal,
        ) : EditGate

        /** The caller may not; [failure] says why. */
        data class Denied(
            val failure: AppResult.Failure,
        ) : EditGate
    }
}

/**
 * Constructs a [ReadingOrderService] backed by [ReadingOrderServiceImpl]. Public so `:app:sharedLogic`'s
 * in-process server harness can build one without the Koin graph; production wiring builds the impl directly.
 */
fun createReadingOrderService(
    orders: ReadingOrderRepository,
    members: ReadingOrderBookRepository,
    parts: ReadingOrderPartRepository,
    marks: ReadingOrderPartMarkRepository,
    follows: ReadingOrderFollowRepository,
    seriesRepo: SeriesRepository,
    sqlDb: ListenUpDatabase,
    accessPolicy: BookAccessPolicy,
    clock: Clock = Clock.System,
): ReadingOrderService =
    ReadingOrderServiceImpl(
        orders = orders,
        members = members,
        parts = parts,
        marks = marks,
        follows = follows,
        seriesRepo = seriesRepo,
        sqlDb = sqlDb,
        accessPolicy = accessPolicy,
        permissionPolicy = PermissionPolicy(sqlDb),
        principal = PrincipalProvider.None,
        clock = clock,
    )

/** Scopes a [ReadingOrderService] built by [createReadingOrderService] to [principal] for one request. */
fun readingOrderServiceScopedTo(
    service: ReadingOrderService,
    principal: PrincipalProvider,
): ReadingOrderService = (service as ReadingOrderServiceImpl).copyWith(principal)

/** debugInfo for a call that reached the service without a bound caller — a wiring bug. */
private const val NO_PRINCIPAL = "no principal"
