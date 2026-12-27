package com.calypsan.listenup.server.matching

import com.calypsan.listenup.api.dto.match.FieldChoice
import com.calypsan.listenup.api.dto.match.FieldDecision
import com.calypsan.listenup.api.dto.match.FieldState
import com.calypsan.listenup.api.dto.match.FieldValue
import com.calypsan.listenup.api.dto.match.HandEdit
import com.calypsan.listenup.api.dto.match.ImageChoice
import com.calypsan.listenup.api.dto.match.LabelSetChange
import com.calypsan.listenup.api.dto.match.MatchReason
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.server.matching.apply.MatchRig
import com.calypsan.listenup.server.matching.apply.US
import com.calypsan.listenup.server.matching.review.AUDIBLE
import com.calypsan.listenup.server.matching.review.FieldReviewer
import com.calypsan.listenup.server.matching.review.HARDCOVER
import com.calypsan.listenup.server.matching.review.core
import com.calypsan.listenup.server.matching.review.options
import com.calypsan.listenup.server.matching.review.yourBook
import com.calypsan.listenup.server.metadata.ComposedOptions
import com.calypsan.listenup.server.metadata.spi.EnrichmentRoutes
import com.calypsan.listenup.server.metadata.spi.FoundBook
import com.calypsan.listenup.server.testing.narratorNames
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

private const val VOICE = "Virtual Voice"
private val BY_AI = FieldValue.People([VOICE], narratedByAi = true)

private fun narratedBy(vararg names: String): BookSyncPayload =
    yourBook().run {
        copy(
            contributors =
                contributors + names.map { BookContributorPayload("n-$it", it, null, "narrator", null) },
        )
    }

private fun narratorsRow(
    book: BookSyncPayload,
    options: ComposedOptions,
) = FieldReviewer
    .review(book, options, EnrichmentRoutes.DEFAULT) { HandEdit(it.by, null, it.at) }
    .single { it.review.field == BookField.NARRATORS }
    .review

private fun candidate(vararg narrators: String) =
    MergedHits(
        [
            SourcedHit(
                AUDIBLE,
                FoundBook(
                    key = "B1",
                    title = "Project Hail Mary",
                    authors = ["Andy Weir"],
                    narrators = narrators.toList(),
                    durationMs = 970 * MINUTE_MS,
                    region = "us",
                ),
            ),
        ],
    )

/** How a match treats Audible's AI voice: as who reads the book, never as a person's name. */
class NarratedByAiMatchTest :
    FunSpec({
        test("Find marks a candidate read by AI, and one whose people stand beside the AI voice stays theirs") {
            val ai = CandidateRanker.rank(yourCopyOfPhm(), "us", [candidate(VOICE)]).single()
            ai.narratedByAi shouldBe true
            // For an app that doesn't know the mark.
            ai.narrators shouldBe [VOICE]
            ai.reasons shouldContain MatchReason.DifferentNarrators

            val shared = CandidateRanker.rank(yourCopyOfPhm(), "us", [candidate("Ray Porter", VOICE)]).single()
            shared.narratedByAi shouldBe false
            shared.narrators shouldBe ["Ray Porter"]
            shared.reasons shouldContain MatchReason.SameNarrator
        }

        test("your AI-narrated copy and an AI-narrated candidate have the same narrator") {
            val yours = yourBook().copy(narratedByAi = true, totalDuration = 970 * MINUTE_MS).toFindSubject()
            yours.yourCopy().narratedByAi shouldBe true
            yours.yourCopy().narrators shouldBe [VOICE]

            CandidateRanker.rank(yours, "us", [candidate(VOICE)]).single().reasons shouldContain MatchReason.SameNarrator
            CandidateRanker.rank(yours, "us", [candidate("Ray Porter")]).single().reasons shouldContain
                MatchReason.DifferentNarrators
        }

        test("Review offers AI in place of your narrators, and people in place of AI") {
            val people = narratorsRow(narratedBy("Nora Vale"), options(AUDIBLE to core(narrators = [VOICE])))
            people.state shouldBe FieldState.CHANGES
            people.options.single().value shouldBe BY_AI
            people.defaultChoice shouldBe FieldChoice.Option(people.options.single().optionId)

            val ai = narratorsRow(yourBook().copy(narratedByAi = true), options(AUDIBLE to core(narrators = ["Nora Vale"])))
            ai.current shouldBe BY_AI
            ai.state shouldBe FieldState.CHANGES
            ai.options.single().value shouldBe FieldValue.People(["Nora Vale"])
        }

        test("Review finds AI the same as AI, and different from a contributor who merely has the name") {
            val same = narratorsRow(yourBook().copy(narratedByAi = true), options(AUDIBLE to core(narrators = [VOICE])))
            same.state shouldBe FieldState.SAME

            val contributor = narratorsRow(narratedBy(VOICE), options(AUDIBLE to core(narrators = [VOICE])))
            contributor.state shouldBe FieldState.CHANGES
        }

        test("a choice made by hand is only offered, never ticked") {
            val book =
                yourBook().copy(
                    fieldProvenance = mapOf(BookField.NARRATORS to FieldProvenance(FieldSourceKind.USER, at = 5L)),
                    narratedByAi = true,
                )
            val row = narratorsRow(book, options(AUDIBLE to core(narrators = ["Nora Vale"])))
            row.state shouldBe FieldState.USER_EDITED
            row.defaultChoice shouldBe FieldChoice.KeepCurrent
            row.handEdit.shouldNotBeNull()
        }

        test("sources that name the AI voice and people are two options, the voice dropped beside people") {
            val row =
                narratorsRow(
                    narratedBy("Theo Marsh"),
                    options(AUDIBLE to core(narrators = [VOICE]), HARDCOVER to core(narrators = ["Nora Vale", VOICE])),
                )
            row.options.map { it.value }.toSet() shouldBe setOf(BY_AI, FieldValue.People(["Nora Vale"]))
        }

        test("applying AI takes your narrators off without making a contributor, and Undo brings them back") {
            withSqlDatabase {
                runTest {
                    val rig = MatchRig(this@withSqlDatabase)
                    rig.seedBook()
                    rig.audible.core = AppResult.Success(core(narrators = [VOICE]))
                    val row = rig.review().fields.single { it.field == BookField.NARRATORS }
                    val request =
                        rig.fullRequest().copy(
                            fields = [FieldDecision(BookField.NARRATORS, FieldChoice.Option(row.options.single().optionId))],
                            cover = ImageChoice.KeepCurrent,
                            genres = LabelSetChange(),
                            moods = LabelSetChange(),
                            chapterOrdinals = [],
                        )

                    val receipt = rig.applier.apply(rig.book(), request, US, appliedBy = "u1").shouldSucceed()

                    rig.book().narratedByAi shouldBe true
                    rig.book().narratorNames.shouldBeEmpty()
                    rig.book().fieldProvenance[BookField.NARRATORS]?.kind shouldBe FieldSourceKind.ENRICHMENT
                    rig.contributors.findCredited(VOICE).shouldBeNull()

                    rig.undoer.undo(receipt.receiptId).shouldSucceed()
                    rig.book().narratedByAi shouldBe false
                    rig.book().narratorNames shouldBe ["Old Narrator"]
                }
            }
        }
    })
