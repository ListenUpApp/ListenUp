package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.ServerFeature
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.ints.shouldBeLessThanOrEqual

/**
 * Never offer an option the connected server can't support.
 *
 * People update the app and their server on different days, so sooner or later a new app sends an old server something
 * it has never heard of. A field it doesn't know is ignored and the answer is still "success", so the option looks
 * saved and isn't. A method, parameter or enum value it doesn't know fails with an error that blames the app.
 *
 * So everything a client can send ([whatClientsSend]) is recorded in `what-clients-send.txt`, under one of:
 *
 * - `[SOME_FEATURE]`, a [ServerFeature]: the client offers it only while the server supports that feature;
 * - `[harmless: why]`: an older server ignoring or refusing it takes nothing from anyone, and why;
 * - `[v0.9.0]`: the oldest server considered already has it. Closed: nothing is ever added there.
 */
class WhatClientsSendTest :
    FunSpec({
        val sent = whatClientsSend()
        val recorded = recordedSections()
        val recordedNames = recorded.values.flatten()

        test("the reader sees methods, parameters, fields, enum values and subtypes") {
            sent shouldContainAll
                [
                    "BookService.deleteBook(id)",
                    "UpdateUserPreferencesRequest.bedtime",
                    "BedtimePreferencesDto.startMinute",
                    "HardcoverShareMode.FINISHED_ONLY",
                    "ReadingOrderChoice:ReadingOrderChoice.UserMade",
                ]
        }

        test("everything a client can send names the ServerFeature it needs, or why an older server does no harm") {
            val missing = (sent - recordedNames.toSet()).sorted()
            withClue(whatToDoAbout(missing)) {
                missing.shouldBeEmpty()
            }
        }

        test("nothing is recorded that clients no longer send, and nothing twice") {
            withClue("Remove these lines from $RECORD") {
                (recordedNames - sent).shouldBeEmpty()
                recordedNames
                    .groupingBy { it }
                    .eachCount()
                    .filterValues { it > 1 }
                    .keys
                    .shouldBeEmpty()
            }
        }

        test("each section is a ServerFeature, a written reason, or the closed list of the oldest server") {
            withClue("Not a ServerFeature, nor `harmless: ` with a reason") {
                recorded.keys.filterNot(::isSection).shouldBeEmpty()
            }
            withClue("[$OLDEST] is closed: what is new belongs under a ServerFeature or a [harmless: why]") {
                recorded.getValue(OLDEST).size shouldBeLessThanOrEqual OLDEST_SIZE
            }
        }

        test("a feature's key and first version are well formed, and no key is used twice") {
            ServerFeature.entries
                .groupBy { it.wireKey }
                .filterValues { it.size > 1 }
                .keys
                .shouldBeEmpty()
            ServerFeature.entries
                .mapNotNull { it.since }
                .filterNot { it.matches(Regex("""\d+\.\d+\.\d+""")) }
                .shouldBeEmpty()
        }
    })

private const val RECORD = "what-clients-send.txt"
private const val OLDEST = "v0.9.0"
private const val HARMLESS = "harmless: "

/** How many lines [OLDEST] has. Lower it when some go; never raise it. */
private const val OLDEST_SIZE = 259

/** Shorter than this is a shrug, not a reason. */
private const val SHORTEST_REASON = 20

private fun isSection(heading: String): Boolean =
    heading == OLDEST ||
        ServerFeature.entries.any { it.name == heading } ||
        (heading.startsWith(HARMLESS) && heading.length >= HARMLESS.length + SHORTEST_REASON)

private fun whatToDoAbout(missing: List<String>): String =
    """
    |New in the contract, and an older server doesn't know it. It ignores a field and still answers success,
    |and it refuses a method. Add each line to contract/src/jvmTest/resources/$RECORD:
    |  - under [A_FEATURE], if a listener or admin would miss it. Add that entry to ServerFeature, without
    |    `since`, and offer the option only while ServerSupport.supports(it) or observe(it) says so;
    |  - under [harmless: why], if an older server ignoring or refusing it takes nothing from anyone.
    |A method is listed with its parameters, so a new parameter makes a new line: it replaces the old one.
    |
    |${missing.joinToString("\n")}
    """.trimMargin()

/** The lines of [RECORD] by section heading; `#` starts a comment. */
private fun recordedSections(): Map<String, List<String>> {
    val file =
        checkNotNull(WhatClientsSendTest::class.java.classLoader.getResource(RECORD)) { "$RECORD is missing" }
    val sections = mutableMapOf<String, MutableList<String>>()
    var heading = "(before the first heading)"
    file
        .readText()
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .forEach { line ->
            if (line.startsWith("[")) {
                heading = line.removeSurrounding("[", "]")
            } else {
                sections.getOrPut(heading) { mutableListOf() } += line
            }
        }
    return sections
}
