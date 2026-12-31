package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.NoCoverThemes
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.features.nowplaying.NowPlayingPage
import com.calypsan.listenup.web.features.nowplaying.loadedPlayerState
import com.calypsan.listenup.web.features.nowplaying.nowPlayingActions
import com.calypsan.listenup.web.features.nowplaying.playerProgress
import com.calypsan.listenup.web.features.nowplaying.testTransportBar
import com.calypsan.listenup.web.features.sync.DeadLetterNotice
import com.calypsan.listenup.web.features.sync.failedOp
import com.calypsan.listenup.web.shell.NavEntry
import com.calypsan.listenup.web.shell.NavSection
import com.calypsan.listenup.web.shell.Shell
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import org.jetbrains.compose.web.css.height
import org.jetbrains.compose.web.css.px
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Text

private const val DESKTOP = 1280

/** Taller than any window here, so the page scrolls and what it docks is stuck to its foot. */
private const val TALL_PAGE_PX = 2_000

/** What pages keep at the foot of the window while they scroll: Save, Apply, a match's receipt. */
private val DOCKED = ["perm-bar", "bmx-apply", "bmx-receipt"]

/**
 * A toast with an offer on it, or a failure, stays until it is answered, so it must not stay on top of anything: the
 * player, what a page docks at its foot, and the page's end are all clear of it, in the real shell and sheet.
 */
class ToastRoomTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        suspend fun ViewportFrame.offerUndo(toasts: ToastQueue): ViewportFrame {
            val _ = toasts.show("Playing from Ch 14 · 0:31", ToastTone.Notice, ToastAction("Undo") {})
            awaitFonts()
            repeat(3) { awaitFrame() }
            return this
        }

        [PHONE, DESKTOP].forEach { width ->
            [true, false].forEach { isPlayerUp ->
                val place = "at ${width}px ${if (isPlayerUp) "over" else "without"} the player"

                DOCKED.forEach { docked ->
                    test("$place, a standing toast covers neither the player nor a page's .$docked") {
                        val toasts = ToastQueue()
                        val frame =
                            frames.mount(width) {
                                TallPage(isPlayerUp) { Div(attrs = { classes(docked) }) { Text("Save changes") } }
                                ToastHost(toasts)
                            }
                        frame.offerUndo(toasts)

                        val toast = frame.rect(frame.find(".toast"))
                        frame.rect(frame.find(".$docked")).bottom shouldBeLessThanOrEqual toast.top
                        if (isPlayerUp) toast.bottom shouldBeLessThanOrEqual frame.rect(frame.find(".tport")).top
                    }
                }

                test("$place, a page scrolls to its end clear of a standing toast") {
                    val toasts = ToastQueue()
                    val frame =
                        frames.mount(width) {
                            TallPage(isPlayerUp) { Div(attrs = { classes("the-end") }) { Text("The end") } }
                            ToastHost(toasts)
                        }
                    frame.offerUndo(toasts)
                    frame.find(".shell-main").run { scrollTop = scrollHeight.toDouble() }

                    frame.rect(frame.find(".the-end")).bottom shouldBeLessThanOrEqual frame.rect(frame.find(".toast")).top
                }
            }
        }

        [PHONE, DESKTOP].forEach { width ->
            [true, false].forEach { isPlayerUp ->
                val place = "at ${width}px ${if (isPlayerUp) "over" else "without"} the player"

                test("$place, a refused change is told at once however long the page, clear of all that stands there") {
                    val toasts = ToastQueue()
                    val frame =
                        frames.mount(width) {
                            TallPage(
                                isPlayerUp = isPlayerUp,
                                notice = {
                                    DeadLetterNotice(
                                        failed = [failedOp()],
                                        onRetry = {},
                                        onDismiss = {},
                                        onRetryAll = {},
                                        onDismissAll = {},
                                    )
                                },
                            ) { Div(attrs = { classes("perm-bar") }) { Text("Save changes") } }
                            ToastHost(toasts)
                        }
                    frame.offerUndo(toasts)

                    val notice = frame.rect(frame.find(".dlq"))
                    withClue("in sight") { notice.bottom shouldBeLessThanOrEqual frame.height.toDouble() }
                    if (isPlayerUp) notice.bottom shouldBeLessThanOrEqual frame.rect(frame.find(".tport")).top
                    frame.rect(frame.find(".toast")).bottom shouldBeLessThanOrEqual notice.top
                    frame.rect(frame.find(".perm-bar")).bottom shouldBeLessThanOrEqual notice.top
                }
            }
        }

        test("on a phone, Now Playing keeps its controls clear of a standing toast") {
            val toasts = ToastQueue()
            val frame =
                frames.mount(PHONE, height = 844) {
                    Shell(sections = [NavSection([NavEntry("library", "Library", WebIcon.Book)])], active = "", immersive = true) {
                        Div(attrs = { classes("page-body") }) {
                            CompositionLocalProvider(LocalCoverThemes provides NoCoverThemes) {
                                NowPlayingPage(loadedPlayerState(), playerProgress(), nowPlayingActions())
                            }
                        }
                        // As in the app: out of sight here, but still on the page.
                        testTransportBar(state = loadedPlayerState(), progress = playerProgress())
                    }
                    ToastHost(toasts)
                }
            frame.offerUndo(toasts)

            val main = frame.find(".shell-main")
            main.scrollTop = main.scrollHeight.toDouble()
            val toast = frame.rect(frame.find(".toast"))
            withClue("room left under the toast") { frame.height - toast.bottom shouldBeLessThanOrEqual 12.5 }
            frame.findAll(".np-page button, .np-page input").filter { frame.isShown(it) }.forEach { control ->
                withClue(control.outerHTML.take(120)) { frame.rect(control).bottom shouldBeLessThanOrEqual toast.top }
            }
        }
    })

@Composable
private fun TallPage(
    isPlayerUp: Boolean,
    notice: @Composable () -> Unit = {},
    foot: @Composable () -> Unit,
) = InShell {
    Div(attrs = { classes("page-body") }) {
        Div(attrs = { style { height(TALL_PAGE_PX.px) } }) { Text("A long page") }
        foot()
    }
    notice()
    if (isPlayerUp) testTransportBar(state = loadedPlayerState(), progress = playerProgress())
}
