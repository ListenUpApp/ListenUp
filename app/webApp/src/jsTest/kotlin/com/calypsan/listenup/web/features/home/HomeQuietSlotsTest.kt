package com.calypsan.listenup.web.features.home

import com.calypsan.listenup.client.domain.model.NextInOrder
import com.calypsan.listenup.client.presentation.home.HomeStatsUiState
import com.calypsan.listenup.web.MountRegistry
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.w3c.dom.HTMLElement

private fun HTMLElement.buttonsLabelled(label: String): List<HTMLElement> {
    val buttons = querySelectorAll("button")
    return (0 until buttons.length)
        .map { buttons.item(it) as HTMLElement }
        .filter { it.textContent?.trim() == label }
}

/** Spec §2.3 NothingInProgress and NewListener, and H17, on the web. */
class HomeQuietSlotsTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        test("the candidate plays, and Browse the Library is a second button") {
            var played: String? = null
            var browsed = false
            val host =
                mounts.mount {
                    NothingInProgressSlot(
                        nothingSlot(nextBook("wor")),
                        homeActions(onPlayWholeBook = { played = it }, onOpenLibrary = { browsed = true }),
                    )
                }
            host.textContent.orEmpty() shouldContain "Nothing in progress"
            host.textContent.orEmpty() shouldContain "Next in a series you're reading"
            host.textContent.orEmpty() shouldContain "Read by Michael Kramer & Kate Reading"
            host.textContent.orEmpty() shouldContain "Stormlight Archive, Book 2 · 48h 15m"
            host.buttonsLabelled("Play").single().click()
            host.buttonsLabelled("Browse the Library").single().click()
            played shouldBe "wor"
            browsed shouldBe true
        }

        test("a candidate from a reading order names the order, and keeps its series line") {
            val next = nextBook(order = NextInOrder("Ultimate Read Order", number = 7))
            val host = mounts.mount { NothingInProgressSlot(nothingSlot(next), homeActions()) }

            host.textContent.orEmpty() shouldContain "Next in Ultimate Read Order"
            host.textContent.orEmpty() shouldNotContain "Next in a series you're reading"
            host.textContent.orEmpty() shouldContain "Stormlight Archive, Book 2 · 48h 15m"
        }

        test("a story as the candidate goes by its own name and length, without its book's number, and is what plays") {
            val played = mutableListOf<String>()
            val actions =
                homeActions(
                    onPlayWholeBook = { played += "book $it" },
                    onPlayPart = { played += "story $it" },
                )
            val host = mounts.mount { NothingInProgressSlot(nothingSlot(nextStory()), actions) }

            host.querySelector(".home-hero-t")?.textContent shouldBe "The Ferry"
            val lines = host.querySelectorAll(".home-hero-n")
            (0 until lines.length).map { lines.item(it)?.textContent } shouldBe
                ["from Winter Tales", "Read by Ada Finch", "Tales of the Year · 6h 17m"]
            host.buttonsLabelled("Play").single().click()
            played shouldBe ["story ferry"]
        }

        test("a book of an order that is in no series says its length alone") {
            val next = nextBook(sequenceLabel = null, order = NextInOrder("Winter, in order", 7)).copy(seriesName = "")
            val host = mounts.mount { NothingInProgressSlot(nothingSlot(next), homeActions()) }
            val lines = host.querySelectorAll(".home-hero-n")
            lines.item(lines.length - 1)?.textContent shouldBe "48h 15m"
        }

        test("without a candidate it offers the Library and Discover") {
            var discovered = false
            val host =
                mounts.mount {
                    NothingInProgressSlot(
                        nothingSlot(null),
                        homeActions(onOpenDiscover = { discovered = true }),
                    )
                }
            host.buttonsLabelled("Play").size shouldBe 0
            host.buttonsLabelled("Browse the Library").size shouldBe 1
            host.buttonsLabelled("Discover").single().click()
            discovered shouldBe true
        }

        test("the welcome invites, counts nothing, and greets by name") {
            val page =
                mounts.mount {
                    HomePage(readyHome(slot = welcomeSlot(4), firstName = "Simon"), HomeStatsUiState.Empty, homeActions())
                }
            (page.querySelector(".page-t") as HTMLElement).textContent shouldBe "Welcome, Simon"
            page.textContent.orEmpty() shouldContain "Pick something new"
            page.textContent.orEmpty() shouldNotContain "waiting for you"
            page.querySelector("[aria-label='Getting started']") shouldNotBe null
            page.buttonsLabelled("Browse the Library").size shouldBe 1
            page.buttonsLabelled("Discover").size shouldBe 1
        }
    })
