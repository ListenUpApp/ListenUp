package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.calypsan.listenup.client.presentation.readingorder.ChooserChapterUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import com.calypsan.listenup.web.design.RovingAxis
import com.calypsan.listenup.web.design.focusSibling
import com.calypsan.listenup.web.design.rovingTarget
import com.calypsan.listenup.web.dom.focus
import com.calypsan.listenup.web.dom.focusWithoutScrollingOptions
import org.jetbrains.compose.web.attributes.AttrsScope
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.CENTER
import org.w3c.dom.HTMLElement
import org.w3c.dom.ScrollIntoViewOptions
import org.w3c.dom.ScrollLogicalPosition

/**
 * Where the keyboard is in the list of chapters. The list is one Tab stop: the arrows move through it, Enter or Space
 * chooses.
 */
internal class ChapterCursor(
    startsAt: Int,
) {
    /** The chapter that is the Tab stop, by its place in the book. The search may be hiding it. */
    var at by mutableIntStateOf(startsAt)
        private set

    /** The chapter to bring into view and put focus on, once the list shows it. */
    var landing by mutableStateOf<Int?>(startsAt)
        private set

    var list: HTMLElement? = null

    fun moveTo(index: Int) {
        at = index
    }

    fun landOn(index: Int) {
        at = index
        landing = index
    }

    /** From the search into what it found. */
    fun focusStop() {
        (list?.querySelector("[tabindex='0']") as? HTMLElement)?.focus()
    }

    fun land(index: Int) {
        landing = null
        val row = list?.querySelector("[$CHAPTER_ATTR='$index']") as? HTMLElement ?: return
        if (!row.isWholeIn(list)) row.scrollIntoView(ScrollIntoViewOptions(block = ScrollLogicalPosition.CENTER))
        row.focus(focusWithoutScrollingOptions())
    }
}

/** The cursor, starting on the part's first chapter, else on the book's, and landing once the whole list is there. */
@Composable
internal fun rememberChapterCursor(state: PartChooserUiState.Chapters): ChapterCursor {
    val cursor = remember { ChapterCursor(startsAt = state.first?.index ?: 0) }
    LaunchedEffect(cursor.landing, state.query) {
        val index = cursor.landing ?: return@LaunchedEffect
        if (state.query.isNotEmpty()) return@LaunchedEffect
        // The rows a search had hidden are laid out in this frame.
        withFrameNanos { }
        cursor.land(index)
    }
    return cursor
}

/** The chapters, those chosen joined into one block whose ends say First and Last. */
@Composable
internal fun ChapterList(
    state: PartChooserUiState.Chapters,
    cursor: ChapterCursor,
    onPick: (index: Int) -> Unit,
) {
    val total = rememberLastNumber(state)
    val stop = (state.chapters.firstOrNull { it.index == cursor.at } ?: state.chapters.firstOrNull())?.index
    // The box has the room there is, and the list scrolls inside it however long the book is.
    Div(attrs = { classes("pc-list-box") }) {
        Div(attrs = {
            classes("pc-list")
            attr("role", "listbox")
            attr("aria-label", "Chapters")
            attr("aria-multiselectable", "true")
            ref { element ->
                cursor.list = element
                onDispose { cursor.list = null }
            }
        }) {
            state.chapters.forEachIndexed { position, chapter ->
                key(chapter.index) {
                    ChapterOption(
                        chapter = chapter,
                        end = state.endAt(chapter.index),
                        becomes = state.marker,
                        total = total,
                        attrs = {
                            tabIndex(if (chapter.index == stop) 0 else -1)
                            onFocus { cursor.moveTo(chapter.index) }
                            onKeyDown { event ->
                                rovingTarget(event.key, position, state.chapters.size, RovingAxis.Vertical)?.let {
                                    event.preventDefault()
                                    event.currentTarget.focusSibling(":scope > [role=option]", it)
                                }
                            }
                            onClick { onPick(chapter.index) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ChapterOption(
    chapter: ChooserChapterUi,
    end: PartEnd?,
    becomes: PartEnd,
    total: Int?,
    attrs: AttrsScope<*>.() -> Unit,
) {
    val spoken = chapter.spoken(total)
    Button(attrs = {
        classes("pc-ch")
        if (chapter.isInPart) classes("is-in")
        end?.let { classes(if (it == PartEnd.First) "is-first" else "is-last") }
        attr("type", "button")
        attr("role", "option")
        attr("aria-selected", chapter.isInPart.toString())
        attr("aria-label", if (end == null) spoken else "$spoken ${end.label}.")
        attr("aria-description", becomes.pickLabel)
        attr(CHAPTER_ATTR, chapter.index.toString())
        attrs()
    }) {
        Span(attrs = { classes("pc-ch-k") }) { Text(chapter.number?.toString().orEmpty()) }
        Span(attrs = { classes("pc-ch-t") }) { Text(chapter.title) }
        end?.let { Span(attrs = { classes("pc-ch-end") }) { Text(if (it == PartEnd.First) "First" else "Last") } }
        Span(attrs = { classes("pc-ch-d") }) { Text(shortLength(chapter.durationMs)) }
    }
}

/** The number of the book's last numbered chapter, from when the state last listed them all: a search lists fewer. */
@Composable
private fun rememberLastNumber(state: PartChooserUiState.Chapters): Int? {
    val seen = remember { LastNumber() }
    if (state.query.isEmpty()) seen.value = state.chapters.mapNotNull { it.number }.maxOrNull()
    return seen.value
}

private class LastNumber {
    var value: Int? = null
}

/** Which end of the part the chapter at [index] is; a part of one chapter calls it the first. */
private fun PartChooserUiState.Chapters.endAt(index: Int): PartEnd? =
    when (index) {
        first?.index -> PartEnd.First
        last?.index -> PartEnd.Last
        else -> null
    }

private fun HTMLElement.isWholeIn(box: HTMLElement?): Boolean {
    val outer = box?.getBoundingClientRect() ?: return false
    val inner = getBoundingClientRect()
    return inner.top >= outer.top && inner.bottom <= outer.bottom
}

private const val CHAPTER_ATTR = "data-chapter"
