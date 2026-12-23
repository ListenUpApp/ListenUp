package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.ServerFeature
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import java.io.File
import java.security.MessageDigest

/**
 * Never offer an option the connected server can't support.
 *
 * People update the app and their server on different days, so sooner or later a new app sends an old server something
 * it has never heard of. A field or a parameter it doesn't know is ignored and the answer is still "success", so the
 * option looks saved and isn't. A method it doesn't have fails with an error that blames the app, and so do most enum
 * values.
 *
 * So everything a client can send ([whatClientsSend]) is recorded in `what-clients-send.txt`, under one of:
 *
 * - `[SOME_FEATURE]`, a [ServerFeature]: the client offers it only while the server supports that feature;
 * - `[harmless: why]`: an older server ignoring or refusing it takes nothing from anyone, and why;
 * - `[v0.9.0]`: the oldest server considered already has it.
 *
 * What a released server has can't change any more, so neither can the sections that say so. Each carries a fingerprint
 * of its lines, and this test tells the new one only while the section is still open: a feature is open for as long as
 * `VERSION` is the release it was added `after`. The next release closes it, with nothing for anyone to remember. (A
 * server shipped again under the same number is the exception: what is added to an open feature after that must not
 * reach it.) What clients stop sending stays in a closed section, marked `-`.
 *
 * What it can't see is listed at [whatClientsSend]. And it makes the choice explicit, but can't check that a screen
 * asks before it offers.
 */
class WhatClientsSendTest :
    FunSpec({
        val sent = whatClientsSend()
        val sections = recordedSections()
        val recorded = sections.flatMap { it.lines }

        test("the reader sees methods, parameters, fields, enum values and subtypes") {
            sent shouldContainAll
                [
                    "BookService.deleteBook(id)",
                    "UpdateUserPreferencesRequest.bedtime",
                    "BedtimePreferencesDto.startMinute",
                    "HardcoverShareMode.FINISHED_ONLY",
                    "ReadingOrderChoice:ReadingOrderChoice.UserMade",
                    // Its serializer writes a plain string.
                    "ExternalRatingSource.GOODREADS",
                ]
        }

        test("everything a client can send names the ServerFeature it needs, or why an older server does no harm") {
            val missing = (sent - recorded.toSet()).sorted()
            withClue(whatToDoAbout(missing)) {
                missing.shouldBeEmpty()
            }
        }

        test("nothing is recorded that clients no longer send, and nothing twice") {
            val stale = recorded.filterNot { it in sent }
            withClue("Clients no longer send these. Put `- ` before each in a closed section; delete it in any other.") {
                stale.shouldBeEmpty()
            }
            withClue("Recorded twice") {
                recorded
                    .groupingBy { it }
                    .eachCount()
                    .filterValues { it > 1 }
                    .keys
                    .shouldBeEmpty()
            }
            withClue("Marked `- `, but clients send it") {
                sections.flatMap { it.gone }.filter { it in sent }.shouldBeEmpty()
            }
        }

        test("each section is a ServerFeature, a written reason, or the oldest server") {
            withClue("Not a ServerFeature, nor `harmless: ` with a reason") {
                sections.map { it.name }.filterNot(::isSection).shouldBeEmpty()
            }
            withClue("Each section once") {
                sections.map { it.name }.distinct().size shouldBe sections.size
            }
        }

        test("no section a released server has is changed") {
            sections.filterNot { it.isHarmless }.forEach { section ->
                withClue(section.whatToDoAboutChange()) {
                    (section.fingerprint == section.recordedFingerprint) shouldBe true
                }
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

/** Shorter than this is a shrug, not a reason. */
private const val SHORTEST_REASON = 20

private const val FINGERPRINT_LENGTH = 12

private fun isSection(name: String): Boolean =
    name == OLDEST ||
        ServerFeature.entries.any { it.name == name } ||
        (name.startsWith(HARMLESS) && name.length >= HARMLESS.length + SHORTEST_REASON)

private fun whatToDoAbout(missing: List<String>): String =
    """
    |New in the contract, and an older server doesn't know it. It ignores a field or a parameter and still answers
    |success, and it refuses a method. Add each line to contract/src/jvmTest/resources/$RECORD:
    |  - under a NEW feature, if a listener or admin would miss it: declare the entry in ServerFeature, without `since`,
    |    add a section `[THAT_FEATURE] after $currentVersion`, and offer the option only while
    |    ServerSupport.supports(it) or observe(it) says so;
    |  - under [harmless: why], if an older server ignoring or refusing it takes nothing from anyone.
    |Never add to a feature that is already released: the servers that have it don't have this. Make a new one.
    |A method is listed with its parameters, so a new parameter makes a new line, and it is as new as a new method.
    |Leave the old line where it is and put `- ` before it.
    |
    |${missing.joinToString("\n")}
    """.trimMargin()

/**
 * One section of [RECORD]: `[NAME] after 0.9.21 #0123456789ab` and what follows it.
 *
 * @property after the release that was the newest when this feature was added; null for what was released before
 *   features were recorded, and for a reason.
 * @property lines what clients send.
 * @property gone what they no longer do, marked `-`.
 */
private class Section(
    val name: String,
    val after: String?,
    val recordedFingerprint: String?,
    val lines: List<String>,
    val gone: List<String>,
) {
    val isHarmless get() = name.startsWith(HARMLESS)

    /** Of all that mustn't change once a server that has it is released: the lines, and what the app tells it by. */
    val fingerprint: String
        get() {
            val feature = ServerFeature.entries.firstOrNull { it.name == name }
            val content = [name, feature?.wireKey, feature?.since, after] + (lines + gone).sorted()
            return MessageDigest
                .getInstance("SHA-256")
                .digest(content.joinToString("\n").encodeToByteArray())
                .toHexString()
                .take(FINGERPRINT_LENGTH)
        }

    fun whatToDoAboutChange(): String =
        if (after == currentVersion) {
            "[$name] is not released yet, so it may still change. Make its heading: [$name] after $after #$fingerprint"
        } else {
            """
            |[$name] is closed: it says what released servers have, and that can't change any more. Put it back as it was,
            |with the `wireKey` and `since` of its ServerFeature.
            |  - Something new? Never add it here. The app would offer it on a server that has [$name] and not this.
            |    Make a new ServerFeature without `since`, in a section `[THAT_FEATURE] after $currentVersion`.
            |  - A method with a new parameter? The same: that is a new line. Keep the old one here, with `- ` before it.
            |  - Gone from the contract? Keep its line, with `- ` before it.
            """.trimMargin()
        }
}

/** The newest release, or the one being made. */
private val currentVersion: String =
    generateSequence(File("").absoluteFile) { it.parentFile }
        .map { it.resolve("VERSION") }
        .first { it.isFile }
        .readText()
        .trim()

private val HEADING = Regex("""\[(.+)](?: after (\S+))?(?: #(\S+))?""")

/** [RECORD], section by section; `#` starts a comment. */
private fun recordedSections(): List<Section> {
    val file =
        checkNotNull(WhatClientsSendTest::class.java.classLoader.getResource(RECORD)) { "$RECORD is missing" }
    val sections = mutableListOf<Pair<String, MutableList<String>>>()
    file
        .readText()
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .forEach { line ->
            if (line.startsWith("[")) sections += line to mutableListOf() else sections.last().second += line
        }
    return sections.map { [heading, lines] ->
        val [name, after, fingerprint] =
            checkNotNull(HEADING.matchEntire(heading)) { "Not a heading: $heading" }.destructured
        val [gone, sent] = lines.partition { it.startsWith("- ") }
        Section(
            name = name,
            after = after.ifEmpty { null },
            recordedFingerprint = fingerprint.ifEmpty { null },
            lines = sent,
            gone = gone.map { it.removePrefix("- ") },
        )
    }
}
