package com.calypsan.listenup.server.api

import app.cash.sqldelight.TransactionWithReturn
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import kotlinx.coroutines.runBlocking

/**
 * [db], with [landed] happening right after its [nth] transaction ends: another request whose write commits
 * while the one under test is between two of its own. A read and a write in one transaction leave it no gap.
 */
internal class LandsAfterTransaction(
    private val db: ListenUpDatabase,
    private val nth: Int,
    private val landed: suspend () -> Unit,
) : ListenUpDatabase by db {
    private var finished = 0

    /** Whether the test got as far as the moment it is about. */
    val hasLanded: Boolean get() = finished >= nth

    override fun <R> transactionWithResult(
        noEnclosing: Boolean,
        bodyWithReturn: TransactionWithReturn<R>.() -> R,
    ): R {
        val result = db.transactionWithResult(noEnclosing, bodyWithReturn)
        if (++finished == nth) runBlocking { landed() }
        return result
    }
}
