package com.calypsan.listenup.server.konsist

import com.lemonappdev.konsist.api.Konsist
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly

/**
 * Proves [TransactionsGoThroughSuspendTransactionRule] sees every way to open a transaction directly, in
 * `konsist/fixtures/RogueTransactionFixture.kt`, which the rule's own scan of production code never reads.
 */
class TransactionsGoThroughSuspendTransactionRuleSelfTest :
    FunSpec({
        test("a direct transaction is seen with a receiver, without one, and with a type argument or brackets") {
            val fixture =
                Konsist
                    .scopeFromFile(
                        "server/src/jvmTest/kotlin/com/calypsan/listenup/server/konsist/fixtures/RogueTransactionFixture.kt",
                    ).files
                    .single()

            TransactionsGoThroughSuspendTransactionRule.directTransactions(fixture.text) shouldContainExactly
                [
                    "sql.transaction {",
                    "transactionWithResult {",
                    "sql.transactionWithResult<Int> {",
                    "sql.transaction(",
                ]
        }
    })
