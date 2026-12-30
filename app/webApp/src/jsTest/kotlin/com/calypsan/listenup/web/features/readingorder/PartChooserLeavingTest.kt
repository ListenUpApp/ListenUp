package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.pressRealKey
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.browser.document
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.asList
import org.w3c.dom.events.Event
import org.w3c.dom.events.MouseEvent
import org.w3c.dom.events.MouseEventInit

private const val CLOSE = "chooser:Close"

private const val QUESTION = "Discard your changes?"

private const val PRESSES = 6

private fun OpenEditor.chooser(): HTMLElement = find("dialog.pc-dlg")

private fun OpenEditor.question(): HTMLElement? = findAll("dialog[open]").singleOrNull { QUESTION in it.textContent.orEmpty() }

private fun OpenEditor.answer(words: String): HTMLElement =
    question()!!
        .querySelectorAll("button")
        .asList()
        .first { it.textContent == words }
        .unsafeCast<HTMLElement>()

private fun OpenEditor.story(index: Int): HTMLElement = findAll(".pc-stories [role=checkbox]")[index]

private suspend fun OpenEditor.pickChapter(index: Int) = click(find(".pc-ch[data-chapter='$index']"))

private suspend fun OpenEditor.type(
    field: HTMLElement,
    text: String,
) {
    field.unsafeCast<HTMLInputElement>().value = text
    val _ = field.dispatchEvent(Event("input", EventInit(bubbles = true)))
    settle()
}

private suspend fun OpenEditor.pressClose() = click(find("dialog.pc-dlg [aria-label=Close]"))

/** A mouse event of [type] on [target], at the window's top left corner, which is outside the chooser. */
private suspend fun OpenEditor.mouse(
    type: String,
    target: HTMLElement,
) {
    val _ = target.dispatchEvent(MouseEvent(type, MouseEventInit(bubbles = true, clientX = 2, clientY = 2)))
    settle()
}

private val WAYS_OUT: Map<String, suspend OpenEditor.() -> Unit> =
    mapOf(
        "✕" to { pressClose() },
        "Cancel" to { click(find("dialog.pc-dlg .pc-cancel")) },
        "Escape" to {
            val _ = chooser().dispatchEvent(Event("cancel", EventInit(cancelable = true)))
            settle()
        },
        "a click outside" to {
            mouse("mousedown", chooser())
            mouse("click", chooser())
        },
    )

/** Closing the chapter chooser asks before it loses a choice, and only then. */
class PartChooserLeavingTest :
    FunSpec({
        val frames = ViewportFrames()
        val mounts = MountRegistry()
        afterTest {
            frames.disposeAll()
            mounts.disposeAll()
            (document.activeElement as? HTMLElement)?.blur()
        }

        suspend fun choosing(
            opensWith: PartChooserUiState = LanternCoast.choosing(),
            check: suspend OpenEditor.() -> Unit,
        ) = frames.onEditor(storyEditor(opensWith)) {
            menuItem("Lanterns at Low Tide", "Add part of this book…")
            check()
        }

        /** A part that is in the order already, opened to change it. */
        fun changing(): PartChooserUiState.Chapters {
            val opened = LanternCoast.choosing(PartChooserPurpose.Change)
            val chapters = opened.chapters.map { it.copy(isInPart = it.index in 1..3) }
            return opened.copy(
                chapters = chapters,
                first = chapters[1],
                last = chapters[3],
                name = "The Bell",
                suggestedName = chapters[1].title,
                chapterCount = 3,
                canFinish = true,
            )
        }

        WAYS_OUT.forEach { [way, leave] ->
            test("$way closes a chooser in which nothing was chosen or changed at once") {
                for (opensWith in [LanternCoast.choosing(), changing()]) {
                    choosing(opensWith) {
                        leave()
                        editor.calls.last() shouldBe CLOSE
                        findAll("dialog[open]").shouldBeEmpty()
                    }
                }
            }

            test("$way asks before chosen chapters are lost, and Discard loses them") {
                choosing {
                    pickChapter(1)
                    leave()

                    editor.calls shouldNotContain CLOSE
                    findAll("dialog.pc-dlg[open]").size shouldBe 1
                    val question = question().shouldNotBeNull()
                    question.querySelector(".dlg-p")?.textContent shouldBe "The changes you made here will be lost."
                    click(answer("Discard"))

                    editor.calls.count { it == CLOSE } shouldBe 1
                    findAll("dialog[open]").shouldBeEmpty()
                    awaitFocus { named("Options for Lanterns at Low Tide") }
                }
            }
        }

        test("Cancel in the question goes back to the choice as it was") {
            choosing {
                pickChapter(1)
                pickChapter(3)
                pressClose()
                click(answer("Cancel"))

                question() shouldBe null
                findAll(".pc-ch[aria-selected=true]").size shouldBe 3
                editor.calls shouldNotContain CLOSE
                awaitFocus { find("dialog.pc-dlg [aria-label=Close]") }
            }
        }

        test("a part is changed by another name or other chapters, and not once its name is put back") {
            choosing(changing()) {
                type(find(".pc-name input"), "The Last Bell")
                pressClose()
                click(answer("Cancel"))
                type(find(".pc-name input"), "The Bell")
                pressClose()
                editor.calls.last() shouldBe CLOSE
            }
            choosing(changing()) {
                pickChapter(0)
                pressClose()
                question().shouldNotBeNull()
            }
        }

        test("ticked stories are asked about, until they are ticked as they were") {
            choosing(LanternCoast.choosingStories()) {
                click(story(0))
                pressClose()
                click(answer("Cancel"))
                click(story(0))
                pressClose()
                editor.calls.last() shouldBe CLOSE
            }
        }

        test("Back to the stories loses nothing and asks nothing, and the chapters are still asked about from there") {
            choosing(LanternCoast.choosingStories()) {
                click(findAll(".pc-stories .ro-book").first())
                pickChapter(1)
                click(named("Back"))
                question() shouldBe null
                editor.calls.last() shouldBe "chooser:ChooseStories"

                pressClose()
                question().shouldNotBeNull()
            }
        }

        test("a search and the other end's turn are no choice") {
            choosing {
                type(named("Search chapters"), "salt")
                click(findAll(".pc-end").last())
                pressClose()
                editor.calls.last() shouldBe CLOSE
            }
        }

        test("what is being saved isn't lost") {
            choosing {
                pickChapter(1)
                editor.partChooser.value = (editor.partChooser.value as PartChooserUiState.Chapters).copy(isSaving = true)
                settle()
                pressClose()
                editor.calls.last() shouldBe CLOSE
            }
        }

        test("text selected with the mouse up to outside the chooser is no click outside") {
            choosing {
                mouse("mousedown", named("Search chapters"))
                mouse("click", chooser())
                editor.calls shouldNotContain CLOSE
                findAll("dialog.pc-dlg[open]").size shouldBe 1
            }
        }

        test("each opening of the chooser starts with nothing to lose") {
            choosing {
                pickChapter(1)
                pressClose()
                click(answer("Discard"))
                menuItem("Lanterns at Low Tide", "Add part of this book…")
                pressClose()
                editor.calls.count { it == CLOSE } shouldBe 2
            }
        }

        test("however often Escape is pressed the choice stays, and the question is asked over it") {
            var state by mutableStateOf<PartChooserUiState>(LanternCoast.choosing())
            val asked = mutableListOf<PartChooserEvent>()
            val host = mounts.mount { PartChooserDialog(state) { asked += it } }
            awaitFrame()
            val chapters = LanternCoast.chapters.map { it.copy(isInPart = it.index == 1) }
            state = LanternCoast.choosing().copy(chapters = chapters, first = chapters[1], chapterCount = 1)
            awaitFrame()
            pressRealKey("ArrowDown")

            val isAsking = mutableListOf<Boolean>()
            for (press in 1..PRESSES) {
                pressRealKey("Escape")
                repeat(2) { awaitFrame() }
                val open = host.querySelectorAll("dialog").asList().map { it as HTMLElement }
                withClue("after $press presses: ${open.map { it.textContent }}") {
                    asked.shouldBeEmpty()
                    open.first().matches(":modal").shouldBeTrue()
                    val question = open.drop(1).singleOrNull()
                    isAsking += question != null
                    if (question == null) return@withClue
                    question.matches(":modal").shouldBeTrue()
                    question.contains(document.activeElement).shouldBeTrue()
                    val box = question.getBoundingClientRect()
                    val top = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2)
                    question.contains(top).shouldBeTrue()
                }
            }
            isAsking shouldBe [true, false, true, false, true, false]
        }
    })
