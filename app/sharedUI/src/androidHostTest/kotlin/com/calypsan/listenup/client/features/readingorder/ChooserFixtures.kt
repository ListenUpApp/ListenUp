package com.calypsan.listenup.client.features.readingorder

import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.readingorder.ChooserChapterUi
import com.calypsan.listenup.client.presentation.readingorder.ChooserStoryUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import kotlin.time.Duration.Companion.minutes

/** A made-up collection, "Lanterns Over Marrow Bay", as the chapter chooser holds it. */
internal object ChooserFixtures {
    const val BOOK = "Lanterns Over Marrow Bay"

    /** Its chapters: a foreword without a number, then forty numbered from 1, a new story every ten. */
    private val titles: List<String> =
        ["Foreword"] +
            (1..40).map { number ->
                when (number) {
                    1 -> "The Ferryman's Bell"
                    11 -> "Salt and Ivory"
                    21 -> "The Quiet Lighthouse"
                    31 -> "A Map of Small Hours"
                    else -> "Chapter ${(number - 1) % 10}"
                }
            }

    private fun chapter(
        index: Int,
        run: IntRange,
    ) = ChooserChapterUi(
        index = index,
        number = index.takeIf { it > 0 },
        title = titles[index],
        durationMs = (10 + index).minutes.inWholeMilliseconds,
        isInPart = index in run,
    )

    /** The chapters, with the ones from [first] to [last] chosen. */
    fun chapters(
        first: Int? = null,
        last: Int? = null,
        query: String = "",
        purpose: PartChooserPurpose = PartChooserPurpose.Add,
    ): PartChooserUiState.Chapters {
        val run = if (first == null) IntRange.EMPTY else first..(last ?: first)
        return PartChooserUiState.Chapters(
            bookId = "lanterns",
            bookTitle = BOOK,
            purpose = purpose,
            hasStories = false,
            query = query,
            chapters = titles.indices.filter { titles[it].contains(query) }.map { chapter(it, run) },
            first = first?.let { chapter(it, run) },
            last = last?.let { chapter(it, run) },
            marker = if (first == null) PartEnd.First else PartEnd.Last,
            name = first?.let { titles[it] }.orEmpty(),
            suggestedName = first?.let { titles[it] }.orEmpty(),
            isNameTooLong = false,
            chapterCount = run.count(),
            durationMs = run.sumOf { 10 + it }.minutes.inWholeMilliseconds,
            overlaps = [],
            hasLostChapters = false,
            canFinish = first != null,
            isSaving = false,
        )
    }

    private val storyNames = ["The Ferryman's Bell", "Salt and Ivory", "The Quiet Lighthouse", "A Map of Small Hours"]

    /** Its four stories, the ones in [chosen] ticked. */
    fun stories(
        chosen: Set<Int> = storyNames.indices.toSet(),
        purpose: PartChooserPurpose = PartChooserPurpose.Add,
        bookLeaves: Boolean? = true,
    ) = PartChooserUiState.Stories(
        bookId = "lanterns",
        bookTitle = BOOK,
        purpose = purpose,
        stories =
            storyNames.mapIndexed { index, name ->
                ChooserStoryUi(
                    index = index,
                    name = name,
                    chapters = ShownChapters(index * 10 + 1, index * 10 + 10),
                    durationMs = (150 + index * 100).minutes.inWholeMilliseconds,
                    isChosen = index in chosen,
                )
            },
        chosenCount = chosen.size,
        bookLeaves = bookLeaves,
        canFinish = chosen.isNotEmpty(),
        isSaving = false,
    )
}
