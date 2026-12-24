package com.calypsan.listenup.server.konsist

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * Server code opens a transaction with `suspendTransaction`, never with SQLDelight's own `transaction` or
 * `transactionWithResult`. Only `suspendTransaction` keeps the work off the caller's thread, tries again
 * when SQLite is busy, and reports a transaction whose COMMIT threw as over: without that report a
 * restore waits for it until it gives up.
 *
 * **What it sees.** It reads text, so it finds a call by its name and the lambda or bracket after it,
 * whatever the receiver, an implicit one included. A function of that name which has nothing to do with
 * the database would be reported too; there is none.
 */
class TransactionsGoThroughSuspendTransactionRule :
    FunSpec({
        test("only suspendTransaction opens a transaction") {
            val callsByFile =
                serverProductionScope()
                    .files
                    .associate { it.path.substringAfterLast("/") to directTransactions(it.text) }
                    .filterValues { it.isNotEmpty() }

            val offenders = callsByFile.filterKeys { it !in DIRECT_TRANSACTIONS }
            withClue("Open these with suspendTransaction: $offenders") { offenders.keys.shouldBeEmpty() }
            withClue("A listed file has gained a direct transaction, or no longer has one") {
                callsByFile.mapValues { it.value.size } shouldBe DIRECT_TRANSACTIONS.mapValues { 1 }
            }
        }
    }) {
    companion object {
        /** The files that may open one directly, once each, and why. */
        private val DIRECT_TRANSACTIONS =
            mapOf(
                "Transactions.kt" to "suspendTransaction itself",
                "SwappableSqlDriver.kt" to "rolls back a transaction that nobody has used, on the thread that began it",
                "BookRepository.kt" to
                    "writeSystemMembership only ever runs inside the open transaction of a book write, where this nests",
                "ReadingOrderPartRepository.kt" to
                    "matchAgain only ever runs inside the open transaction of a book write, where this nests",
            )

        private val DIRECT_TRANSACTION =
            Regex("""(?<!fun )(?:[\w.?]*\.)?\btransaction(WithResult)?\s*(<[^>{}()]*>\s*)?[({]""")

        /** Every call to `transaction` or `transactionWithResult` in [source], with its receiver, comments left out. */
        fun directTransactions(source: String): List<String> =
            DIRECT_TRANSACTION.findAll(blankComments(source)).map { it.value }.toList()
    }
}
