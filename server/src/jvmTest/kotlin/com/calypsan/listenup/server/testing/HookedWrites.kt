package com.calypsan.listenup.server.testing

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase

/** [driver], calling [beforeWrite] with the text of every statement that writes, before it runs. */
internal class HookedWrites(
    private val driver: SqlDriver,
    private val beforeWrite: (String) -> Unit,
) : SqlDriver by driver {
    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        beforeWrite(sql)
        return driver.execute(identifier, sql, parameters, binders)
    }
}

/** The same database reached through [HookedWrites]. */
internal fun SqlTestDatabases.withHookedWrites(beforeWrite: (String) -> Unit): SqlTestDatabases =
    HookedWrites(driver, beforeWrite).let { SqlTestDatabases(sql = ListenUpDatabase(it), driver = it) }

/** True for the statement that repoints a moved book at its new folder. */
internal fun String.isBookPathUpdate(): Boolean = BOOK_PATH_UPDATE.containsMatchIn(this)

private val BOOK_PATH_UPDATE = Regex("""UPDATE books\s+SET root_rel_path""")
