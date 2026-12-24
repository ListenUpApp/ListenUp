package com.calypsan.listenup.server.konsist.fixtures

import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction

/**
 * Deliberately violates [com.calypsan.listenup.server.konsist.TransactionsGoThroughSuspendTransactionRule]
 * in each way a direct transaction can be written. Exists ONLY for that rule's self-test, and is outside
 * the rule's own scan because it lives under `jvmTest`.
 */
internal class RogueTransactionFixture(
    private val sql: ListenUpDatabase,
) {
    fun withReceiver() {
        sql.transaction { rollback() }
    }

    fun ListenUpDatabase.countBooks(): Int =
        transactionWithResult { booksQueries.selectAllLiveIds().executeAsList().size }

    fun withTypeArgument(): Int = sql.transactionWithResult<Int> { 0 }

    fun withBrackets() {
        sql.transaction(noEnclosing = true) { rollback() }
    }

    // Neither the right way nor a comment's `sql.transaction { }` counts.
    suspend fun theRightWay(): Int = suspendTransaction(sql) { 0 }
}
