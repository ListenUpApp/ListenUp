package com.calypsan.listenup.web.features.profile

import com.calypsan.listenup.client.domain.model.ProfileRecentBook
import com.calypsan.listenup.client.domain.model.ProfileShelfSummary
import com.calypsan.listenup.client.presentation.profile.UserProfileUiState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLImageElement

private const val NINETY_TWO_HOURS_MS = 92L * 3_600_000

/** A shelf size unlike any other number in these specs, so a wrong field cannot read as right. */
private const val SHELF_BOOKS = 7

private val hosts = mutableListOf<HTMLElement>()

internal fun readyProfile(
    userId: String = "u1",
    isOwnProfile: Boolean = false,
    displayName: String = "Simon Hull",
    tagline: String? = null,
    totalListenTimeMs: Long = NINETY_TWO_HOURS_MS,
    booksFinished: Int = 12,
    currentStreak: Int = 4,
    longestStreak: Int = 19,
    recentBooks: List<ProfileRecentBook> = [ProfileRecentBook("b1", "The Way of Kings", null)],
    publicShelves: List<ProfileShelfSummary> = [ProfileShelfSummary("s1", "Comfort reads", SHELF_BOOKS)],
): UserProfileUiState.Ready =
    UserProfileUiState.Ready(
        userId = userId,
        isOwnProfile = isOwnProfile,
        displayName = displayName,
        avatarColor = "",
        tagline = tagline,
        totalListenTimeMs = totalListenTimeMs,
        booksFinished = booksFinished,
        currentStreak = currentStreak,
        longestStreak = longestStreak,
        recentBooks = recentBooks,
        publicShelves = publicShelves,
    )

private fun page(
    state: UserProfileUiState,
    onOpenBook: (String) -> Unit = {},
    onOpenShelf: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onEditProfile: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
): HTMLElement {
    val host = document.createElement("div") as HTMLElement
    document.body!!.appendChild(host)
    hosts += host
    renderComposable(root = host) {
        ProfilePage(
            state = state,
            onOpenBook = onOpenBook,
            onOpenShelf = onOpenShelf,
            onRetry = onRetry,
            onEditProfile = onEditProfile,
            onOpenHistory = onOpenHistory,
        )
    }
    return host
}

/**
 * A listener's page.
 *
 * What these pin: the header states only what the profile actually carries, a streak of zero is
 * absent rather than printed as a fact about someone who has not listened lately, a brand-new
 * account says so instead of trailing off after the header, and the same page serves you and
 * someone else with only its wording changing — never its contents, which the shared ViewModel
 * already decided.
 */
class ProfilePageTest :
    FunSpec({

        afterSpec {
            hosts.forEach { it.remove() }
            hosts.clear()
        }

        test("the header names the listener") {
            val host = page(readyProfile(displayName = "Simon Hull"))

            (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Simon Hull"
        }

        test("your own profile leads to your listening history, and nobody else's does") {
            var opened = false
            val own = page(readyProfile(isOwnProfile = true), onOpenHistory = { opened = true })
            val row = own.querySelector(".hl-link-row") as HTMLElement

            row.textContent shouldBe "Listening history"
            row.getAttribute("href") shouldBe "/history"
            row.click()
            opened shouldBe true
            page(readyProfile(isOwnProfile = false)).querySelector(".hl-link-row") shouldBe null
        }

        test("the avatar asks for this user's own picture") {
            val host = page(readyProfile(userId = "u7"))

            (host.querySelector(".uav img.framed-img") as HTMLImageElement).src shouldContain "/api/v1/avatars/u7"
        }

        test("a tagline nobody wrote is absent, not an empty line") {
            val without = page(readyProfile(tagline = null))
            val blank = page(readyProfile(tagline = "   "))
            val written = page(readyProfile(tagline = "Mostly epic fantasy."))

            without.querySelector(".page-sub") shouldBe null
            blank.querySelector(".page-sub") shouldBe null
            (written.querySelector(".page-sub") as HTMLElement).textContent shouldBe "Mostly epic fantasy."
        }

        test("the stats read the profile's own numbers") {
            val host = page(readyProfile(totalListenTimeMs = NINETY_TWO_HOURS_MS, booksFinished = 12))

            val stats = host.querySelectorAll(".prof-stat")
            (stats.item(0) as HTMLElement).textContent.orEmpty() shouldContain "92h"
            (stats.item(1) as HTMLElement).textContent.orEmpty() shouldContain "12"
            (stats.item(1) as HTMLElement).textContent.orEmpty() shouldContain "books finished"
        }

        test("one finished book reads as 'book finished', not 'books finished'") {
            val host = page(readyProfile(booksFinished = 1))

            host.textContent.orEmpty() shouldContain "book finished"
        }

        // "0m listened" is a statistic about someone who has not started.
        test("a listener who has not started says so rather than reporting zero") {
            val host = page(readyProfile(totalListenTimeMs = 0))

            host.textContent.orEmpty() shouldContain "None yet"
            host.textContent.orEmpty() shouldNotContain "0m"
        }

        // A streak of zero is not a streak.
        test("a zero streak is absent") {
            val host = page(readyProfile(currentStreak = 0, longestStreak = 0))

            host.textContent.orEmpty() shouldNotContain "streak"
            host.textContent.orEmpty() shouldNotContain "record"
        }

        test("a live streak and a record are both shown when both exist") {
            val host = page(readyProfile(currentStreak = 4, longestStreak = 19))

            host.textContent.orEmpty() shouldContain "day streak"
            host.textContent.orEmpty() shouldContain "day record"
        }

        test("a recent book opens that book") {
            val opened = mutableListOf<String>()
            val host =
                page(
                    readyProfile(recentBooks = [ProfileRecentBook("b9", "Elantris", null)]),
                    onOpenBook = { opened += it },
                )

            (host.querySelector(".prof-book") as HTMLElement).click()

            opened shouldBe ["b9"]
        }

        test("the Recently listened panel lists every book, newest first, under its heading") {
            val host =
                page(
                    readyProfile(
                        recentBooks =
                            [
                                ProfileRecentBook("b1", "The Way of Kings", null),
                                ProfileRecentBook("b2", "Elantris", null),
                            ],
                    ),
                )

            val panel = host.querySelector(".prof-books")!!.closest("section").shouldNotBeNull()
            (panel.querySelector("h2") as HTMLElement).textContent shouldBe "Recently listened"
            val titles = panel.querySelectorAll(".prof-book-t")
            titles.length shouldBe 2
            (titles.item(0) as HTMLElement).textContent shouldBe "The Way of Kings"
            (titles.item(1) as HTMLElement).textContent shouldBe "Elantris"
        }

        // A re-covered book must not keep its old art on someone's profile.
        test("a recent book's cover is addressed by its book and busted by its cover hash") {
            val host = page(readyProfile(recentBooks = [ProfileRecentBook("b9", "Elantris", "h42")]))

            val src = (host.querySelector(".prof-book img") as HTMLImageElement).src
            src shouldContain "/api/v1/books/b9/cover"
            src shouldContain "v=h42"
        }

        test("a shelf names its size and opens that shelf") {
            val opened = mutableListOf<String>()
            val host =
                page(
                    readyProfile(publicShelves = [ProfileShelfSummary("s4", "Comfort reads", 7)]),
                    onOpenShelf = { opened += it },
                )

            (host.querySelector(".prof-shelf-c") as HTMLElement).textContent shouldBe "7 books"
            (host.querySelector(".prof-shelf") as HTMLElement).click()

            opened shouldBe ["s4"]
        }

        test("a one-book shelf reads as '1 book'") {
            val host = page(readyProfile(publicShelves = [ProfileShelfSummary("s1", "Just one", 1)]))

            (host.querySelector(".prof-shelf-c") as HTMLElement).textContent shouldBe "1 book"
        }

        // A page that stops after the header looks like it failed to finish loading.
        test("a brand-new account says so rather than trailing off after the header") {
            val host = page(readyProfile(recentBooks = [], publicShelves = []))

            host.textContent.orEmpty() shouldContain "Nothing shared yet"
        }

        test("your own empty profile is told what would fill it") {
            val host =
                page(
                    readyProfile(isOwnProfile = true, recentBooks = [], publicShelves = []),
                )

            host.textContent.orEmpty() shouldContain "Nothing here yet"
            host.textContent.orEmpty() shouldContain "will show up here"
        }

        // Only the wording changes; what a viewer may see was already decided upstream.
        test("your own profile is addressed to you, and someone else's is not") {
            val own = page(readyProfile(isOwnProfile = true))
            val other = page(readyProfile(isOwnProfile = false))

            own.textContent.orEmpty() shouldContain "What you've been listening to"
            own.textContent.orEmpty() shouldContain "Your shelves"
            other.textContent.orEmpty() shouldContain "Recently listened"
            other.textContent.orEmpty() shouldNotContain "Your shelves"
        }

        // Replaced the assertion that there was NO edit control: `EditProfileViewModel` now has a
        // web form over it, so the pencil the KDoc used to refuse to ship is the correct state.
        test("your own profile offers the pencil, and the press reaches the form") {
            var edits = 0
            val host = page(readyProfile(isOwnProfile = true), onEditProfile = { edits++ })

            val pencil = host.querySelector(".prof-edit").shouldNotBeNull() as HTMLElement
            pencil.getAttribute("aria-label") shouldBe "Edit profile"
            pencil.click()

            edits shouldBe 1
        }

        // Neither native client offers it on someone else's page, and the shared ViewModel edits
        // whoever holds the session — so a pencil here would open YOUR form over THEIR name.
        test("someone else's profile offers no pencil") {
            val host = page(readyProfile(isOwnProfile = false))

            host.querySelector(".prof-edit") shouldBe null
        }

        test("a profile that cannot be shown explains itself and offers a retry that fires") {
            var retries = 0
            val host = page(UserProfileUiState.Error("No such listener."), onRetry = { retries++ })

            host.textContent.orEmpty() shouldContain "No such listener."
            (host.querySelector(".empty button") as HTMLElement).click()

            retries shouldBe 1
        }

        test("loading draws a skeleton rather than an empty profile") {
            val host = page(UserProfileUiState.Loading)

            host.querySelector(".prof-skel").shouldNotBeNull()
            host.querySelector(".prof-hero") shouldBe null
        }
    })
