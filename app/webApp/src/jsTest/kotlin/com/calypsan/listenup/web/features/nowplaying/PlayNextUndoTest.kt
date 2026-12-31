package com.calypsan.listenup.web.features.nowplaying

import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.FinishedInfo
import com.calypsan.listenup.client.presentation.player.PlayerCardAction
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.design.ToastHost
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.features.home.nextStory
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Routes
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.jetbrains.compose.web.dom.Div
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList

private const val WORDS = "Playing Lucky Tom. You were at Ch\u00A05 · 12:40"

/** Play next at the end of a book or of a story can move the listener's place in a collection: the way back follows. */
class PlayNextUndoTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        fun HTMLElement.button(words: String): HTMLElement =
            querySelectorAll("button").asList().map { it as HTMLElement }.first { it.textContent?.trim() == words }

        /** Presses Play next on what [playback] shows, lets it leave a place, and takes that back from another page. */
        suspend fun playsNextAndUndoes(
            playback: OpenPlayback,
            jumps: Channel<UndoableJump>,
            pressed: List<String>,
        ) {
            val queue = ToastQueue()
            var undone = 0
            val [host, router, composition] =
                mountAt("/playing", openPlayback = playback, onActionToast = queue::showAction)
            val toasts = mounts.mount { Div { ToastHost(queue) } }
            try {
                awaitFrame()
                host.button("Play next").click()
                // Read before a frame passes: a browser lets a page start sound only inside the press.
                pressed shouldBe ["next"]

                val _ =
                    jumps.trySend(
                        UndoableJump(WORDS, { true }, { true }, { awaitCancellation() }, letGo = {}, undo = { undone++ }),
                    )
                repeat(2) { awaitFrame() }
                queue.messages.map { it.text } shouldBe [WORDS]

                router.navigate(Routes.home)
                awaitFrame()
                toasts.button("Undo").click()
                awaitFrame()
                undone shouldBe 1
                queue.messages.shouldBeEmpty()
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("Play next at the end of a book starts inside the press, and offers the way back to the place it left") {
            val jumps = Channel<UndoableJump>(Channel.UNLIMITED)
            val pressed = mutableListOf<String>()
            val finished =
                FinishedInfo(
                    finishedAtMs = null,
                    startedAtMs = null,
                    durationMs = WinterTales.CHAPTER_MS,
                    yourHalfStars = null,
                    nextBook = nextStory(),
                )
            val playback =
                fixedPlayback(
                    state = loadedPlayerState(phase = PlayerPhase.Finished, finished = finished),
                    jumps = jumps.receiveAsFlow(),
                    onCardAction = { if (it == PlayerCardAction.PlayNextBook) pressed += "next" },
                )
            playsNextAndUndoes(playback, jumps, pressed)
        }

        test("Play next at the end of a story starts inside the press, and offers the way back to the place it left") {
            val jumps = Channel<UndoableJump>(Channel.UNLIMITED)
            val pressed = mutableListOf<String>()
            val part =
                fixedPartPlayback(
                    state = PlayingPartUiState.Ended(WinterTales.ended()),
                    actions = partActions(onPlayNext = { pressed += "next" }),
                    jumps = jumps.receiveAsFlow(),
                )
            val playback = fixedPlayback(state = WinterTales.book(phase = PlayerPhase.Finished), part = part)
            playsNextAndUndoes(playback, jumps, pressed)
        }

        test("a story that starts without losing a place takes the older way back down, and has none itself") {
            val jumps = Channel<UndoableJump>(Channel.UNLIMITED)
            val queue = ToastQueue()
            var letGo = 0
            val [_, router, composition] =
                mountAt(
                    "/playing",
                    openPlayback = fixedPlayback(state = WinterTales.book(), jumps = jumps.receiveAsFlow()),
                    onActionToast = queue::showAction,
                )

            fun jump(text: String?) =
                UndoableJump(text, { true }, { true }, { awaitCancellation() }, letGo = { letGo++ }, undo = {})
            try {
                awaitFrame()
                val _ = jumps.trySend(jump(WORDS))
                repeat(2) { awaitFrame() }
                queue.messages.map { it.text } shouldBe [WORDS]

                val _ = jumps.trySend(jump(text = null))
                repeat(2) { awaitFrame() }
                queue.messages.shouldBeEmpty()
                letGo shouldBe 1
            } finally {
                composition.dispose()
                router.dispose()
            }
        }
    })
