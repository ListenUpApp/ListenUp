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
 * step of that sum, so this rule flags the subtraction itself, in production Kotlin and in the server's `.sq` files,
 * and a sum of `ListenSpan.listenedMs`, which is that subtraction under a name.
 * The few places that need one span's length and add nothing up are in [ONE_SPAN_ALLOWLIST], one each, with their reasons.
 *
 * It matches text, so it sees the names, not the types. A start or end copied to another name first gets past it, and
 * so does a sum of `durationMs`, which chapters and audio files also have and rightly add up.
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
                .flatMap { [path, text] ->
                    val lines = rawSpanLengthLines(text)
                    val excused = if (ONE_SPAN_ALLOWLIST.keys.any(path::endsWith)) 1 else 0
                    lines.takeIf { it.size > excused }.orEmpty().map { line -> "$path:$line" }
                }.shouldBeEmpty()
        }

        test("every allowlisted file still holds the one span length it is excused for") {
            val files = productionSources(root)
            ONE_SPAN_ALLOWLIST.keys
                .filterNot { suffix ->
                    files.any { [path, text] -> path.endsWith(suffix) && rawSpanLengthLines(text).size == 1 }
                }.shouldBeEmpty()
        }
    })

/** Files that work out the length of one span, once, and never add several up: path suffix to reason. */
private val ONE_SPAN_ALLOWLIST: Map<String, String> =
    mapOf(
        "api/dto/activity/RealListen.kt" to "ListenSpan's own length",
        "server/api/ListeningEventBounds.kt" to "refuses a single span too long to be honest",
        "server/services/StatsRecorder.kt" to
            "the length of the one span its activity row records; readers join rows by sitting",
    )

private val RAW_SPAN_LENGTH =
    Regex(
        """\bended_?at(?:Ms)?\s*(?:-|\.\s*minus\s*\()\s*[\w.]*started_?at|""" +
            """\bsumOf\s*(?:\{[^}]*\.|\(\s*\w+::)listenedMs\b""",
        RegexOption.IGNORE_CASE,
    )

private val COMMENT_START = Regex("""^\s*/?\*|//|--""")

/** 1-based line on which each raw span length in [text] starts, ignoring Kotlin and SQL comments. */
internal fun rawSpanLengthLines(text: String): List<Int> {
    val code =
        text.lines().joinToString("\n") { line ->
            COMMENT_START.find(line)?.let { line.substring(0, it.range.first) } ?: line
        }
    return RAW_SPAN_LENGTH
        .findAll(code)
        .map { match -> code.substring(0, match.range.first).count { it == '\n' } + 1 }
        .toList()
}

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
