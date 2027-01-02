package com.calypsan.listenup.client.data.local.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException

internal actual fun SQLiteDriver.guardedWhileClosing(): SQLiteDriver = GuardedSQLiteDriver(this)

/**
 * Lets a database be closed while it is in use. Room closes a connection without waiting for who is using it, and the
 * bundled driver then frees memory a call on another thread still reads, which ends the whole process.
 *
 * Here every call on a connection takes that connection's own lock, so closing waits for the one call under way, and
 * the driver answers each later call with a `SQLiteException`. A caller that was cancelled hears of the close as just
 * that: nobody is left to handle an error, which would end the app. Room gives a connection to one coroutine at a time,
 * so nobody else ever waits for the lock.
 */
private class GuardedSQLiteDriver(
    private val driver: SQLiteDriver,
) : SQLiteDriver by driver {
    override fun open(fileName: String): SQLiteConnection = GuardedConnection(driver.open(fileName))
}

private class GuardedConnection(
    private val connection: SQLiteConnection,
) : SQLiteConnection {
    private val lock = SynchronizedObject()
    private val statements = mutableSetOf<GuardedStatement>()
    private var isClosed = false

    /**
     * False once closed, which rolled back whatever was open. Room asks as it takes the connection back: told anything
     * else it would never hand it on, and everyone in line for it would wait forever instead of hearing it is closed.
     */
    override fun inTransaction(): Boolean = synchronized(lock) { !isClosed && connection.inTransaction() }

    override fun prepare(sql: String): SQLiteStatement =
        synchronized(lock) {
            if (isClosed) endTheCancelled()
            GuardedStatement(connection.prepare(sql), lock, statements::remove).also { statements += it }
        }

    /**
     * Closes the statements first: SQLite keeps a connection, and its transaction, open for as long as one is left. All
     * of them are closed, and the connection, before a failure to close one is passed on.
     */
    override fun close() =
        synchronized(lock) {
            isClosed = true
            val closings: List<() -> Unit> = statements.map { it::close } + connection::close
            closings.map { close -> runCatching(close) }.forEach { it.getOrThrow() }
        }
}

private class GuardedStatement(
    private val statement: SQLiteStatement,
    private val lock: SynchronizedObject,
    private val onClosed: (GuardedStatement) -> Unit,
) : SQLiteStatement {
    // Of its own: Room closes the statements it keeps before it closes their connection.
    private var isClosed = false

    private inline fun <T> use(call: () -> T): T =
        synchronized(lock) {
            if (isClosed) endTheCancelled()
            call()
        }

    override fun bindBlob(
        index: Int,
        value: ByteArray,
    ) = use { statement.bindBlob(index, value) }

    override fun bindDouble(
        index: Int,
        value: Double,
    ) = use { statement.bindDouble(index, value) }

    override fun bindLong(
        index: Int,
        value: Long,
    ) = use { statement.bindLong(index, value) }

    override fun bindText(
        index: Int,
        value: String,
    ) = use { statement.bindText(index, value) }

    override fun bindNull(index: Int) = use { statement.bindNull(index) }

    override fun getBlob(index: Int): ByteArray = use { statement.getBlob(index) }

    override fun getDouble(index: Int): Double = use { statement.getDouble(index) }

    override fun getLong(index: Int): Long = use { statement.getLong(index) }

    override fun getText(index: Int): String = use { statement.getText(index) }

    override fun isNull(index: Int): Boolean = use { statement.isNull(index) }

    override fun getColumnCount(): Int = use { statement.getColumnCount() }

    override fun getColumnName(index: Int): String = use { statement.getColumnName(index) }

    override fun getColumnType(index: Int): Int = use { statement.getColumnType(index) }

    override fun step(): Boolean = use { statement.step() }

    override fun reset() = use { statement.reset() }

    override fun clearBindings() = use { statement.clearBindings() }

    override fun close() =
        synchronized(lock) {
            isClosed = true
            statement.close()
            onClosed(this)
        }
}

/** Ends the coroutine that calls something closed if it was cancelled, instead of the error everyone else gets. */
private fun endTheCancelled() {
    if (isCallerCancelled()) throw CancellationException("The database was closed")
}
