package com.calypsan.listenup.web.features.chaptereditor

import com.calypsan.listenup.api.dto.PartOpening
import org.w3c.dom.events.KeyboardEventInit
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.pointerevents.PointerEventInit
import org.w3c.dom.pointerevents.PointerEvent
import com.calypsan.listenup.client.domain.chapter.ChapterAnchor
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorUiState
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import com.calypsan.listenup.client.presentation.chaptereditor.PartSuggestion
import com.calypsan.listenup.client.presentation.chaptereditor.partSuggestion
import com.calypsan.listenup.client.presentation.chaptereditor.DriftPreview
import com.calypsan.listenup.client.presentation.chaptereditor.DriftProposal
import com.calypsan.listenup.client.presentation.chaptereditor.DriftRefusal
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.shell.KeyPriority
import com.calypsan.listenup.web.shell.LocalWindowKeys
import com.calypsan.listenup.web.shell.WindowKeys
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.asList
import org.w3c.dom.events.Event

private val hosts = mutableListOf<HTMLElement>()

/**
 * Disposed after the spec, not merely detached: a composition left running keeps the editor's key handler on the
 * window, where it would answer ← / → for every spec that runs after this one.
 */
private val compositions = mutableListOf<Composition>()

internal fun chapter(
    id: String = "c1",
    title: String = "Chapter One",
    startTime: Long = 0L,
    duration: Long = 60_000L,
) = Chapter(id = id, title = title, duration = duration, startTime = startTime)

/** Three chapters, a minute apart — enough for order, numbering and neighbours to be real. */
internal fun threeChapters() =
    [
        chapter("c1", "The Boy Who Lived", 0L, 60_000L),
        chapter("c2", "The Vanishing Glass", 60_000L, 60_000L),
        chapter("c3", "The Letters from No One", 120_000L, 60_000L),
    ]

@Suppress("LongParameterList")
internal fun editingChapters(
    chapters: List<Chapter> = threeChapters(),
    bookTitle: String = "Philosopher's Stone",
    bookDurationMs: Long = 180_000L,
    selectedChapterId: String? = null,
    isDirty: Boolean = false,
    canUndo: Boolean = false,
    isSaving: Boolean = false,
    changedElsewhere: Boolean = false,
    lockedChapterIds: Set<String> = [],
    drift: ChapterEditorUiState.DriftState? = null,
) = ChapterEditorUiState.Editing(
    bookTitle = bookTitle,
    chapters = chapters,
    bookDurationMs = bookDurationMs,
    selectedChapterId = selectedChapterId,
    isDirty = isDirty,
    canUndo = canUndo,
    isSaving = isSaving,
    changedElsewhere = changedElsewhere,
    lockedChapterIds = lockedChapterIds,
    drift = drift,
)

@Suppress("LongParameterList")
private fun page(
    state: ChapterEditorUiState,
    playheadMs: Long? = null,
    onSelect: (String?) -> Unit = {},
    onNudge: (String, Long) -> Unit = { _, _ -> },
    onSnapToPlayhead: (String, Long) -> Unit = { _, _ -> },
    onRetitle: (String, String) -> Unit = { _, _ -> },
    onRemove: (String) -> Unit = {},
    onAddAt: (Long, String) -> Unit = { _, _ -> },
    onRetime: (String, Long) -> Unit = { _, _ -> },
    onInsertBelow: (String, String) -> Unit = { _, _ -> },
    onPlayFrom: (String) -> Unit = {},
    onToggleLock: (String) -> Unit = {},
    onBeginDrift: () -> Unit = {},
    onPinAnchor: (String, Long) -> Unit = { _, _ -> },
    onApplyDrift: () -> Unit = {},
    onCancelDrift: () -> Unit = {},
    onUndo: () -> Unit = {},
    onSave: () -> Unit = {},
    onLeave: () -> Unit = {},
    problem: String? = null,
    markers: ChapterMarkerCalls = chapterMarkerCalls(),
): HTMLElement {
    val host = document.createElement("div") as HTMLElement
    document.body!!.appendChild(host)
    hosts += host
    compositions +=
        renderComposable(root = host) {
            ChapterEditorPage(
                state = state,
                playheadMs = playheadMs,
                onSelect = onSelect,
                onNudge = onNudge,
                onSnapToPlayhead = onSnapToPlayhead,
                onRetitle = onRetitle,
                onRemove = onRemove,
                onAddAt = onAddAt,
                onRetime = onRetime,
                onInsertBelow = onInsertBelow,
                onPlayFrom = onPlayFrom,
                onToggleLock = onToggleLock,
                onBeginDrift = onBeginDrift,
                onPinAnchor = onPinAnchor,
                onApplyDrift = onApplyDrift,
                onCancelDrift = onCancelDrift,
                onUndo = onUndo,
                onSave = onSave,
                onLeave = onLeave,
                problem = problem,
                markers = markers,
            )
        }
    return host
}

private fun pointer(
    type: String,
    x: Double,
    y: Double,
): PointerEvent =
    PointerEvent(
        type,
        PointerEventInit(pointerId = 7, clientX = x.toInt(), clientY = y.toInt(), bubbles = true, cancelable = true),
    )

private fun key(
    name: String,
    shift: Boolean = false,
): KeyboardEvent = KeyboardEvent("keydown", KeyboardEventInit(key = name, shiftKey = shift, bubbles = true, cancelable = true))

private fun rows(host: HTMLElement) = host.querySelectorAll(".chr").asList().filterIsInstance<HTMLElement>()

/** The control labelled [label] on row [index], or null when that row does not offer one. */
private fun rowAction(
    host: HTMLElement,
    index: Int,
    label: String,
): HTMLButtonElement? =
    rows(host)
        .getOrNull(index)
        ?.querySelectorAll("button")
        ?.asList()
        ?.filterIsInstance<HTMLButtonElement>()
        ?.firstOrNull { it.getAttribute("aria-label") == label }

/** The first marker row's [label] button. */
private fun markerButton(
    host: HTMLElement,
    label: String,
): HTMLButtonElement =
    markerRows(host)[0]
        .querySelectorAll("button")
        .asList()
        .filterIsInstance<HTMLButtonElement>()
        .first { it.textContent == label }

/** Opens row [index]'s menu and returns its [label] item, or null when the menu does not offer one. */
private suspend fun rowMenuItem(
    host: HTMLElement,
    index: Int,
    label: String,
): HTMLButtonElement? {
    val chapterTitle = rows(host)[index].querySelector(".chr-t")?.textContent.orEmpty()
    rowAction(host, index, "More actions for $chapterTitle").shouldNotBeNull().click()
    awaitFrame()
    return rows(host)[index]
        .querySelectorAll("[role=menuitem]")
        .asList()
        .filterIsInstance<HTMLButtonElement>()
        .firstOrNull { it.textContent?.trim() == label }
}

private fun markerRows(host: HTMLElement) = host.querySelectorAll(".chm").asList().filterIsInstance<HTMLElement>()

/** Three chapters, the middle opening a part and the last opening a book. */
private fun markedChapters() =
    [
        chapter("c1", "Credits", 0L),
        chapter("c2", "Dawn", 60_000L).copy(partTitle = "The First Part"),
        chapter("c3", "Dusk", 120_000L).copy(bookTitle = "Omnibus One"),
    ]

private fun button(
    host: HTMLElement,
    label: String,
): HTMLButtonElement? =
    host
        .querySelectorAll("button")
        .asList()
        .filterIsInstance<HTMLButtonElement>()
        .firstOrNull { it.textContent?.trim() == label }

/** The button whose accessible name is [label] — for icon-only controls with no text. */
private fun labelled(
    host: HTMLElement,
    label: String,
): HTMLButtonElement? =
    host
        .querySelectorAll("button")
        .asList()
        .filterIsInstance<HTMLButtonElement>()
        .firstOrNull { it.getAttribute("aria-label") == label }

private fun dialogButton(
    host: HTMLElement,
    label: String,
): HTMLButtonElement? =
    host
        .querySelectorAll("dialog button")
        .asList()
        .filterIsInstance<HTMLButtonElement>()
        .firstOrNull { it.textContent?.trim() == label }

/**
 * The chapter editor — every boundary in a book, and everything that can be done to one.
 *
 * What these pin: the list alone is sufficient (the spec's own requirement, with the timeline as
 * optional sugar), search narrows without renumbering, the playhead is offered only when it belongs
 * to this book, a refused save says which row is wrong and stays on screen, and the guided drift
 * flow is a proposal that moves nothing until it is applied.
 */
class ChapterEditorPageTest :
    FunSpec({

        afterSpec {
            compositions.forEach { it.dispose() }
            compositions.clear()
            hosts.forEach { it.remove() }
            hosts.clear()
        }

        test("the header names the book and counts its chapters") {
            val host = page(editingChapters(bookTitle = "Mistborn"))

            host.querySelector(".page-t")?.textContent shouldBe "Edit chapters"
            host.querySelector(".ched-sub")?.textContent shouldContain "Mistborn · 3 chapters"
        }

        test("a book of one chapter is said to have one") {
            val host = page(editingChapters(chapters = threeChapters().take(1), bookTitle = "The Long Orbit"))

            host.querySelector(".ched-sub")?.textContent shouldContain "The Long Orbit · 1 chapter"
            host.querySelector(".ched-sub")?.textContent.orEmpty() shouldNotContain "1 chapters"
            host.querySelector(".ctl-lane")?.getAttribute("aria-label") shouldBe "Chapter timeline showing 1 chapter"
        }

        test("the header leaves out a count of nothing, when every chapter is shown as a part's header") {
            val chapters = threeChapters().map { it.copy(partTitle = it.title) }
            val host = page(editingChapters(chapters = chapters, bookTitle = "The Long Orbit"))

            host.querySelector(".ched-sub")?.textContent shouldBe "The Long Orbit"
        }

        test("every chapter is a row, in order, with its start time") {
            val host = page(editingChapters())

            rows(host).map { it.querySelector(".chr-t")?.textContent } shouldContainExactly
                ["The Boy Who Lived", "The Vanishing Glass", "The Letters from No One"]
            rows(host).map { it.querySelector(".chr-n")?.textContent } shouldContainExactly ["1", "2", "3"]
            rows(host)[1].querySelector(".chr-at")?.textContent shouldBe "0:01:00.0"
        }

        test("a chapter shown as its part's header keeps its row and its tools, with a merge mark for its number") {
            val chapters = markedChapters().map { if (it.id == "c2") it.copy(title = "The First Part") else it }
            val host = page(editingChapters(chapters = chapters))

            host.querySelector(".ched-sub")?.textContent shouldContain "2 chapters"
            rows(host).map { it.querySelector(".chr-n")?.textContent } shouldContainExactly ["1", "Merged into the part’s header", "1"]
            rows(host).map { it.querySelectorAll(".chr-n svg").length } shouldContainExactly [0, 1, 0]
            rows(host).map { it.querySelectorAll(".chr-acts button").length }.distinct().size shouldBe 1
        }

        // ⛔ Numbering travels with the chapter, not with its position in whatever list is on
        // screen. Numbering the visible rows would relabel chapter 3 as chapter 1 the moment
        // someone typed.
        test("search narrows the list without renumbering it") {
            val host = page(editingChapters())

            val search = host.querySelector("#ched-search") as HTMLInputElement
            search.value = "Letters"
            search.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            rows(host).map { it.querySelector(".chr-t")?.textContent } shouldContainExactly
                ["The Letters from No One"]
            rows(host).single().querySelector(".chr-n")?.textContent shouldBe "3"
        }

        // ⛔ The number is the point of search on a 311-chapter book: "3" must find chapter 3, not
        // every row whose title happens to contain a 3. Compose has matched on the number since the
        // editor shipped; the browser did not, and a reader typing a number got nothing.
        test("typing a chapter's number finds that chapter") {
            // ⛔ Titles with no digits in them, for the reason the next spec spells out.
            val many = (1..5).map { chapter("c$it", numberless(it), (it - 1) * 60_000L, 60_000L) }
            val host = page(editingChapters(chapters = many, bookDurationMs = 300_000L))

            val search = host.querySelector("#ched-search") as HTMLInputElement
            search.value = "3"
            search.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            rows(host).map { it.querySelector(".chr-n")?.textContent } shouldContainExactly ["3"]
        }

        // ⛔ The titles carry NO digits. With "Chapter 13" as a title, a number match and a title
        // match are indistinguishable, and this spec would pass on the title alone — proving
        // nothing about the number path it exists to pin.
        test("a number match is exact, not a substring of the number") {
            val many = (1..20).map { chapter("c$it", numberless(it), (it - 1) * 60_000L, 60_000L) }
            val host = page(editingChapters(chapters = many, bookDurationMs = 1_200_000L))

            val search = host.querySelector("#ched-search") as HTMLInputElement
            search.value = "1"
            search.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            // Chapter 1 only — never 10 through 19, whose numbers merely start with a 1.
            rows(host).map { it.querySelector(".chr-n")?.textContent } shouldContainExactly ["1"]
        }

        test("a search that matches nothing says so, and says what was searched for") {
            val host = page(editingChapters())

            val search = host.querySelector("#ched-search") as HTMLInputElement
            search.value = "Elantris"
            search.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            rows(host).shouldBeEmptyList()
            host.querySelector(".empty-line")?.textContent shouldBe "No chapters match “Elantris”."
        }

        test("selecting a row reports it, and the row says it is selected") {
            val selected = mutableListOf<String?>()
            val host = page(editingChapters(selectedChapterId = "c2"), onSelect = { selected += it })

            rows(host).map { it.getAttribute("aria-current") } shouldContainExactly ["false", "true", "false"]

            rows(host)[0].click()
            awaitFrame()

            selected shouldContainExactly ["c1"]
        }

        test("a row's title is the keyboard's way to select it") {
            // ⛔ Selection rode a click on the row's body alone, so a keyboard reader could press
            // every control in a row except the one that chooses it.
            val selected = mutableListOf<String?>()
            val host = page(editingChapters(selectedChapterId = "c2"), onSelect = { selected += it })

            val titles = rows(host).map { it.querySelector(".chr-t") as HTMLElement }
            titles.map { it.tagName } shouldContainExactly ["BUTTON", "BUTTON", "BUTTON"]
            titles.map { it.getAttribute("type") } shouldContainExactly ["button", "button", "button"]
            titles.map { it.getAttribute("aria-current") } shouldContainExactly ["false", "true", "false"]

            titles[2].click()
            awaitFrame()

            // Once: the row's own click handler must not report it a second time.
            selected shouldContainExactly ["c3"]
        }

        test("nudging moves a boundary a second in the direction pressed") {
            val nudges = mutableListOf<Pair<String, Long>>()
            val host = page(editingChapters(), onNudge = { id, delta -> nudges += id to delta })

            rowAction(host, 1, "Nudge back").shouldNotBeNull().click()
            rowAction(host, 1, "Nudge forward").shouldNotBeNull().click()
            awaitFrame()

            nudges shouldContainExactly ["c2" to -1_000L, "c2" to 1_000L]
        }

        // ⛔ Pressing a row's own control must not also select the row. Without stopPropagation the
        // row's click handler fires too, and Delete moves the selection onto the row being deleted.
        test("a row's controls act without also selecting the row") {
            val selected = mutableListOf<String?>()
            val nudges = mutableListOf<Pair<String, Long>>()
            val host =
                page(
                    editingChapters(),
                    onSelect = { selected += it },
                    onNudge = { id, delta -> nudges += id to delta },
                )

            rowAction(host, 2, "Nudge forward").shouldNotBeNull().click()
            awaitFrame()

            nudges shouldContainExactly ["c3" to 1_000L]
            selected shouldContainExactly []
        }

        // ⛔ Absent, not disabled. A position borrowed from a different book would write a number
        // from somewhere else entirely, so with no playhead for THIS book there is no control.
        test("nothing offers the playhead when this book is not the one playing") {
            val host = page(editingChapters(), playheadMs = null)

            rowAction(host, 0, "Set start at playhead").shouldBeNull()
            button(host, "Add chapter at playhead").shouldBeNull()
        }

        test("the playhead can be taken as a boundary's start when this book is playing") {
            val snaps = mutableListOf<Pair<String, Long>>()
            val host = page(editingChapters(), playheadMs = 61_500L, onSnapToPlayhead = { id, at -> snaps += id to at })

            rowAction(host, 2, "Set start at playhead").shouldNotBeNull().click()
            awaitFrame()

            snaps shouldContainExactly ["c3" to 61_500L]
        }

        test("the row the listener is inside is marked, and only that one") {
            val host = page(editingChapters(), playheadMs = 61_500L)

            rows(host).map { it.querySelector(".chr-now") != null } shouldContainExactly [false, true, false]
        }

        test("a lock reads as state, not as a button that did nothing") {
            val toggled = mutableListOf<String>()
            val host = page(editingChapters(lockedChapterIds = setOf("c2")), onToggleLock = { toggled += it })

            rowAction(host, 0, "Lock chapter").shouldNotBeNull()
            rowAction(host, 1, "Unlock chapter").shouldNotBeNull().getAttribute("aria-pressed") shouldBe "true"
            rowAction(host, 0, "Lock chapter").shouldNotBeNull().getAttribute("aria-pressed") shouldBe "false"

            rowAction(host, 1, "Unlock chapter").shouldNotBeNull().click()
            awaitFrame()

            toggled shouldContainExactly ["c2"]
        }

        // Spec 7.4: "precise time (tap to type to the ms)". The time is its own control.
        test("the start time opens an exact-time field, and a typed time retimes the boundary") {
            val retimes = mutableListOf<Pair<String, Long>>()
            val host = page(editingChapters(), onRetime = { id, at -> retimes += id to at })

            rowAction(host, 1, "Edit start time").shouldNotBeNull().click()
            awaitFrame()

            val field = host.querySelector("#ced-chapter-time") as HTMLInputElement
            field.value shouldBe "0:01:00.0"
            field.value = "0:01:02.345"
            field.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            dialogButton(host, "Set").shouldNotBeNull().click()
            awaitFrame()

            retimes shouldContainExactly ["c2" to 62_345L]
        }

        test("something that is not a time is refused where it was typed") {
            val host = page(editingChapters())

            rowAction(host, 1, "Edit start time").shouldNotBeNull().click()
            awaitFrame()
            val field = host.querySelector("#ced-chapter-time") as HTMLInputElement
            field.value = "soon"
            field.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            host.textContent.orEmpty() shouldContain "Type a time like 1:02:03.4."
            dialogButton(host, "Set").shouldNotBeNull().disabled shouldBe true
        }

        test("insert below adds a boundary under the row it was asked on") {
            val inserts = mutableListOf<Pair<String, String>>()
            val host = page(editingChapters(), onInsertBelow = { id, title -> inserts += id to title })

            rowMenuItem(host, 0, "Insert chapter below").shouldNotBeNull().click()
            awaitFrame()

            inserts shouldContainExactly ["c1" to "New chapter"]
        }

        test("play from here is offered only while this book is the one playing") {
            val plays = mutableListOf<String>()
            page(editingChapters(), playheadMs = null).let { idle ->
                rowAction(idle, 0, "Play from here").shouldBeNull()
            }
            val host = page(editingChapters(), playheadMs = 61_500L, onPlayFrom = { plays += it })

            rowAction(host, 2, "Play from here").shouldNotBeNull().click()
            awaitFrame()

            plays shouldContainExactly ["c3"]
        }

        // ---- The timeline (spec §7.3), on the shared TimelineLane the phones use.

        test("the timeline draws every boundary on the lane and the whole book on the minimap") {
            val host = page(editingChapters())

            host.querySelectorAll(".ctl-lane .ctl-mk:not(.ctl-ghost)").length shouldBe 3
            host.querySelectorAll(".ctl-map .ctl-bk").length shouldBe 90
            host.querySelector(".ctl-lane")?.getAttribute("aria-label") shouldBe "Chapter timeline showing 3 chapters"
        }

        // 2026-09-25: Android committed every pointer move as its own edit, so Undo after a drag
        // walked it back a pixel at a time. One drag is one edit, here as there.
        test("dragging a boundary commits once, on release, later for a drag to the right") {
            val retimes = mutableListOf<Pair<String, Long>>()
            val host = page(editingChapters(), onRetime = { id, at -> retimes += id to at })
            val lane = host.querySelector(".ctl-lane") as HTMLElement
            // Aimed from the lane's own box and the boundary's time, not from the marker element:
            // the grab is geometry, and this host is not inside `.luw`, so no stylesheet places it.
            // The whole three-minute book is on screen, so chapter 2's 1:00 is a third of the way.
            val box = lane.getBoundingClientRect()
            val y = box.top + box.height / 2
            var x = box.left + box.width / 3

            lane.dispatchEvent(pointer("pointerdown", x, y))
            repeat(5) {
                x += 4.0
                lane.dispatchEvent(pointer("pointermove", x, y))
            }
            awaitFrame()
            host.querySelector(".ctl-hud").shouldNotBeNull()
            lane.dispatchEvent(pointer("pointerup", x, y))
            awaitFrame()

            retimes.size shouldBe 1
            retimes.single().first shouldBe "c2"
            (retimes.single().second > 60_000L) shouldBe true
            host.querySelector(".ctl-hud").shouldBeNull()
        }

        // Capture can end without a release — the element loses it, the tab is backgrounded, the
        // browser takes the gesture — and then no `pointerup` ever arrives. A drag that waited for
        // one would stay armed, and the next unrelated release would commit it.
        test("a drag whose pointer capture is lost ends there, and commits nothing") {
            val retimes = mutableListOf<Pair<String, Long>>()
            val host = page(editingChapters(), onRetime = { id, at -> retimes += id to at })
            val lane = host.querySelector(".ctl-lane") as HTMLElement
            val box = lane.getBoundingClientRect()
            val y = box.top + box.height / 2
            var x = box.left + box.width / 3

            lane.dispatchEvent(pointer("pointerdown", x, y))
            repeat(5) {
                x += 4.0
                lane.dispatchEvent(pointer("pointermove", x, y))
            }
            awaitFrame()
            host.querySelector(".ctl-hud").shouldNotBeNull()

            lane.dispatchEvent(pointer("lostpointercapture", x, y))
            awaitFrame()
            host.querySelector(".ctl-hud").shouldBeNull()

            lane.dispatchEvent(pointer("pointerup", x, y))
            awaitFrame()
            retimes shouldBe []
        }

        test("the zoom buttons narrow and widen the window the lane shows") {
            val host = page(editingChapters())
            val range = {
                host
                    .querySelectorAll(".ctl-head .ctl-sub")
                    .asList()
                    .last()
                    .textContent
            }
            val before = range()

            labelled(host, "Zoom in").shouldNotBeNull().click()
            awaitFrame()
            val zoomedIn = range()
            labelled(host, "Zoom out").shouldNotBeNull().click()
            awaitFrame()

            (zoomedIn != before) shouldBe true
            range() shouldBe before
        }

        test("the arrow keys nudge the selected boundary, and Shift nudges it finely") {
            val nudges = mutableListOf<Pair<String, Long>>()
            page(editingChapters(selectedChapterId = "c2"), onNudge = { id, by -> nudges += id to by })

            document.body!!.dispatchEvent(key("ArrowRight"))
            document.body!!.dispatchEvent(key("ArrowLeft", shift = true))
            awaitFrame()

            nudges shouldContainExactly ["c2" to 1_000L, "c2" to -100L]
        }

        test("inside the shell's key dispatcher the editor's arrows nudge and never reach the player") {
            val nudges = mutableListOf<Pair<String, Long>>()
            val playerKeys = mutableListOf<String>()
            val keys = WindowKeys()
            val removeListener = keys.install()
            val removePlayer = keys.register(KeyPriority.Player) { event -> playerKeys.add(event.key) }
            val host = document.createElement("div") as HTMLElement
            document.body!!.appendChild(host)
            hosts += host
            compositions +=
                renderComposable(root = host) {
                    CompositionLocalProvider(LocalWindowKeys provides keys) {
                        ChapterEditorPage(
                            state = editingChapters(selectedChapterId = "c2"),
                            playheadMs = null,
                            onSelect = {},
                            onNudge = { id, by -> nudges += id to by },
                            onSnapToPlayhead = { _, _ -> },
                            onRetitle = { _, _ -> },
                            onRemove = {},
                            onAddAt = { _, _ -> },
                            onRetime = { _, _ -> },
                            onInsertBelow = { _, _ -> },
                            onPlayFrom = {},
                            onToggleLock = {},
                            onBeginDrift = {},
                            onPinAnchor = { _, _ -> },
                            onApplyDrift = {},
                            onCancelDrift = {},
                            onUndo = {},
                            onSave = {},
                            onLeave = {},
                            problem = null,
                            markers = chapterMarkerCalls(),
                        )
                    }
                }
            try {
                awaitFrame()
                (document.activeElement as? HTMLElement)?.blur()
                document.body!!.dispatchEvent(key("ArrowLeft"))
                awaitFrame()

                nudges shouldContainExactly ["c2" to -1_000L]
                playerKeys shouldBe []

                // A key the editor does not own still reaches the player.
                document.body!!.dispatchEvent(key(" "))
                playerKeys shouldBe [" "]
            } finally {
                removePlayer()
                removeListener()
            }
        }

        test("the bracket keys step the selection to the neighbouring chapter") {
            val selections = mutableListOf<String?>()
            page(editingChapters(selectedChapterId = "c2"), onSelect = { selections += it })

            document.body!!.dispatchEvent(key("]"))
            document.body!!.dispatchEvent(key("["))
            awaitFrame()

            selections shouldContainExactly ["c3", "c1"]
        }

        test("renaming opens on the chapter's current title and reports the new one") {
            val renames = mutableListOf<Pair<String, String>>()
            val host = page(editingChapters(), onRetitle = { id, title -> renames += id to title })

            rowMenuItem(host, 1, "Rename chapter").shouldNotBeNull().click()
            awaitFrame()

            val field = host.querySelector("#ced-chapter-title") as HTMLInputElement
            field.value shouldBe "The Vanishing Glass"
            field.value = "The Vanishing Cabinet"
            field.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            dialogButton(host, "Rename").shouldNotBeNull().click()
            awaitFrame()

            renames shouldContainExactly ["c2" to "The Vanishing Cabinet"]
        }

        // ⛔ Refused here rather than stored and caught at save. The ViewModel refuses it too, but a
        // save that fails three edits later cannot say which edit did it.
        test("a blank title cannot be confirmed") {
            val host = page(editingChapters())

            rowMenuItem(host, 0, "Rename chapter").shouldNotBeNull().click()
            awaitFrame()

            val field = host.querySelector("#ced-chapter-title") as HTMLInputElement
            field.value = "   "
            field.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            dialogButton(host, "Rename").shouldNotBeNull().hasAttribute("disabled") shouldBe true
        }

        // ⛔ "Delete" reads as losing audio. It does not: the span joins the chapter before it.
        test("deleting asks first, and says where the span goes") {
            val removed = mutableListOf<String>()
            val host = page(editingChapters(), onRemove = { removed += it })

            rowMenuItem(host, 2, "Delete chapter").shouldNotBeNull().click()
            awaitFrame()

            host.querySelector("dialog")?.textContent.shouldNotBeNull() shouldContain
                "Its span joins the chapter before it. The audio is untouched."
            removed shouldContainExactly []

            dialogButton(host, "Delete").shouldNotBeNull().click()
            awaitFrame()

            removed shouldContainExactly ["c3"]
        }

        test("dismissing the delete confirmation removes nothing") {
            val removed = mutableListOf<String>()
            val host = page(editingChapters(), onRemove = { removed += it })

            rowMenuItem(host, 0, "Delete chapter").shouldNotBeNull().click()
            awaitFrame()
            dialogButton(host, "Cancel").shouldNotBeNull().click()
            awaitFrame()

            removed shouldContainExactly []
        }

        // ── markers ───────────────────────────────────────────────────────────────

        test("a book with no markers draws no marker rows and no offer") {
            val host = page(editingChapters())

            markerRows(host).size shouldBe 0
            host.querySelector(".ched-suggest").shouldBeNull()
        }

        test("a marker is a row above the chapter carrying it, with its actions") {
            val host = page(editingChapters(chapters = markedChapters()))

            markerRows(host).map { it.querySelector(".chm-t")?.textContent } shouldContainExactly
                ["The First Part", "Omnibus One"]
            val list =
                host
                    .querySelector(".ched-list")
                    .shouldNotBeNull()
                    .textContent
                    .orEmpty()
            withClue("it sits directly above the chapter it opens") {
                list.indexOf("The First Part") shouldBeLessThan list.indexOf("Dawn")
                list.indexOf("Credits") shouldBeLessThan list.indexOf("The First Part")
            }
            markerRows(host).map { row -> row.querySelectorAll("button").asList().map { it.textContent?.trim() } } shouldContainExactly
                [["Track below: Automatic", "Rename", "Move", "Remove marker"], ["Rename", "Move", "Remove marker"]]
        }

        test("a part says what became of the track below it, and who decided") {
            val track = chapter("c1", "Part One").copy(partTitle = "Part One")
            val host =
                page(
                    editingChapters(
                        chapters =
                            [
                                track,
                                track.copy(id = "c2", title = "Dawn", partOpening = PartOpening.MERGED),
                                track.copy(id = "c3", partOpening = PartOpening.SEPARATE),
                                track.copy(id = "c4", title = "Dusk"),
                            ],
                    ),
                )

            markerRows(host).map { it.querySelector(".chm-d")?.textContent } shouldContainExactly
                [
                    "Merged with track below · Automatic",
                    "Merged with track below · Set by hand",
                    "Track below kept separate · Set by hand",
                    null,
                ]
        }

        test("the track below is chosen from a menu that shows what is set and says what it does") {
            val chosen = mutableListOf<Pair<String, PartOpening>>()
            val host =
                page(
                    editingChapters(chapters = markedChapters()),
                    markers = chapterMarkerCalls(onChooseTrackBelow = { id, choice -> chosen += id to choice }),
                )

            labelled(host, "Track below: Automatic").shouldNotBeNull().click()
            awaitFrame()
            val menu = host.querySelector(".chm [role=menu]").shouldNotBeNull()
            val items = menu.querySelectorAll("[role=menuitemradio]").asList().filterIsInstance<HTMLButtonElement>()

            items.map { it.textContent?.trim() to it.getAttribute("aria-checked") } shouldContainExactly
                ["Automatic" to "true", "Merge into header" to "false", "Keep as chapter" to "false"]
            val noteId = menu.getAttribute("aria-describedby").shouldNotBeNull()
            menu.querySelector("#$noteId")?.textContent shouldBe
                "Automatic merges when the names match. The track keeps its place. Skipping and the sleep timer still stop at it."

            items[2].click()
            chosen shouldContainExactly ["c2" to PartOpening.SEPARATE]
        }

        test("a track's own menu turns it round: into the part's header, or out of it again") {
            val turned = mutableListOf<String>()
            val merged = markedChapters().map { if (it.id == "c2") it.copy(title = "The First Part") else it }
            val calls = chapterMarkerCalls(onTurnTrackBelow = { turned += it })

            val apart = page(editingChapters(chapters = markedChapters()), markers = calls)
            rowMenuItem(apart, 1, "Merge into part header").shouldNotBeNull().click()
            val together = page(editingChapters(chapters = merged), markers = calls)
            rowMenuItem(together, 1, "Keep as its own chapter").shouldNotBeNull().click()

            turned shouldContainExactly ["c2", "c2"]
            rowMenuItem(apart, 0, "Merge into part header").shouldBeNull()
        }

        test("the merge mark is spoken, since it stands where a number would be read") {
            val host = page(editingChapters(chapters = [chapter("c1", "Part One").copy(partTitle = "Part One")]))

            rows(host)[0].querySelector(".chr-n .sr-only")?.textContent shouldBe "Merged into the part’s header"
        }

        test("the timeline counts nothing when every chapter is shown as a part's header") {
            val host = page(editingChapters(chapters = [chapter("c1", "Part One").copy(partTitle = "Part One")]))

            host.querySelector(".ctl-lane")?.getAttribute("aria-label") shouldBe "Chapter timeline"
        }

        test("a chapter opening both tiers draws the book above the part") {
            val both = [chapter("c1", "Dawn").copy(partTitle = "Part", bookTitle = "Book")]

            markerRows(page(editingChapters(chapters = both))).map { it.querySelector(".chm-t")?.textContent } shouldContainExactly
                ["Book", "Part"]
        }

        test("search is a flat result set, so marker rows step aside") {
            val host = page(editingChapters(chapters = markedChapters()))

            val search = host.querySelector("#ched-search") as HTMLInputElement
            search.value = "Dawn"
            search.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            markerRows(host).size shouldBe 0
        }

        test("Rename opens on the marker's name and reports the new one at its tier") {
            val saves = mutableListOf<List<Any>>()
            val host =
                page(
                    editingChapters(chapters = markedChapters()),
                    markers = chapterMarkerCalls(onSave = { id, tier, title, to -> saves += listOf(id, tier, title, to) }),
                )

            markerRows(host)[1]
                .querySelectorAll("button")
                .asList()
                .filterIsInstance<HTMLButtonElement>()
                .first()
                .click()
            awaitFrame()

            val field = host.querySelector("#ced-marker-name") as HTMLInputElement
            field.value shouldBe "Omnibus One"
            field.value = "Omnibus Two"
            field.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()
            dialogButton(host, "Rename").shouldNotBeNull().click()
            awaitFrame()

            withClue("renamed where it stands") {
                saves shouldContainExactly [["c3", ChapterMarkerTier.Book, "Omnibus Two", "c3"]]
            }
        }

        test("a marker cannot be renamed to nothing") {
            val host = page(editingChapters(chapters = markedChapters()))

            markerButton(host, "Rename").click()
            awaitFrame()
            val field = host.querySelector("#ced-marker-name") as HTMLInputElement
            field.value = "   "
            field.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            dialogButton(host, "Rename").shouldNotBeNull().hasAttribute("disabled") shouldBe true
        }

        test("Move offers only chapters not already opening that tier, and reports the choice") {
            val saves = mutableListOf<List<Any>>()
            val host =
                page(
                    editingChapters(chapters = markedChapters()),
                    markers = chapterMarkerCalls(onSave = { id, tier, title, to -> saves += listOf(id, tier, title, to) }),
                )

            markerButton(host, "Move").click()
            awaitFrame()

            val dialog =
                host
                    .querySelector("dialog")
                    .shouldNotBeNull()
                    .textContent
                    .orEmpty()
            dialog shouldContain "Credits"
            dialog shouldContain "Dusk"
            dialog shouldNotContain "Dawn"

            host
                .querySelectorAll("dialog .ched-pick-i")
                .asList()
                .filterIsInstance<HTMLButtonElement>()
                .first { it.textContent.orEmpty().contains("Dusk") }
                .click()
            awaitFrame()

            withClue("moved under the name it has") {
                saves shouldContainExactly [["c2", ChapterMarkerTier.Part, "The First Part", "c3"]]
            }
            host.querySelector("dialog").shouldBeNull()
        }

        test("Remove marker removes at once: Undo is the way back, not a confirmation") {
            val removed = mutableListOf<Pair<String, ChapterMarkerTier>>()
            val host =
                page(
                    editingChapters(chapters = markedChapters()),
                    markers = chapterMarkerCalls(onRemove = { id, tier -> removed += id to tier }),
                )

            markerButton(host, "Remove marker").click()
            awaitFrame()

            removed shouldContainExactly ["c2" to ChapterMarkerTier.Part]
        }

        test("a chapter's menu starts a part or a book, opening on the default name") {
            val started = mutableListOf<List<Any>>()
            val host =
                page(
                    editingChapters(),
                    markers = chapterMarkerCalls(onStart = { id, tier, title -> started += listOf(id, tier, title) }),
                )

            rowMenuItem(host, 1, "Start a part here").shouldNotBeNull().click()
            awaitFrame()
            (host.querySelector("#ced-marker-name") as HTMLInputElement).value shouldBe "Part 1"
            dialogButton(host, "Start part").shouldNotBeNull().click()
            awaitFrame()

            rowMenuItem(host, 2, "Start a book here").shouldNotBeNull().click()
            awaitFrame()
            dialogButton(host, "Start book").shouldNotBeNull().click()
            awaitFrame()

            started shouldContainExactly
                [["c2", ChapterMarkerTier.Part, "Part 1"], ["c3", ChapterMarkerTier.Book, "Book 1"]]
        }

        test("cancelling a new marker writes nothing") {
            val started = mutableListOf<String>()
            val host =
                page(editingChapters(), markers = chapterMarkerCalls(onStart = { id, _, _ -> started += id }))

            rowMenuItem(host, 1, "Start a part here").shouldNotBeNull().click()
            awaitFrame()
            dialogButton(host, "Cancel").shouldNotBeNull().click()
            awaitFrame()

            started shouldContainExactly []
        }

        test("a chapter already opening a tier is not offered that tier again") {
            val host = page(editingChapters(chapters = markedChapters()))

            rowMenuItem(host, 1, "Start a part here").shouldBeNull()
            rowMenuItem(host, 2, "Start a part here").shouldNotBeNull()
        }

        // ⛔ In the browser, not only on the JVM: Kotlin/JS `Regex.matches` takes the first alternative
        // that matches and then checks the end, so an alternative that can match nothing hides every
        // one after it. No sharedLogic lane runs on JS, which is why this lives here.
        [
            ["Part One", "Part Two"],
            ["Part Ten", "Part Twenty-One"],
            ["Part I", "Part II"],
            ["Part 1", "Part 2"],
        ].forEach { titles ->
            test("a book with $titles earns the offer in the browser") {
                val chapters = titles.mapIndexed { i, title -> chapter("c$i", title, i * 60_000L) }

                val host = page(editingChapters(chapters = chapters).copy(partSuggestion = chapters.partSuggestion()))

                host
                    .querySelector(".ched-suggest")
                    .shouldNotBeNull()
                    .textContent
                    .orEmpty() shouldContain
                    "2 chapters look like parts"
            }
        }

        test("the offer steps aside during search, as it does on Android and iOS") {
            val host =
                page(editingChapters().copy(partSuggestion = PartSuggestion(["Part I", "Part II"])))

            val search = host.querySelector("#ched-search") as HTMLInputElement
            search.value = "Glass"
            search.dispatchEvent(Event("input", EventInit(bubbles = true)))
            awaitFrame()

            host.querySelector(".ched-suggest").shouldBeNull()
        }

        test("choosing from a row's menu does not also select the row") {
            val selections = mutableListOf<String?>()
            val host = page(editingChapters(), onSelect = { selections += it })

            rowMenuItem(host, 1, "Rename chapter").shouldNotBeNull().click()
            awaitFrame()

            selections shouldContainExactly []
        }

        test("the offer names what it would mark, and takes its answer in place") {
            val answers = mutableListOf<String>()
            val host =
                page(
                    editingChapters().copy(partSuggestion = PartSuggestion(["Part I", "Part II", "Part III"])),
                    markers =
                        chapterMarkerCalls(
                            onAcceptSuggestion = { answers += "accept" },
                            onDismissSuggestion = { answers += "dismiss" },
                        ),
                )

            val strip =
                host
                    .querySelector(".ched-suggest")
                    .shouldNotBeNull()
                    .textContent
                    .orEmpty()
            strip shouldContain "3 chapters look like parts"
            strip shouldContain "Part I, Part II and Part III. Each becomes its part’s header and plays from there."

            button(host, "Use as parts").shouldNotBeNull().click()
            button(host, "Not now").shouldNotBeNull().click()

            answers shouldContainExactly ["accept", "dismiss"]
        }

        test("Save is disabled until something changes, and says so while it is in flight") {
            button(page(editingChapters(isDirty = false)), "Save chapters")
                .shouldNotBeNull()
                .hasAttribute("disabled") shouldBe true
            button(page(editingChapters(isDirty = true)), "Save chapters")
                .shouldNotBeNull()
                .hasAttribute("disabled") shouldBe false

            val saving = page(editingChapters(isDirty = true, isSaving = true))
            saving.querySelector(".ched-status")?.textContent shouldBe "Saving…"
            button(saving, "Save chapters").shouldNotBeNull().hasAttribute("disabled") shouldBe true
        }

        test("an unsaved draft says so") {
            page(editingChapters(isDirty = true)).querySelector(".ched-status")?.textContent shouldBe "Unsaved"
            page(editingChapters(isDirty = false)).querySelector(".ched-status").shouldBeNull()
        }

        test("Undo is offered only when there is something to step back to") {
            button(page(editingChapters(canUndo = false)), "Undo").shouldNotBeNull().hasAttribute("disabled") shouldBe true
            button(page(editingChapters(canUndo = true)), "Undo").shouldNotBeNull().hasAttribute("disabled") shouldBe false
        }

        test("a set changed on another device is announced, and says the edits are kept") {
            val host = page(editingChapters(changedElsewhere = true))

            val banner = host.querySelector(".ched-elsewhere").shouldNotBeNull()
            banner.getAttribute("role") shouldBe "status"
            banner.getAttribute("aria-live") shouldBe "polite"
            banner.textContent.shouldNotBeNull() shouldContain "Your edits are kept. Review before saving."
        }

        // ⛔ role=alert and it stays put. A refused save means nothing left the device and a
        // specific row needs fixing — a message that fades takes the row number with it.
        test("a refused save says which row is wrong, and does not fade") {
            val host = page(editingChapters(), problem = "Chapter 2 needs a title.")

            val alert = host.querySelector(".ched-problem").shouldNotBeNull()
            alert.getAttribute("role") shouldBe "alert"
            alert.textContent shouldBe "Chapter 2 needs a title."
        }

        test("a book that was never chaptered offers a first boundary rather than a dead end") {
            val added = mutableListOf<Pair<Long, String>>()
            val host =
                page(
                    editingChapters(chapters = []),
                    playheadMs = 12_000L,
                    onAddAt = { at, title -> added += at to title },
                )

            host.querySelector(".empty.is-inset").shouldNotBeNull()
            button(host, "Add first chapter at playhead").shouldNotBeNull().click()
            awaitFrame()

            added shouldContainExactly [12_000L to "New chapter"]
        }

        test("an unchaptered book with nothing playing says how to place the first boundary") {
            val host = page(editingChapters(chapters = []), playheadMs = null)

            button(host, "Add first chapter at playhead").shouldBeNull()
            host.querySelector(".empty-line")?.textContent shouldBe "Play this book to place the first boundary."
        }

        test("a page still loading draws nothing it does not know yet") {
            val host = page(ChapterEditorUiState.Loading)

            host.querySelector(".ched-skel").shouldNotBeNull()
            rows(host).shouldBeEmptyList()
        }

        test("a book that cannot be loaded says so, and offers the way back") {
            val leaves = mutableListOf<Unit>()
            val host = page(ChapterEditorUiState.Error("That book is gone."), onLeave = { leaves += Unit })

            host.querySelector(".empty")?.textContent.shouldNotBeNull() shouldContain "That book is gone."
            button(host, "Back to the book").shouldNotBeNull().click()
            awaitFrame()

            leaves.size shouldBe 1
        }

        // ⛔ Nothing to interpolate between on an empty or single-chapter book.
        test("Fix drift is refused on a book with nothing to interpolate across") {
            button(page(editingChapters(chapters = threeChapters().take(1))), "Fix drift")
                .shouldNotBeNull()
                .hasAttribute("disabled") shouldBe true
            button(page(editingChapters()), "Fix drift").shouldNotBeNull().hasAttribute("disabled") shouldBe false
        }

        test("Fix drift opens the flow") {
            val begins = mutableListOf<Unit>()
            val host = page(editingChapters(), onBeginDrift = { begins += Unit })

            button(host, "Fix drift").shouldNotBeNull().click()
            awaitFrame()

            begins.size shouldBe 1
        }

        test("the drift flow cannot be re-opened while it is already open") {
            val host = page(editingChapters(drift = ChapterEditorUiState.DriftState()))

            button(host, "Fix drift").shouldNotBeNull().hasAttribute("disabled") shouldBe true
        }

        // ⛔ Two separate prerequisites, named separately. One message covering both would leave
        // the reader guessing which half they are missing.
        test("pinning says which of the two things it is still missing") {
            page(editingChapters(drift = ChapterEditorUiState.DriftState()), playheadMs = 1_000L)
                .querySelector(".drift-need")
                ?.textContent shouldBe "Choose a chapter in the list, play to where you hear it start, then pin."

            page(
                editingChapters(selectedChapterId = "c2", drift = ChapterEditorUiState.DriftState()),
                playheadMs = null,
            ).querySelector(".drift-need")
                ?.textContent shouldBe "Play the book to the spot you can hear, then pin."
        }

        test("pinning reports the selected chapter at the playhead") {
            val pins = mutableListOf<Pair<String, Long>>()
            val host =
                page(
                    editingChapters(selectedChapterId = "c2", drift = ChapterEditorUiState.DriftState()),
                    playheadMs = 58_200L,
                    onPinAnchor = { id, at -> pins += id to at },
                )

            button(host, "Pin first anchor at playhead").shouldNotBeNull().click()
            awaitFrame()

            pins shouldContainExactly ["c2" to 58_200L]
        }

        test("the second pin asks for the second anchor, and both are named by their number") {
            val host =
                page(
                    editingChapters(
                        selectedChapterId = "c3",
                        drift =
                            ChapterEditorUiState.DriftState(
                                proposal = DriftProposal(first = ChapterAnchor("c1", 2_000L)),
                            ),
                    ),
                    playheadMs = 121_000L,
                )

            button(host, "Pin second anchor at playhead").shouldNotBeNull()
            host.querySelectorAll(".drift-slot-v").asList().map { it.textContent } shouldContainExactly
                ["Chapter 1 · 0:00:02.0", "Not pinned"]
        }

        // ⛔ Nothing moves until Apply. The summary describes a proposal.
        test("the preview says how many boundaries move and how far the drift spreads") {
            val host =
                page(
                    editingChapters(
                        drift =
                            ChapterEditorUiState.DriftState(
                                proposal = DriftProposal(first = ChapterAnchor("c1", 0L)),
                                preview =
                                    DriftPreview.Ready(
                                        corrected = threeChapters(),
                                        affectedCount = 311,
                                        firstOffsetMs = 0L,
                                        lastOffsetMs = 42_000L,
                                    ),
                            ),
                    ),
                )

            host.querySelector(".drift-sum")?.textContent shouldBe
                "311 boundaries move. Drift spreads +0:42.0 across the book."
        }

        // A single anchor is the degenerate case — a constant shift — and quoting a spread of zero
        // would read as "this changes nothing" for a correction that moves every boundary.
        test("a constant shift is quoted as one number, not as a spread of nothing") {
            val host =
                page(
                    editingChapters(
                        drift =
                            ChapterEditorUiState.DriftState(
                                proposal = DriftProposal(first = ChapterAnchor("c1", 0L)),
                                preview =
                                    DriftPreview.Ready(
                                        corrected = threeChapters(),
                                        affectedCount = 311,
                                        firstOffsetMs = 3_000L,
                                        lastOffsetMs = 3_000L,
                                    ),
                            ),
                    ),
                )

            host.querySelector(".drift-sum")?.textContent shouldBe "311 boundaries move by +0:03.0."
        }

        // ⛔ A sentence, not a greyed-out button. A mis-set anchor is the likeliest mistake here,
        // and "Apply is disabled" says nothing about which of the two is wrong.
        test("a refused proposal says why, and cannot be applied") {
            val host =
                page(
                    editingChapters(
                        drift =
                            ChapterEditorUiState.DriftState(
                                proposal = DriftProposal(first = ChapterAnchor("c1", 0L)),
                                preview = DriftPreview.Refused(DriftRefusal.InvertedAnchors),
                            ),
                    ),
                )

            val refusal = host.querySelector(".drift-refused").shouldNotBeNull()
            refusal.getAttribute("role") shouldBe "alert"
            refusal.textContent shouldContain "Audio does not run backwards"
            button(host, "Apply correction").shouldNotBeNull().hasAttribute("disabled") shouldBe true
        }

        test("Apply is refused until there is a preview to apply") {
            val host = page(editingChapters(drift = ChapterEditorUiState.DriftState()))

            button(host, "Apply correction").shouldNotBeNull().hasAttribute("disabled") shouldBe true
        }

        test("a ready proposal can be applied, and the flow can be abandoned instead") {
            val applied = mutableListOf<Unit>()
            val cancelled = mutableListOf<Unit>()
            val ready =
                ChapterEditorUiState.DriftState(
                    proposal = DriftProposal(first = ChapterAnchor("c1", 0L)),
                    preview =
                        DriftPreview.Ready(
                            corrected = threeChapters(),
                            affectedCount = 3,
                            firstOffsetMs = 0L,
                            lastOffsetMs = 1_000L,
                        ),
                )

            val applyHost = page(editingChapters(drift = ready), onApplyDrift = { applied += Unit })
            button(applyHost, "Apply correction").shouldNotBeNull().click()
            awaitFrame()
            applied.size shouldBe 1

            val cancelHost = page(editingChapters(drift = ready), onCancelDrift = { cancelled += Unit })
            button(cancelHost, "Cancel").shouldNotBeNull().click()
            awaitFrame()
            cancelled.size shouldBe 1
        }
    })

private fun List<HTMLElement>.shouldBeEmptyList() {
    size shouldBe 0
}

/** A title with no digits anywhere in it, so a number search cannot match it by accident. */
private fun numberless(n: Int): String =
    [
        "The Boy Who Lived",
        "The Vanishing Glass",
        "The Letters from No One",
        "Keeper of the Keys",
        "Diagon Alley",
        "The Journey from Platform",
        "The Sorting Hat",
        "The Potions Master",
        "The Midnight Duel",
        "Hallowe'en",
        "Quidditch",
        "The Mirror of Erised",
        "Nicolas Flamel",
        "Norbert the Ridgeback",
        "The Forbidden Forest",
        "Through the Trapdoor",
        "The Man with Two Faces",
        "Dobby's Warning",
        "The Burrow",
        "The Whomping Willow",
    ][(n - 1) % 20]
