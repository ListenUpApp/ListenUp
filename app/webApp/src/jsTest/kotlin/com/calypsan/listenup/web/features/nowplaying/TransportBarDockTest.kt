package com.calypsan.listenup.web.features.nowplaying

import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.TABLET
import com.calypsan.listenup.web.ViewportFrames
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.jetbrains.compose.web.css.height
import org.jetbrains.compose.web.css.px
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Text

private const val DESKTOP = 1440
private const val NARROW_DESKTOP = 1024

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

        listOf(PHONE, TABLET, NARROW_DESKTOP, DESKTOP).forEach { width ->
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
    })
