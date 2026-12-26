package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.ServerFeature
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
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
 * of its lines, and this test tells the right one only for a feature marked `new`. Every release removes that marker
 * (`tools/scripts/close-released-features.sh`), so a branch that added to the feature meanwhile conflicts in its
 * heading. What clients stop sending stays in a closed section, marked `-`.
 *
 * What it can't see is listed at [whatClientsSend]. And it makes the choice explicit, but can't check that a screen
 * asks before it offers.
 */
class WhatClientsSendTest :
    FunSpec({
        val sent = whatClientsSend()
        val sections = recordedSections()
        val recorded = sections.flatMap { it.lines }.filterNot(HTTP_LINE::matches)

        test("the reader sees methods, parameters, fields, their types, enum values and subtypes") {
            sent shouldContainAll
                [
                    // A value class is what it wraps.
                    "BookService.deleteBook(id: String)",
                    "UpdateUserPreferencesRequest.bedtime: BedtimePreferencesDto?",
                    "BedtimePreferencesDto.startMinute: Int",
                    "SeriesService.reorderChildSeries(parentId: String, orderedChildIds: List<String>)",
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

        test("a method an older server doesn't have is not sent to it") {
            val judged = sections.filterNot { it.isHarmless }
            // The older form of a method decides: a server that has it does the rest of what the new one asks.
            val sectionOf =
                judged.flatMap { section -> section.lines.mapNotNull { it.method }.map { it to section.name } }.toMap() +
                    judged.flatMap { section -> section.gone.mapNotNull { it.method }.map { it to section.name } }
            val wrong =
                sectionOf.filter { [method, section] ->
                    val [service, name] = method.split('.')
                    rpcNeeds(service, name)?.name != section.takeUnless { it == OLDEST }
                }
            withClue(
                "Give each method the ServerFeature it is recorded under in RpcNeeds.kt, by its own name or its service's. " +
                    "Without it the app asks a server that never answers, and then takes it for one out of reach.",
            ) {
                wrong.shouldBeEmpty()
            }
        }

        test("a whole service an older server lacks names its feature, even one recorded as harmless") {
            val inOldest = sections.filter { it.name == OLDEST }.flatMap { it.lines + it.gone }.services()
            val harmless = sections.filter { it.isHarmless }.flatMap { it.lines }
            val unnamed =
                (harmless.services() - inOldest).filter { service ->
                    harmless.mapNotNull { it.method }.any { it.startsWith("$service.") && !it.namesItsFeature() }
                }
            withClue(
                "A server never answers a call to a service it doesn't have, so the app waits and then takes it for one " +
                    "out of reach. That is never harmless: give the service a ServerFeature, and name it in RpcNeeds.kt.",
            ) {
                (unnamed - NOT_CALLED_YET).shouldBeEmpty()
            }
            withClue("Nothing joins NOT_CALLED_YET: an app that calls a service has to ask whether the server has it.") {
                (NOT_CALLED_YET - setOf("EntityService", "WorldEventService")).shouldBeEmpty()
            }
            withClue("These have a feature now, or are gone. Take them off NOT_CALLED_YET.") {
                (NOT_CALLED_YET - unnamed.toSet()).shouldBeEmpty()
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
            withClue("A ServerFeature without a section. Add `[THE_FEATURE] new`, empty if nothing sent over RPC needs it.") {
                (ServerFeature.entries.map { it.name } - sections.map { it.name }.toSet()).shouldBeEmpty()
            }
        }

        test("only a feature that has no release yet is new") {
            val released = ServerFeature.entries.filter { it.since != null }.map { it.name }
            withClue("Marked `new`, but not a ServerFeature, or one with `since`: a released server has it") {
                sections
                    .filter { it.isNew }
                    .map { it.name }
                    .filter { name -> name in released || ServerFeature.entries.none { it.name == name } }
                    .shouldBeEmpty()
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

private val METHOD_LINE = Regex("""(\w+Service\w*\.\w+)\(.*\)""")

/** `POST /api/v1/admin/uploads`, which `NoRestSurfaceRegrowthRule` compares with the server's routes. */
private val HTTP_LINE = Regex("""[A-Z]+ /\S+""")

/** `BookService.deleteBook` of a line that records a method, or null for any other. */
private val String.method: String? get() = METHOD_LINE.matchEntire(this)?.run { groupValues[1] }

/** The services among the methods that these lines record. */
private fun List<String>.services(): Set<String> = mapNotNull { it.method?.substringBefore('.') }.toSet()

/** Whether the app knows by `RpcNeeds.kt` what a server must support for `Service.method`. */
private fun String.namesItsFeature(): Boolean = rpcNeeds(substringBefore('.'), substringAfter('.')) != null

/**
 * The services of Story World, which no app offers, so nobody can set off a call to one. The first app that does needs
 * a `ServerFeature`, and then they leave this list: `StoryWorldIsNotOfferedYetRule` fails at its first screen.
 */
private val NOT_CALLED_YET: Set<String> = ["EntityService", "WorldEventService"]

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
    |    add a section `[THAT_FEATURE] new`, and offer the option only while
    |    ServerSupport.supports(it) or observe(it) says so;
    |  - under [harmless: why], if an older server ignoring or refusing it takes nothing from anyone.
    |Never add to a feature that is already released: the servers that have it don't have this. Make a new one.
    |A method is listed with its parameters, and those and each field with their types, so a new parameter or a changed
    |type makes a new line: record that one here, and put `- ` before the old one, where it is. Ask the feature before
    |sending the parameter, not before calling the method: an older server still does the rest. It can't read another
    |type at all, though, so better add a new field than change the type of one.
    |
    |${missing.joinToString("\n")}
    """.trimMargin()

/**
 * One section of [RECORD]: `[NAME] new #0123456789ab` and what follows it.
 *
 * @property isNew whether no release has it yet, so that it may still change.
 * @property lines what clients send.
 * @property gone what they no longer do, marked `-`.
 */
private class Section(
    val name: String,
    val isNew: Boolean,
    val recordedFingerprint: String?,
    val lines: List<String>,
    val gone: List<String>,
) {
    val isHarmless get() = name.startsWith(HARMLESS)

    /** Of all that mustn't change once a server that has it is released: the lines, and what the app tells it by. */
    val fingerprint: String
        get() {
            val feature = ServerFeature.entries.firstOrNull { it.name == name }
            val content = [name, feature?.wireKey, feature?.since] + (lines + gone).sorted()
            return MessageDigest
                .getInstance("SHA-256")
                .digest(content.joinToString("\n").encodeToByteArray())
                .toHexString()
                .take(FINGERPRINT_LENGTH)
        }

    fun whatToDoAboutChange(): String =
        if (isNew) {
            "[$name] is new, so it may still change. Make its heading: [$name] new #$fingerprint"
        } else {
            """
            |[$name] is closed: it says what released servers have, and that can't change any more. Put it back as it was,
            |with the `wireKey` and `since` of its ServerFeature.
            |  - Something new? Never add it here. The app would offer it on a server that has [$name] and not this.
            |    Make a new ServerFeature without `since`, in a section `[THAT_FEATURE] new`.
            |  - A new parameter, or another type? The same: that is a new line. Keep the old one, with `- ` before it.
            |  - Gone from the contract? Keep its line, with `- ` before it.
            |  - A merge conflict in this heading? A release closed it meanwhile. Take main's section, and make a new
            |    feature for what your branch adds.
            """.trimMargin()
        }
}

private val HEADING = Regex("""\[(.+)]( new)?(?: #(\S+))?""")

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
        val [name, marker, fingerprint] =
            checkNotNull(HEADING.matchEntire(heading)) { "Not a heading: $heading" }.destructured
        val [gone, sent] = lines.partition { it.startsWith("- ") }
        Section(
            name = name,
            isNew = marker.isNotEmpty(),
            recordedFingerprint = fingerprint.ifEmpty { null },
            lines = sent,
            gone = gone.map { it.removePrefix("- ") },
        )
    }
}
