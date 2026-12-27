package com.calypsan.listenup.web.features.narration

import com.calypsan.listenup.client.presentation.bookedit.AiNarrationNote
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** What the web says about an AI voice, the same sentences `en.json` gives the native clients. */
class AiNarrationWordsTest :
    FunSpec({
        test("who reads a book: people by name, an AI voice as such, and nobody as nothing") {
            AiNarrationWords.narratorLine("Kate Reading", narratedByAi = false) shouldBe "Read by Kate Reading"
            AiNarrationWords.narratorLine(null, narratedByAi = true) shouldBe "Narrated by AI"
            AiNarrationWords.narratorLine("", narratedByAi = false) shouldBe null
            AiNarrationWords.narratorPart("Kate Reading", narratedByAi = false) shouldBe "read by Kate Reading"
            AiNarrationWords.narratorPart(null, narratedByAi = true) shouldBe "Narrated by AI"
        }

        test("the sentence under the checkbox") {
            AiNarrationWords.underCheckbox(AiNarrationNote.TickedFromDetails) shouldBe
                "Ticked for you: this book’s details name Virtual Voice, Audible’s AI voice. Untick if that’s wrong."
            AiNarrationWords.underCheckbox(AiNarrationNote.TakesNarratorsOff) shouldBe
                "Saving takes the narrators below off this book. Untick to keep them."
            AiNarrationWords.underCheckbox(AiNarrationNote.UntickToAddNarrators) shouldBe "Untick to add narrators."
        }
    })
