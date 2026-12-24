package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.core.comparableName
import com.calypsan.listenup.client.domain.chapter.WRITTEN_NUMBER
import com.calypsan.listenup.client.domain.model.Chapter

private const val ONE_MINUTE_MS = 60_000L

/** Shorter pieces are essays and notes more often than stories. */
private const val SHORTEST_STORY_MS = 5 * ONE_MINUTE_MS

/** Below this, chapters that each look like a story are taken for those of a novel that names its chapters. */
private const val NOVEL_CHAPTER_MS = 30 * ONE_MINUTE_MS

/**
 * The stories in a book with these [chapters], to offer as parts; empty when it doesn't look like a collection.
 *
 * Headings someone added in the chapter editor come first. Otherwise the chapter names have to tell: a name that is
 * neither a number nor something around the book starts a story. It is only ever an offer, so a wrong guess costs a few
 * taps, and only to someone who is splitting that book.
 */
internal fun findStories(chapters: List<Chapter>): List<Story> {
    val books = chapters.map { it.bookTitle?.ifBlank { null } }
    val parts = chapters.map { it.partTitle?.ifBlank { null } }
    val titles = chapters.map { it.title }

    fun storiesFrom(
        names: List<String?>,
        headings: List<String?> = [],
    ) = chapters.storiesStartingAt(names, headings).ifCollection(chapters)

    return storiesFrom(books.map { name -> name.takeUnless(::isAroundTheBook) }, headings = books)
        .ifEmpty { storiesFrom(chapters.storyNamesAmong(parts), headings = parts) }
        .ifEmpty {
            val stories = storiesFrom(chapters.storyNamesAmong(titles))
            if (chapters.isNovelOf(stories)) [] else stories
        }
}

private enum class NameKind {
    /** Credits, a preface, an afterword: part of the book, but of no story. */
    AroundTheBook,

    /** A number, a prologue: part of the story before it. */
    InsideAStory,

    /** Anything else. */
    Title,
}

/** The end of a word: a space, punctuation or nothing more. */
private const val WORD_END = "(?=[ :;,.!?…()/–—-]|$)"

// These patterns are for names as [asPattern] leaves them: in lower case, with plain spaces.

private val AROUND_THE_BOOK =
    Regex(
        "^(?:the )?(?:(?:opening |end |closing )?credits|dedication|preface|foreword|introduction|afterword|postscript|" +
            "acknowledge?ments?|epigraph|title page|author.s note|about the author|appendix|appendices)$WORD_END|^maps?$",
    )

private val INSIDE_A_STORY =
    [
        """^chapter$WORD_END""",
        """^(?:the )?(?:prologue|epilogue|prelude|interlude)s?$WORD_END""",
        // "Part One", and "Part One Harbour".
        """^(?:part|book) $WRITTEN_NUMBER$WORD_END""",
        // "Night Two", "3: The Ladder", "IV. The Ascent". Not "L.B.'s Catalogue of Moths".
        """^(?:[^ ]+ )?$WRITTEN_NUMBER *(?:[:.] .*)?$""",
        // Numbered interludes: "I-1: The Quarry".
        """^i-$WRITTEN_NUMBER$WORD_END""",
    ].map(::Regex)

/** "7", or "7 The Ladder". */
private val COUNTED = Regex("""^([0-9]+)(?: .*)?$""")

/** What may follow a chapter's number, as in "1—Out" and "1) Out". Not a hyphen: "One-Eyed Tom" has no number. */
private const val NUMBER_END = """(?=[ :;,.!?…()\]"”/–—]|$)"""

private val CHAPTER_NUMBER = Regex("""^(?:chapter )?$WRITTEN_NUMBER$NUMBER_END""")
private val FIRST_CHAPTER = Regex("""^(?:chapter )?(?:1|i|one)$NUMBER_END""")

private fun String.asPattern(): String = withPlainSpaces().trim { it in " \"“”" }.lowercase()

private fun isAroundTheBook(name: String?): Boolean = name != null && AROUND_THE_BOOK.containsMatchIn(name.asPattern())

/** What each of [names] is. A bare number needs the ones before it: "8" after "7" is a chapter, "2209" is a title. */
private fun kindsOf(names: List<String?>): List<NameKind> {
    var count = 0
    return names.map { raw ->
        val name = raw.orEmpty().asPattern()
        val number = COUNTED.find(name)?.run { groupValues[1].toIntOrNull() }
        when {
            number == 1 || number == count + 1 -> {
                count = number
                NameKind.InsideAStory
            }

            number != null -> {
                NameKind.Title
            }

            isAroundTheBook(name) -> {
                NameKind.AroundTheBook
            }

            name.isEmpty() || INSIDE_A_STORY.any { it.containsMatchIn(name) } -> {
                NameKind.InsideAStory
            }

            else -> {
                NameKind.Title
            }
        }
    }
}

/** [names], one per chapter, with only those that start a story left. */
private fun List<Chapter>.storyNamesAmong(names: List<String?>): List<String?> {
    val titles = names.zip(kindsOf(names)) { name, kind -> name.takeIf { kind == NameKind.Title } }
    if (titles.any { it != null }) return titles

    // "Part 1: Tall Men in Paper Hats" is a story when its chapters count from 1 again, and part of a novel otherwise.
    val parts = names.map { name -> name?.takeIf { NUMBER_BEFORE_NAME.containsMatchIn(it.withPlainSpaces()) } }
    val firstNumbers =
        storiesStartingAt(parts).mapNotNull { part ->
            chaptersOf(part).map { it.title.asPattern() }.firstOrNull(CHAPTER_NUMBER::containsMatchIn)
        }
    val countsAgain = firstNumbers.size > 1 && firstNumbers.all(FIRST_CHAPTER::containsMatchIn)
    return if (countsAgain) parts else names.map { null }
}

/**
 * The stories that start where [names] has one. Each runs to the next, or to one of the [headings] that is around the
 * book, and leaves out the chapters around the book at its end. A heading around the book ends no story that goes on
 * after it: the "Introduction" of a story comes before its "Part One".
 */
private fun List<Chapter>.storiesStartingAt(
    names: List<String?>,
    headings: List<String?> = [],
): List<Story> {
    val starts = names.indices.filter { names[it] != null }
    val endings =
        headings.indices.filter { index ->
            val next = (index + 1..headings.lastIndex).find { headings[it] != null && !isAroundTheBook(headings[it]) }
            isAroundTheBook(headings[index]) && (next == null || names[next] != null)
        }
    val ends = starts + endings + size
    return starts.map { start ->
        val next = ends.filter { it > start }.min()
        val last = (next - 1 downTo start + 1).firstOrNull { !isAroundTheBook(this[it].title) } ?: start
        Story(
            name = names[start]?.let(::suggestedPartName).orEmpty(),
            firstChapter = start + 1,
            lastChapter = last + 1,
            durationMs = subList(start, last + 1).sumOf { it.duration },
        )
    }
}

/** These stories without the very short ones, or none when fewer than two are left or they are less than half the book. */
private fun List<Story>.ifCollection(chapters: List<Chapter>): List<Story> {
    val stories = filter { it.durationMs >= SHORTEST_STORY_MS }
    val isMostOfTheBook = stories.sumOf { it.durationMs } * 2 >= chapters.sumOf { it.duration }
    return if (stories.size > 1 && isMostOfTheBook) stories else []
}

/**
 * True when each of [stories] is a single chapter, and they are as short as a novel's or share a name: a novel can call
 * many chapters after the same person. A title read out on its own isn't a chapter.
 */
private fun List<Chapter>.isNovelOf(stories: List<Story>): Boolean {
    if (stories.isEmpty()) return false
    val areChapters = stories.all { story -> chaptersOf(story).count { it.duration >= ONE_MINUTE_MS } <= 1 }
    val middleLength = stories.map { it.durationMs }.sorted()[stories.size / 2]
    val nameRepeats = stories.distinctBy { comparableName(it.name) }.size < stories.size
    return areChapters && (middleLength < NOVEL_CHAPTER_MS || nameRepeats)
}

private fun List<Chapter>.chaptersOf(story: Story): List<Chapter> = subList(story.firstChapter - 1, story.lastChapter)
