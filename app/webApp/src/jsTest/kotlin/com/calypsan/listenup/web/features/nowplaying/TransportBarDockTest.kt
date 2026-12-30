package com.calypsan.listenup.web.features.nowplaying

import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.TABLET
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.jetbrains.compose.web.css.height
import org.jetbrains.compose.web.css.px
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Text

private const val DESKTOP = 1440
private const val NARROW_DESKTOP = 1024

/** A speed has up to two decimals, so "2.75×" is as wide as one gets. */
private const val LONGEST_SPEED = 2.75f

private const val THREE_HOURS_MS = 10_800_000L

/** An armed timer, whose countdown widens its button. */
private val ARMED = SleepTimerState.Active(SleepTimerMode.Duration(180), THREE_HOURS_MS, THREE_HOURS_MS, startedAt = 0)

/**
 * The bar docked under a page, measured where it lives: the real shell, the real sheet, a real viewport.
 *
 * The bar is a flex item in the content region's column, beside the page. Its own `min-height` replaces the
 * floor a flex item normally keeps at its content's height, so on a page tall enough to scroll the column
 * squeezed the bar down to that minimum and its scrubber row hung out of the bottom of the window. A short
 * page has nothing to squeeze, which is why every spec that mounted the bar on its own stayed green.
 */
class TransportBarDockTest :
    FunSpec({
        val frames = ViewportFrames()

        afterTest { frames.disposeAll() }

        [PHONE, TABLET, NARROW_DESKTOP, DESKTOP].forEach { width ->
            test("at ${width}px under a page taller than the window, the whole bar is inside it") {
                val frame =
                    frames.mount(width) {
                        InShell {
                            Div(attrs = { classes("page-body") }) {
                                Div(attrs = { style { height(4000.px) } }) { Text("A LONG PAGE") }
                            }
                            testTransportBar(state = loadedPlayerState(), progress = playerProgress())
                        }
                    }

                val bar = frame.rect(frame.find(".tport"))
                val outside =
                    frame
                        .findAll(".tport *")
                        .filter { frame.isShown(it) && !it.classList.contains("sr-only") }
                        .filter { frame.rect(it).bottom > bar.bottom + 0.5 }
                        .map { "${it.tagName.lowercase()}.${it.getAttribute("class").orEmpty()}@${frame.rect(it).bottom}" }

                outside.shouldBeEmpty()
                (bar.bottom <= frame.height + 0.5) shouldBe true
            }
        }

        [NARROW_DESKTOP, 1100, 1279, 1280, DESKTOP].forEach { width ->
            test("at ${width}px the bar is one row, whatever it offers") {
                [PlayerPhase.Playing, PlayerPhase.Finished].forEach { phase ->
                    [SleepTimerState.Inactive, ARMED].forEach { timer ->
                        val state =
                            loadedPlayerState(
                                title = "The Long Way Home from the Lighthouse at the End of the World",
                                phase = phase,
                                chapters = chapterRows(3),
                                currentChapterIndex = 1,
                                speed = LONGEST_SPEED,
                                sleepTimer = timer,
                            )
                        val frame = frames.mount(width) { InShell { testTransportBar(state = state, progress = playerProgress()) } }
                        repeat(2) { awaitFrame() }

                        val bar = frame.rect(frame.find(".tport"))
                        val groups =
                            [".tport-body", ".tport-mid", ".tport-settings", ".tport-expand"].map { frame.rect(frame.find(it)) }
                        withClue("$phase, $timer: ${groups.map { "${it.left}–${it.right} at ${it.top}" }}") {
                            groups.forEach { it.top + it.height / 2 shouldBe (bar.top + bar.height / 2).plusOrMinus(1.5) }
                            groups.zipWithNext { left, right -> left.right shouldBeLessThanOrEqual right.left }
                            groups.last().right shouldBeLessThanOrEqual bar.right
                        }
                        [".tport-mid", ".tport-settings"].forEach { group ->
                            val box = frame.rect(frame.find(group))
                            frame.findAll("$group button").map { frame.rect(it) }.forEach { button ->
                                box.left shouldBeLessThanOrEqual button.left + 0.5
                                button.right shouldBeLessThanOrEqual box.right + 0.5
                            }
                        }
                    }
                }
            }
        }
    })
