package com.calypsan.listenup.konsist

import com.lemonappdev.konsist.api.Konsist
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import java.io.File

/**
 * Listening time is added up by `countedOnce` (`contract/.../domain/stats/ListeningTime.kt`), never by summing
 * `endedAt - startedAt` over spans.
 *
 * Home, the server's stored stats and the leaderboard's Year each summed raw spans, so an hour played on a phone and
 * a tablet together read as two on all of them while the sitting beside it said one. A span's own length is the first
 * step of that sum, so this rule flags the subtraction itself, in production Kotlin and in the server's `.sq` files.
 * The few places that need one span's length and add nothing up are in [ONE_SPAN_ALLOWLIST], with their reasons.
 */
class ListeningTimeComesFromCountedOnceRule :
    FunSpec({
        val root = File(Konsist.projectRootPath)

        test("no production file works out listening time from raw span ends and starts") {
            val files = productionSources(root)
            assertScopeNotEmpty(
                files,
                expectedMin = 1_000,
                why = "every production Kotlin file and the server's SQL: wherever listening could be added up",
            )
            assertScopeNotEmpty(
                files.filter { [path, _] -> path.endsWith(".sq") },
                expectedMin = 20,
                why = "the server's SQL, where two of the raw sums lived",
            )

            files
                .filterNot { [path, _] -> ONE_SPAN_ALLOWLIST.keys.any(path::endsWith) }
                .flatMap { [path, text] -> rawSpanLengthLines(text).map { line -> "$path:$line" } }
                .shouldBeEmpty()
        }

        test("every allowlisted file still exists, so the allowlist cannot outlive what it excuses") {
            val paths = productionSources(root).map { it.first }
            ONE_SPAN_ALLOWLIST.keys.filterNot { suffix -> paths.any { it.endsWith(suffix) } }.shouldBeEmpty()
        }
    })

/** Files that need the length of one span and never add several up, keyed by path suffix, valued by the reason. */
private val ONE_SPAN_ALLOWLIST: Map<String, String> =
    mapOf(
        "api/dto/activity/RealListen.kt" to "ListenSpan's own length",
        "server/api/ListeningEventBounds.kt" to "refuses a single span too long to be honest",
        "server/services/StatsRecorder.kt" to
            "the length of the one span its activity row records; readers join rows by sitting",
    )

private val RAW_SPAN_LENGTH = Regex("""\bended_?at(?:Ms)?\s*-\s*[\w.]*started_?at""", RegexOption.IGNORE_CASE)

private val COMMENT_START = Regex("""^\s*/?\*|//|--""")

/** 1-based line of every span length worked out in [text], ignoring Kotlin and SQL comments. */
internal fun rawSpanLengthLines(text: String): List<Int> =
    text
        .lines()
        .withIndex()
        .filter { [_, line] ->
            val code = COMMENT_START.find(line)?.let { line.substring(0, it.range.first) } ?: line
            RAW_SPAN_LENGTH.containsMatchIn(code)
        }.map { (index) -> index + 1 }

/** Every production Kotlin file and server `.sq` file under [root], as (repo-relative path, text). */
private fun productionSources(root: File): List<Pair<String, String>> {
    val kotlin =
        walkKotlinSources(root)
            .filterNot { source ->
                source.relativePath
                    .substringAfter("/src/")
                    .substringBefore('/')
                    .contains("test", ignoreCase = true)
            }.map { it.relativePath to it.text }
    val sql =
        File(root, "server/src/commonMain/sqldelight")
            .walkTopDown()
            .filter { it.isFile && it.extension == "sq" }
            .map { it.relativeTo(root).invariantSeparatorsPath to it.readText() }
            .toList()
    return kotlin + sql
}
