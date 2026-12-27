package com.calypsan.listenup.konsist

import com.calypsan.listenup.api.dto.ServerFeature
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * Never offer an option the connected server can't support: so the client asks about every [ServerFeature] somewhere.
 *
 * A feature nobody asks about is offered on every server. On an older one a call for it is refused with a clear reason,
 * but only once someone has tried, and a field is ignored without a word. That is good enough for what is in
 * [RELIES_ON_THE_REFUSAL], which almost every server has by now. It isn't for anything new, so nothing can join: a
 * feature may only be there if servers had it before they listed what they support.
 *
 * This finds the question in production code: `supports(ServerFeature.X)` or `observe(ServerFeature.X)`. Naming the
 * feature in any other way, such as in an import, a log line or the refusal itself, asks nothing. It can't tell whether
 * the right screen asks.
 */
class EveryServerFeatureIsAskedAboutRule :
    FunSpec({
        val asked = featuresAskedAboutIn(productionScope().files.map { it.path to it.text })
        val names = ServerFeature.entries.map { it.name }

        test("the client asks about every ServerFeature before offering it") {
            withClue(
                "Nothing in the app asks whether the server has these. Offer each only while ServerSupport.supports(it) " +
                    "or FeatureAvailabilities.observe(it) says so.",
            ) {
                (names - asked - RELIES_ON_THE_REFUSAL.keys).shouldBeEmpty()
            }
        }

        test("only a question counts as one") {
            fun asked(code: String) = featuresAskedAboutIn(["/app/sharedLogic/src/A.kt" to code])

            [
                "if (server.supports(ServerFeature.BEDTIME)) save()",
                "availabilities\n    .observe(ServerFeature.BEDTIME)",
                "availabilities.observe(\n    ServerFeature.BEDTIME,\n)",
                "server.supports(feature = ServerFeature.BEDTIME)",
            ].forEach { code -> withClue(code) { asked(code) shouldBe setOf("BEDTIME") } }
            [
                "import com.calypsan.listenup.api.dto.ServerFeature.BEDTIME",
                "logger.info { \"no ${'$'}{ServerFeature.BEDTIME}\" }",
                "return unsupportedByServer(ServerFeature.BEDTIME)",
                "return serverSupport.refusalOf(ServerFeature.BEDTIME)",
                "if (abilities.lacks(ServerFeature.BEDTIME)) return",
                "// server.supports(ServerFeature.BEDTIME)",
            ].forEach { code -> withClue(code) { asked(code).shouldBeEmpty() } }
        }

        test("the list of features that aren't asked about only shrinks") {
            withClue("The app asks about these now, or they are gone. Take them off RELIES_ON_THE_REFUSAL.") {
                RELIES_ON_THE_REFUSAL.keys.filter { it in asked || it !in names }.shouldBeEmpty()
            }
            withClue("Servers list these themselves, so the app has to ask. They can't be on RELIES_ON_THE_REFUSAL.") {
                ServerFeature.entries
                    .filter { it.since == null && it.name in RELIES_ON_THE_REFUSAL }
                    .shouldBeEmpty()
            }
        }

        test("no feature after 0.9.21 has `since`, which would let it join that list") {
            withClue("Servers after 0.9.21 list what they support, so a newer feature leaves `since` out.") {
                ServerFeature.entries
                    .mapNotNull { feature -> feature.since?.let { feature.name to it } }
                    .toMap()
                    .filterValues { it.isAfter(LAST_THAT_LISTED_NOTHING) }
                    .shouldBeEmpty()
            }
        }
    })

private val QUESTION = Regex("""\b(?:supports|observe)\(\s*(?:feature\s*=\s*)?ServerFeature\.([A-Z][A-Z0-9_]*)\b""")

/** The names of the features that the app's own code, among [files] (`path` to `text`), asks about outside comments. */
private fun featuresAskedAboutIn(files: List<Pair<String, String>>): Set<String> =
    files
        .filter { [path, text] -> "/app/" in path && "ServerFeature." in text }
        .flatMap { [_, text] -> QUESTION.findAll(stripComments(text)).map { it.groupValues[1] } }
        .toSet()

/** The last server that didn't say what it supports. */
private const val LAST_THAT_LISTED_NOTHING = "0.9.21"

private fun String.isAfter(other: String): Boolean {
    val [mine, theirs] = listOf(this, other).map { version -> version.split('.').map(String::toInt) }
    return mine
        .zip(theirs)
        .map { [a, b] -> a.compareTo(b) }
        .firstOrNull { it != 0 }
        ?.let { it > 0 } ?: false
}

private const val REFUSED = "a server without it lacks the call, so trying says that the server needs updating"
private const val IGNORED = "only fields that an older server ignores; "

/** Features the app doesn't ask about, each with what makes that bearable. */
private val RELIES_ON_THE_REFUSAL =
    mapOf(
        "NOTIFICATIONS" to REFUSED,
        "TIER_LABELS" to REFUSED,
        "DELETE_BOOK" to REFUSED,
        "ORGANIZE_FILES" to REFUSED,
        "SCAN_ISSUES" to REFUSED,
        "UPLOAD_BOOKS" to "an upload is refused before a file is sent, and says that the server needs updating",
        "BOOK_SPEED_AND_BOOST" to IGNORED + "at worst a book's own speed or boost doesn't reach the other devices",
        "BOOK_RATINGS" to REFUSED,
        "HARDCOVER" to "$REFUSED, and the settings leave Hardcover out",
        "RATING_SOURCES" to REFUSED,
        "SIGN_OUT_OTHER_DEVICES" to REFUSED,
        "UNDO_MERGE" to REFUSED,
        "MATCHING" to REFUSED,
        "READING_ORDERS" to REFUSED,
        "SUB_SERIES" to REFUSED,
        "CHECK_OUTSIDE_RATINGS" to REFUSED,
        "DISMISS_FINISHED_CARD" to IGNORED + "at worst a dismissed card comes back",
    )
