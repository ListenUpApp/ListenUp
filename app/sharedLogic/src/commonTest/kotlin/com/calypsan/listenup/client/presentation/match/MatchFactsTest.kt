package com.calypsan.listenup.client.presentation.match

import com.calypsan.listenup.api.dto.match.BookCandidateKey
import com.calypsan.listenup.api.dto.match.EditionFormat
import com.calypsan.listenup.api.dto.match.ExternalRef
import com.calypsan.listenup.api.dto.match.MatchTier
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** [narratorCredit], [showsEditionFormat] and [sameNarrators] — the one rule every platform's candidate line follows. */
class MatchFactsTest :
    FunSpec({
        data class Case(
            val narrators: List<String>,
            val format: EditionFormat?,
            val credit: NarratorCredit,
            val showsFormat: Boolean,
        )

        val cases =
            [
                Case([], EditionFormat.DRAMATIZED, NarratorCredit.FullCast, false),
                Case([], EditionFormat.UNABRIDGED, NarratorCredit.None, true),
                Case([], null, NarratorCredit.None, false),
                Case(["A"], EditionFormat.UNABRIDGED, NarratorCredit.Names, true),
                Case(["A", "B"], null, NarratorCredit.Names, false),
                Case(["A", "B", "C"], EditionFormat.UNABRIDGED, NarratorCredit.FullCast, true),
                Case(["A", "B", "C"], EditionFormat.DRAMATIZED, NarratorCredit.FullCast, true),
                Case(["A"], EditionFormat.DRAMATIZED, NarratorCredit.Names, true),
            ]

        cases.forEach { case ->
            val format = case.format?.name ?: "no format"
            test("${case.narrators} / $format credits ${case.credit}, edition label ${case.showsFormat}") {
                narratorCredit(case.narrators, case.format, narratedByAi = false) shouldBe case.credit
                showsEditionFormat(case.narrators, case.format, narratedByAi = false) shouldBe case.showsFormat
            }
        }

        test("an AI voice is credited as AI, whatever the format, and still shows the format") {
            for (format in EditionFormat.entries) {
                narratorCredit([], format, narratedByAi = true) shouldBe NarratorCredit.Ai
                showsEditionFormat([], format, narratedByAi = true) shouldBe true
            }
            narratorCredit([], null, narratedByAi = true) shouldBe NarratorCredit.Ai
        }

        test("two AI voices are the same reader, and an AI voice is never the same as a person or nobody") {
            sameNarrators(yours([], ai = true), theirs([], ai = true)) shouldBe true
            sameNarrators(yours(["Kate Reading"]), theirs([], ai = true)) shouldBe false
            sameNarrators(yours([], ai = true), theirs(["Kate Reading"])) shouldBe false
            sameNarrators(yours([]), theirs([], ai = true)) shouldBe false
        }

        test("people are the same by name, and an unknown reader is not a match") {
            sameNarrators(yours(["Kate Reading"]), theirs(["kate reading"])) shouldBe true
            sameNarrators(yours(["Kate Reading"]), theirs(["Michael Kramer"])) shouldBe false
            sameNarrators(yours([]), theirs([])) shouldBe false
            sameNarrators(null, theirs(["Kate Reading"])) shouldBe false
        }
    })

private fun yours(
    narrators: List<String>,
    ai: Boolean = false,
) = YourCopyUi(
    title = "Emma",
    authors = ["Jane Austen"],
    coverPath = null,
    coverHash = null,
    durationMs = 0L,
    narrators = narrators,
    chapterCount = 0,
    year = null,
    isAbridged = false,
    narratedByAi = ai,
)

private fun theirs(
    narrators: List<String>,
    ai: Boolean = false,
) = CandidateUi(
    id = "a:1",
    key = BookCandidateKey(refs = [ExternalRef(provider = "a", id = "1")]),
    title = "Emma",
    subtitle = null,
    authors = ["Jane Austen"],
    narrators = narrators,
    durationMs = null,
    year = null,
    format = null,
    chapterCount = null,
    coverUrl = null,
    foundIn = [],
    tier = MatchTier.STRONG,
    isBest = true,
    isCurrentLink = false,
    reasons = [],
    narratedByAi = ai,
)
