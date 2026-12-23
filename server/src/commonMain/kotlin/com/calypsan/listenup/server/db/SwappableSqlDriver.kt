package com.calypsan.listenup.server.db

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.calypsan.listenup.server.db.sqldelight.setRunningTransaction
import com.calypsan.listenup.server.logging.loggerFor
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

private val logger = loggerFor<SwappableSqlDriver>()

/**
 * How long a stopping server waits for work already in the database. Together with the engine's own
 * stop it has to fit in the 10 seconds `docker stop` allows before it kills the process.
 */
private val SHUTDOWN_DRAIN_LIMIT = 3.seconds

private val DRAIN_POLL = 5.milliseconds

/** The database is closing, closed, or being replaced by a restore: the work was refused and nothing was written. */
class DatabaseClosedException : IllegalStateException("The database is closed for a restore or a shutdown.")

/**
 * A [SqlDriver] facade over a swappable underlying driver. Lets
 * [com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase] (and every repository that captured it)
 * bind once to a stable object while the live driver underneath is closed and rebuilt — the mechanism
 * the restore orchestrator uses to free every SQLite file handle before swapping the db file in place,
 * then reopen on the swapped-in file.
 *
 * The wrapper is also the gate in front of a close, because no wrapped driver may be closed under work
 * in progress: the native pool blocks forever on a transaction waiting for its connection and frees the
 * locks a running one still needs, and the JVM file driver lets a running one commit to the file a
 * restore has just replaced. A close first refuses new work with [DatabaseClosedException], a
 * transaction still waiting for a connection included, then waits for what is already running, and
 * closes the wrapped driver only once nothing is.
 */
class SwappableSqlDriver(
    initial: SqlDriver,
) : SqlDriver {
    private enum class Gate { OPEN, SWAPPING, SHUT }

    @Volatile
    private var delegate: SqlDriver = initial

    private val gate = atomic(Gate.OPEN)

    /** Statements being executed, transactions being begun, outermost transactions not yet ended, and a swap. */
    private val inFlight = atomic(0)

    /** True while a swap counts as in flight, so a shutdown does not end the process halfway through one. */
    private val swapHeld = atomic(false)

    /** True once [delegate] has been closed, until another is installed: the native one cannot be closed twice. */
    @Volatile
    private var delegateClosed = false

    /** True while work is accepted; false from the start of a close until a reinstall. */
    val isOpen: Boolean get() = gate.value == Gate.OPEN

    /**
     * Closes the live driver ahead of an [installUnderlying], waiting up to [limit] for running work.
     * Returns false, with the same driver open again, when that work outlasts [limit], and with it left to
     * [close] when the server is shutting down. After true, or a throw from the old driver's own close,
     * work stays refused until [installUnderlying]; a caller that cannot build a driver calls [abandonSwap].
     */
    fun closeUnderlying(limit: Duration): Boolean {
        gate.compareAndSet(expect = Gate.OPEN, update = Gate.SWAPPING)
        if (gate.value == Gate.SWAPPING && awaitIdle(limit)) {
            // Held before the gate is read again: a shutdown either waits for this swap or stops it here.
            swapHeld.value = true
            inFlight.incrementAndGet()
            if (gate.value == Gate.SWAPPING) {
                closeDelegate()
                return true
            }
            endSwap()
        }
        gate.compareAndSet(expect = Gate.SWAPPING, update = Gate.OPEN)
        return false
    }

    /** Installs a freshly-built driver as the live delegate (after a file swap). */
    fun installUnderlying(new: SqlDriver) {
        delegate = new
        delegateClosed = false
        gate.compareAndSet(expect = Gate.SWAPPING, update = Gate.OPEN)
        endSwap()
    }

    /** Ends a swap that has no driver to install, so a shutdown does not wait for it. Work stays refused. */
    fun abandonSwap() {
        endSwap()
    }

    private fun endSwap() {
        if (swapHeld.compareAndSet(expect = true, update = false)) inFlight.decrementAndGet()
    }

    private fun closeDelegate() {
        if (delegateClosed) return
        delegateClosed = true
        delegate.close()
    }

    /**
     * Terminal close (app/test teardown): returns within [SHUTDOWN_DRAIN_LIMIT]. A swap in progress is
     * waited for like any other work, and one that has not begun no longer will. Work that outlasts the limit
     * keeps its connection and the wrapped driver stays open under it, for the exiting process to
     * reclaim: SQLite discards whatever had not committed.
     */
    override fun close() {
        gate.value = Gate.SHUT
        if (awaitIdle(SHUTDOWN_DRAIN_LIMIT)) {
            closeDelegate()
        } else {
            logger.warn { "database left open at shutdown: work still running after $SHUTDOWN_DRAIN_LIMIT" }
        }
    }

    /**
     * Waits up to [limit] for a moment with nothing in flight. One such moment is enough: the gate is shut, so
     * only a caller about to be refused can raise the count again.
     */
    private fun awaitIdle(limit: Duration): Boolean {
        val deadline = TimeSource.Monotonic.markNow() + limit
        return runBlocking {
            while (inFlight.value > 0) {
                if (deadline.hasPassedNow()) return@runBlocking false
                delay(DRAIN_POLL)
            }
            true
        }
    }

    /**
     * Runs [block] counted as in flight. The gate is checked again once counted, so a close that has shut
     * it either sees this work or has already refused it. The check before counting keeps callers that go on
     * being refused out of the count, where enough of them would hold a close up until its limit.
     */
    private inline fun <R> admitted(block: () -> R): R {
        refuseIfClosing()
        inFlight.incrementAndGet()
        try {
            refuseIfClosing()
            return block()
        } finally {
            inFlight.decrementAndGet()
        }
    }

    /** A transaction that is running may go on issuing statements while a close waits for it. */
    private fun refuseIfClosing() {
        if (!isOpen && delegate.currentTransaction() == null) throw DatabaseClosedException()
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> =
        admitted {
            delegate.executeQuery(
                identifier = identifier,
                sql = sql,
                mapper = mapper,
                parameters = parameters,
                binders = binders,
            )
        }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> =
        admitted {
            delegate.execute(identifier = identifier, sql = sql, parameters = parameters, binders = binders)
        }

    override fun newTransaction(): QueryResult<Transacter.Transaction> =
        admitted {
            val nested = delegate.currentTransaction() != null
            val transaction = delegate.newTransaction().value
            if (!nested) {
                countUntilEnded(transaction)
                // The native driver can hold the call above for as long as another transaction runs.
                if (!isOpen) {
                    rollBack(transaction)
                    throw DatabaseClosedException()
                }
            }
            QueryResult.Value(transaction)
        }

    /**
     * Counts [transaction] as in flight until it ends. SQLDelight runs one of the two hooks once the
     * connection is back in its pool, except after a COMMIT that threw, when it runs neither: that one is
     * ended by `suspendTransaction`, through [setRunningTransaction].
     */
    private fun countUntilEnded(transaction: Transacter.Transaction) {
        inFlight.incrementAndGet()
        val running = RunningTransaction { inFlight.decrementAndGet() }
        transaction.afterCommit(running::end)
        transaction.afterRollback(running::end)
        setRunningTransaction(running)
    }

    /**
     * Rolls back a [transaction] nobody has used. Only a [Transacter] can end one, so a throwaway
     * transacter is handed this one as if it had just begun it.
     */
    private fun rollBack(transaction: Transacter.Transaction) {
        val begun =
            object : SqlDriver by delegate {
                override fun newTransaction() = QueryResult.Value(transaction)
            }
        object : TransacterImpl(begun) {}.transaction { rollback() }
    }

    override fun currentTransaction(): Transacter.Transaction? = delegate.currentTransaction()

    override fun addListener(
        vararg queryKeys: String,
        listener: Query.Listener,
    ) {
        delegate.addListener(queryKeys = queryKeys, listener = listener)
    }

    override fun removeListener(
        vararg queryKeys: String,
        listener: Query.Listener,
    ) {
        delegate.removeListener(queryKeys = queryKeys, listener = listener)
    }

    override fun notifyListeners(vararg queryKeys: String) {
        delegate.notifyListeners(queryKeys = queryKeys)
    }
}

/** An outermost transaction in progress on one thread. [end] reports it over, once. */
internal class RunningTransaction(
    private val onEnd: () -> Unit,
) {
    private var ended = false

    fun end() {
        if (ended) return
        ended = true
        onEnd()
    }
}
