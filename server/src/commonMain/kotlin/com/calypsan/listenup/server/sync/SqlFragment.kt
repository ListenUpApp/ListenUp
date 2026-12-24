package com.calypsan.listenup.server.sync

/**
 * A parameterised boolean SQL condition: the text, and the arguments its `?` placeholders consume, in order.
 *
 * [args] are **raw bind values** (`String`, `Long`, `Int`, …) with no column-type wrapper: the
 * SQLDelight [app.cash.sqldelight.db.SqlDriver] binds each by index, in list order.
 *
 * Carrying the [args] alongside the [sql] keeps the two from drifting — a fragment is always
 * passed to its executor as a unit, so the placeholder count and the argument list can never
 * disagree at a call site.
 *
 * An access filter is a fragment about one row: it names that row's columns through [GATED_ROW] and is true
 * when the caller may see it.
 */
data class SqlFragment(
    val sql: String,
    val args: List<Any?>,
)

/**
 * The alias [selectIdRevAccessFiltered] gives the row being decided on. An access filter reads that row's columns
 * only through this alias: `id`, `revision` and `deleted_at` also exist on the tables the filter looks into, and
 * an unqualified name there would silently mean the inner table's column.
 */
internal const val GATED_ROW = "candidate"
