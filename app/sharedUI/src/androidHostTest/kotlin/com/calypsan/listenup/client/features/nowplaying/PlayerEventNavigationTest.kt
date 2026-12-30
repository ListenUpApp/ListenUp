package com.calypsan.listenup.client.features.nowplaying

import com.calypsan.listenup.client.presentation.player.PlayerEvent
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

/** Pages open under the open player, so one that stayed open would hide the page it leads to. */
class PlayerEventNavigationTest :
    FunSpec({
        fun follow(
            event: PlayerEvent,
            isPlayerOpen: Boolean,
        ): List<String> {
            val steps = mutableListOf<String>()
            PlayerNavigation(
                onNavigateToBook = { steps += "book $it" },
                onNavigateToDocument = { path, title, fromPlayer -> steps += "document $path, $title, $fromPlayer" },
                onOpenSignIn = { steps += "sign in" },
                onOpenInbox = { steps += "inbox" },
            ).follow(
                event = event,
                isPlayerOpen = isPlayerOpen,
                playingTitle = "The Salt Roads",
                closePlayer = { steps += "close" },
            )
            return steps
        }

        context("the open player closes before the page it leads to opens") {
            withData(
                nameFn = { it.second },
                PlayerEvent.OpenSignIn to "sign in",
                PlayerEvent.OpenInbox to "inbox",
                PlayerEvent.NavigateToBook("b1") to "book b1",
                PlayerEvent.OpenDocumentViewer("/a.pdf") to "document /a.pdf, The Salt Roads, true",
            ) { [event, page] -> follow(event, isPlayerOpen = true) shouldBe ["close", page] }
        }

        test("a player that isn't open has nothing to close") {
            follow(PlayerEvent.OpenSignIn, isPlayerOpen = false) shouldBe ["sign in"]
        }
    })
