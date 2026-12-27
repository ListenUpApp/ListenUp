package com.calypsan.listenup.web.features.chaptereditor

import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterSetProblem

/**
 * Says which chapter is wrong, in the number the user can actually see, or by its title when it has none.
 *
 * A refused save is only useful if it points somewhere. Problems carry a chapter *id*, which is
 * meaningless on screen, so it is resolved to the row's number here — the same one the list
 * puts in front of the title.
 *
 * ⛔ Only the first problem is reported. One invalid boundary usually trips several rules at once —
 * a negative start is both outside the book and out of order — and listing all of them describes
 * the checker rather than the mistake.
 */
internal fun chapterProblemText(
    problems: List<ChapterSetProblem>,
    chapters: List<Chapter>,
): String? {
    val problem = problems.firstOrNull() ?: return null
    val wrong =
        chapters.numbered().find { it.chapter.id == problem.chapterId }
            ?: return "A chapter that is no longer in the list is invalid."
    val name = wrong.number?.let { "Chapter $it" } ?: "“${wrong.chapter.title}”"

    return when (problem) {
        is ChapterSetProblem.BlankTitle -> {
            "$name needs a title."
        }

        is ChapterSetProblem.TitleTooLong -> {
            if (wrong.number ==
                null
            ) {
                "$name is too long a title."
            } else {
                "$name’s title is too long."
            }
        }

        is ChapterSetProblem.NotStrictlyIncreasing -> {
            "$name starts at or before the one before it."
        }

        is ChapterSetProblem.OutsideBook -> {
            "$name starts outside the book."
        }
    }
}
