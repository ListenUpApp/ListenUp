package com.calypsan.listenup.server.sync

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.server.api.BookAccessPolicy
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import kotlinx.coroutines.test.runTest

/**
 * A member's catch-up asks about each row it reads, never about the whole library. SQLite builds a
 * `LIST SUBQUERY` once per page, so a filter written as a list of visible ids costs pages × library size.
 */
class AccessFilterQueryPlanTest :
    FunSpec({
        for (domain in perRowAccessGatedSyncDomains) {
            test("a page of $domain neither lists the library nor scans a table") {
                withSqlDatabase {
                    val recorder = StatementRecorder(driver)
                    val repo = copy(driver = recorder).gatedRepositories().getValue(domain)
                    val filter = accessFilterFor(domain, "member", UserRole.MEMBER) { BookAccessPolicy(sql, driver) }
                    runTest {
                        val _ = repo.pullSince("member", 0L, 100, filter)
                    }

                    val plan = driver.explain(recorder.statements.single())
                    withClue(plan.joinToString(separator = "\n")) {
                        plan.shouldNotBeEmpty()
                        plan.filter { "LIST SUBQUERY" in it || it.startsWith("SCAN") }.shouldBeEmpty()
                    }
                }
            }
        }
    })

private data class RecordedStatement(
    val sql: String,
    val parameters: Int,
    val binders: (SqlPreparedStatement.() -> Unit)?,
)

/** Passes every query through to [delegate] and keeps it, so a test can explain the SQL production really ran. */
private class StatementRecorder(
    private val delegate: SqlDriver,
) : SqlDriver by delegate {
    val statements = mutableListOf<RecordedStatement>()

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        statements += RecordedStatement(sql, parameters, binders)
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }
}

/** The `detail` column of SQLite's plan for [statement], one entry per step. */
private fun SqlDriver.explain(statement: RecordedStatement): List<String> =
    executeQuery(
        identifier = null,
        sql = "EXPLAIN QUERY PLAN ${statement.sql}",
        mapper = { cursor ->
            val steps = mutableListOf<String>()
            while (cursor.next().value) steps += checkNotNull(cursor.getString(3))
            QueryResult.Value(steps.toList())
        },
        parameters = statement.parameters,
        binders = statement.binders,
    ).value
