package com.calypsan.listenup.client.data.local.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

internal actual fun SQLiteDriver.guardedWhileClosing(): SQLiteDriver = GuardedSQLiteDriver(this)

/**
 * Lets a database be closed while it is in use. Room closes a connection without waiting for who is using it, and the
 * bundled driver then frees memory a call on another thread still reads, which ends the whole process.
 *
 * Here every call on a connection takes that connection's own lock, so closing waits for the one call under way, and
 * the driver answers each later call with a `SQLiteException`. Room gives a connection to one coroutine at a time, so
 * nobody else ever waits for the lock.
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
    override fun bindBlob(
        index: Int,
        value: ByteArray,
    ) = synchronized(lock) { statement.bindBlob(index, value) }

    override fun bindDouble(
        index: Int,
        value: Double,
    ) = synchronized(lock) { statement.bindDouble(index, value) }

    override fun bindLong(
        index: Int,
        value: Long,
    ) = synchronized(lock) { statement.bindLong(index, value) }

    override fun bindText(
        index: Int,
        value: String,
    ) = synchronized(lock) { statement.bindText(index, value) }

    override fun bindNull(index: Int) = synchronized(lock) { statement.bindNull(index) }

    override fun getBlob(index: Int): ByteArray = synchronized(lock) { statement.getBlob(index) }

    override fun getDouble(index: Int): Double = synchronized(lock) { statement.getDouble(index) }

    override fun getLong(index: Int): Long = synchronized(lock) { statement.getLong(index) }

    override fun getText(index: Int): String = synchronized(lock) { statement.getText(index) }

    override fun isNull(index: Int): Boolean = synchronized(lock) { statement.isNull(index) }

    override fun getColumnCount(): Int = synchronized(lock) { statement.getColumnCount() }

    override fun getColumnName(index: Int): String = synchronized(lock) { statement.getColumnName(index) }

    override fun getColumnType(index: Int): Int = synchronized(lock) { statement.getColumnType(index) }

    override fun step(): Boolean = synchronized(lock) { statement.step() }

    override fun reset() = synchronized(lock) { statement.reset() }

    override fun clearBindings() = synchronized(lock) { statement.clearBindings() }

    override fun close() =
        synchronized(lock) {
            statement.close()
            onClosed(this)
        }
}
