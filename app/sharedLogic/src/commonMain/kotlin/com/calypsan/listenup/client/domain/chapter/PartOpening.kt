package com.calypsan.listenup.client.domain.chapter

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.domain.model.Chapter

/**
 * Whether this chapter is shown as the header of the part it opens, rather than as a row under it. A choice made by hand
 * decides. Without one it is when the chapter has the part's own name: the two lines would say the same thing.
 */
internal fun Chapter.mergesIntoItsPart(): Boolean =
    when (partOpening) {
        PartOpening.AUTOMATIC -> hasItsPartsName()
        PartOpening.MERGED -> partTitle != null
        PartOpening.SEPARATE -> false
    }

/** Whether this chapter and the part it opens have one name, which is what [PartOpening.AUTOMATIC] goes by. */
internal fun Chapter.hasItsPartsName(): Boolean = partTitle?.let { isSameName(title, it) } == true

/**
 * Whether two titles are the same name to someone reading them: capitals, extra spaces, kinds of dash and kinds of
 * quote don't count, and everything else does. "Part 1" is not "Part I", and "Part 1: X" is not "Part 1 - X". A blank
 * title is no name, so it is never the same as another.
 */
internal fun isSameName(
    one: String,
    other: String,
): Boolean = one.isNotBlank() && one.asComparedName() == other.asComparedName()

private fun String.asComparedName(): String =
    buildString {
        for (char in this@asComparedName.trim()) {
            when {
                !char.isWhitespace() -> append(char.plain())
                !endsWith(' ') -> append(' ')
            }
        }
    }.lowercase()

/** This character with every dash as "-" and every curly quote as its straight form. */
private fun Char.plain(): Char =
    when (this) {
        in DASHES -> '-'
        in SINGLE_QUOTES -> '\''
        in DOUBLE_QUOTES -> '"'
        else -> this
    }

/** Hyphen, non-breaking hyphen, figure, en and em dash, horizontal bar, minus, two- and three-em, small and fullwidth. */
private const val DASHES = "\u2010\u2011\u2012\u2013\u2014\u2015\u2212\u2E3A\u2E3B\uFE58\uFE63\uFF0D"

private const val SINGLE_QUOTES = "\u2018\u2019\u201A\u201B"

private const val DOUBLE_QUOTES = "\u201C\u201D\u201E\u201F"
