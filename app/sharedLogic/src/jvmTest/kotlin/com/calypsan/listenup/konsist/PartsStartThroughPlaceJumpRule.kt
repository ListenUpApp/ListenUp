package com.calypsan.listenup.konsist

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty

/** A start of a part on the player itself: `partPlay.play(part)`, `partPlay::startOver`. */
private val DIRECT_START = Regex("""\bpartPlay\s*(?:\?\.|\.|::)\s*(?:play|startOver)\b""")

/**
 * Only `PlaceJump` starts a part of a book on the player. A book has one saved place and a part that starts moves it,
 * so a start made past `PlaceJump` overwrites the listener's place with no question and no way back.
 */
class PartsStartThroughPlaceJumpRule :
    FunSpec({
        test("no production file but PlaceJump starts a part on the player itself") {
            val [placeJump, others] = productionScope().files.partition { it.name == "PlaceJump" }
            // Were PlaceJump to start parts another way, the pattern would find nothing anywhere.
            placeJump.filter { DIRECT_START.containsMatchIn(it.text) }.shouldNotBeEmpty()
            val offenders = others.filter { DIRECT_START.containsMatchIn(it.text) }.map { it.path }
            withClue(offenders.joinToString(separator = "\n")) { offenders.shouldBeEmpty() }
        }
    })
