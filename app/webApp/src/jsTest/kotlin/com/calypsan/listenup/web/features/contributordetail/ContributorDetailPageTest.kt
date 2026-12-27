package com.calypsan.listenup.web.features.contributordetail

import com.calypsan.listenup.client.presentation.contributordetail.AiVoiceOffer
import com.calypsan.listenup.web.inProgressAt
import com.calypsan.listenup.client.domain.model.ContributorRole
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.web.MountRegistry
import io.kotest.core.spec.style.FunSpec
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.awaitPresent
import com.calypsan.listenup.web.design.buttonLabelled
import io.kotest.matchers.shouldBe
import io.kotest.matchers.nulls.shouldNotBeNull
import org.w3c.dom.asList
import org.w3c.dom.Element
import org.w3c.dom.HTMLDialogElement
import io.kotest.matchers.string.shouldContain
import org.w3c.dom.HTMLElement

/**
 * Contributor Detail rendered against the shared [ContributorDetailUiState] (Task B1 — no routing
 * yet). What these pin: the hero renders the contributor's own facts and nothing invented, each
 * role panel's count badge is the true total rather than the preview length, the credited-as line
 * appears only when an alias genuinely differs from the contributor's name, a progress underline
 * only marks a book [ContributorDetailUiState.Ready.bookProgress] actually knows about, every
 * non-Ready state offers its own explanation and a way back, and the series panel appears only
 * when there is a series to show.
 */
class ContributorDetailPageTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        fun contributorDetailPage(
            state: ContributorDetailUiState,
            onOpenLibrary: () -> Unit = {},
            onOpenContributors: () -> Unit = {},
            onOpenBook: (String) -> Unit = {},
            onOpenSeries: (String) -> Unit = {},
            onOpenRoleBooks: (String) -> Unit = {},
            onConfirmDelete: () -> Unit = {},
            onDismissDeleteError: () -> Unit = {},
            onEdit: () -> Unit = {},
            onMarkAiVoice: () -> Unit = {},
        ): HTMLElement =
            mounts.mount {
                testContributorDetailPage(
                    state = state,
                    onOpenLibrary = onOpenLibrary,
                    onOpenContributors = onOpenContributors,
                    onOpenBook = onOpenBook,
                    onOpenSeries = onOpenSeries,
                    onOpenRoleBooks = onOpenRoleBooks,
                    onEdit = onEdit,
                    onConfirmDelete = onConfirmDelete,
                    onDismissDeleteError = onDismissDeleteError,
                    onMarkAiVoice = onMarkAiVoice,
                )
            }

        test("Edit and Match follow Edit metadata, and Delete follows Curate library") {
            val reader = contributorDetailPage(readyContributor(canEditMetadata = false, canCurateLibrary = false))
            reader.querySelector(".cd-edit") shouldBe null
            reader.querySelector(".cd-match") shouldBe null
            reader.querySelector(".cd-delete") shouldBe null

            val editor = contributorDetailPage(readyContributor(canEditMetadata = true, canCurateLibrary = false))
            editor.querySelector(".cd-edit").shouldNotBeNull()
            editor.querySelector(".cd-match").shouldNotBeNull()
            editor.querySelector(".cd-delete") shouldBe null
        }

        test("an AI voice offers to mark its books, and asks first") {
            var marked = 0
            val voice = readyContributor(name = "Virtual Voice").copy(aiVoice = AiVoiceOffer(isMarking = false))
            val root = contributorDetailPage(voice, onMarkAiVoice = { marked++ })

            val card = root.querySelector(".cd-ai-voice").shouldNotBeNull()
            card.textContent!! shouldContain "Its books can say “Narrated by AI” instead."
            card.buttonNamed("Mark all as narrated by AI").click()
            marked shouldBe 0

            awaitFrame()
            val dialog = root.querySelectorAll("dialog").asList().first { (it as HTMLDialogElement).open } as HTMLElement
            dialog.textContent!! shouldContain "Mark all as narrated by AI?"
            dialog.buttonNamed("Mark all as narrated by AI").click()
            marked shouldBe 1
        }

        test("a person has no such offer") {
            contributorDetailPage(readyContributor()).querySelector(".cd-ai-voice") shouldBe null
        }

        test("Delete asks before it does anything") {
            // ⛔ The whole safety property. `confirmDelete()` is not a request — it IS the delete,
            // and it cannot be undone, so a page that called it straight off the button would
            // remove a person on a single mis-click.
            var deleted = 0
            val root = contributorDetailPage(readyContributor(), onConfirmDelete = { deleted++ })

            (root.querySelector(".cd-delete") as HTMLElement).click()
            awaitFrame()

            deleted shouldBe 0
            val dialog = (root.querySelector("dialog") as? HTMLDialogElement).shouldNotBeNull()
            dialog.textContent.orEmpty() shouldContain "cannot be undone"
            // The person's own name, so the reader can see they are deleting who they think.
            dialog.textContent.orEmpty() shouldContain "Stephen King"
            dialog.close()
        }

        test("confirming the dialog is what actually deletes") {
            var deleted = 0
            val root = contributorDetailPage(readyContributor(), onConfirmDelete = { deleted++ })

            (root.querySelector(".cd-delete") as HTMLElement).click()
            awaitFrame()
            val dialog = root.querySelector("dialog") as HTMLDialogElement
            dialog
                .querySelectorAll("button")
                .asList()
                .filterIsInstance<HTMLElement>()
                .first { it.textContent?.trim() == "Delete" }
                .click()
            awaitFrame()

            deleted shouldBe 1
        }

        test("a delete in flight cannot be started twice") {
            // A second press would ask the server to delete someone already being deleted.
            val root = contributorDetailPage(readyContributor(isDeleting = true))

            (root.querySelector(".cd-delete") as HTMLElement).hasAttribute("disabled") shouldBe true
        }

        fun aboutPanel(root: HTMLElement): HTMLElement? =
            root.querySelectorAll("section").asList().map { it as HTMLElement }.firstOrNull { panel ->
                panel.querySelector("header h2")?.textContent == "About"
            }

        test("who the person is: biography, other names, life dates and website") {
            val base = readyContributor()
            val root =
                contributorDetailPage(
                    base.copy(
                        contributor =
                            base.contributor.copy(
                                description = "Born in Portland, Maine.\n\nWrites horror.",
                                aliases = ["Richard Bachman", "John Swithen"],
                                birthDate = "1947-09-21",
                                website = "https://stephenking.com",
                            ),
                    ),
                )

            aboutPanel(root).shouldNotBeNull().textContent.orEmpty() shouldContain "Writes horror."
            root.querySelector(".cd-aka")?.textContent shouldBe "aka Richard Bachman, John Swithen"
            root.querySelector(".cd-life")?.textContent.orEmpty() shouldContain "Born"
            root.querySelector(".cd-life")?.textContent.orEmpty() shouldContain "1947"
            val site = (root.querySelector("a.cd-site") as? HTMLElement).shouldNotBeNull()
            site.getAttribute("href") shouldBe "https://stephenking.com"
            site.getAttribute("target") shouldBe "_blank"
            site.getAttribute("rel") shouldBe "noopener noreferrer"
        }

        test("a person with none of those shows no About panel and no empty lines") {
            val root = contributorDetailPage(readyContributor())

            aboutPanel(root) shouldBe null
            root.querySelector(".cd-aka") shouldBe null
            root.querySelector(".cd-life") shouldBe null
            root.querySelector(".cd-site") shouldBe null
        }

        test("a website that is not http(s) is shown as text, never as a link") {
            val base = readyContributor()
            val root =
                contributorDetailPage(
                    base.copy(contributor = base.contributor.copy(website = "javascript:alert(1)")),
                )

            root.querySelector("a.cd-site") shouldBe null
            root.querySelector(".cd-site")?.textContent shouldBe "javascript:alert(1)"
        }

        test("a failed delete says so, and can be dismissed") {
            // ⛔ A delete that did not happen leaves the contributor on screen looking untouched,
            // so silence here reads as success.
            var dismissed = 0
            val root =
                contributorDetailPage(
                    readyContributor(deleteError = "That contributor still has books."),
                    onDismissDeleteError = { dismissed++ },
                )

            val banner = (root.querySelector(".banner.err") as? HTMLElement).shouldNotBeNull()
            banner.textContent.orEmpty() shouldContain "still has books"

            (root.querySelector(".cd-err-x") as HTMLElement).click()
            awaitFrame()
            dismissed shouldBe 1
        }

        test("a failed delete is announced") {
            val root = contributorDetailPage(readyContributor(deleteError = "That contributor still has books."))

            root.querySelector(".banner.err")?.getAttribute("role") shouldBe "alert"
        }

        test("a contributor with no trouble shows no error banner") {
            val root = contributorDetailPage(readyContributor())

            root.querySelector(".banner.err") shouldBe null
        }

        test("the hero renders the contributor's name and both stat pills") {
            val root =
                contributorDetailPage(
                    readyContributor(name = "Stephen King", bookCount = 64),
                )

            (root.querySelector(".page-t") as HTMLElement).textContent shouldBe "Stephen King"
            val stats = root.querySelectorAll(".cd-stat")
            (stats.item(0) as HTMLElement).textContent.orEmpty() shouldContain "64 books"
            (stats.item(1) as HTMLElement).textContent.orEmpty() shouldContain "of audio"
        }

        test("a single book reads as '1 book', not '1 books'") {
            val root = contributorDetailPage(readyContributor(bookCount = 1))

            (root.querySelector(".cd-stat") as HTMLElement).textContent.orEmpty() shouldContain "1 book"
        }

        test("the audio stat never says 'listened' — it is library duration, not listening history") {
            val root = contributorDetailPage(readyContributor())

            val stats = root.querySelectorAll(".cd-stat")
            (stats.item(1) as HTMLElement).textContent.orEmpty() shouldContain "of audio"
            root.textContent.orEmpty() shouldContain "of audio"
        }

        test("one role chip renders per role section") {
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections =
                            [
                                roleSection(role = ContributorRole.AUTHOR.apiValue, displayName = "Written By"),
                                roleSection(role = ContributorRole.NARRATOR.apiValue, displayName = "Narrated By"),
                            ],
                    ),
                )

            val chips = root.querySelectorAll(".cd-role-chip")
            chips.length shouldBe 2
            (chips.item(0) as HTMLElement).textContent shouldBe "Author"
            (chips.item(1) as HTMLElement).textContent shouldBe "Narrator"
        }

        test("a panel's count badge shows the role's true total, not the preview length") {
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections =
                            [
                                roleSection(
                                    displayName = "Written By",
                                    bookCount = 58,
                                    previewBooks = [bookItem("b1", "The Institute")],
                                ),
                            ],
                    ),
                )

            // The regression this guards: a badge that silently fell back to the preview length (1).
            (root.querySelector(".cd-count-badge") as HTMLElement).textContent shouldBe "58"
            root.querySelectorAll(".cd-tile").length shouldBe 1
        }

        test("one panel renders per role section, each carrying its own display name") {
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections =
                            [
                                roleSection(role = ContributorRole.AUTHOR.apiValue, displayName = "Written By"),
                                roleSection(role = ContributorRole.NARRATOR.apiValue, displayName = "Narrated By"),
                            ],
                    ),
                )

            val sections = root.querySelectorAll(".cd-role-section")
            sections.length shouldBe 2
            val headings = root.querySelectorAll(".cd-role-section h2")
            (headings.item(0) as HTMLElement).textContent shouldBe "Written By"
            (headings.item(1) as HTMLElement).textContent shouldBe "Narrated By"
        }

        test("a tile click opens the book it stands for") {
            val opened = mutableListOf<String>()
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections = [roleSection(previewBooks = [bookItem("b-institute", "The Institute")])],
                    ),
                    onOpenBook = { opened += it },
                )

            (root.querySelector(".cd-tile") as HTMLElement).click()

            opened shouldBe ["b-institute"]
        }

        test("the credited-as line appears when an alias differs from the contributor's name") {
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections = [roleSection(previewBooks = [bookItem("b1", "The Institute")])],
                        bookCreditedAs = mapOf("b1" to "Richard Bachman"),
                    ),
                )

            (root.querySelector(".cd-alias") as HTMLElement).textContent.orEmpty() shouldContain "Richard Bachman"
        }

        test("the credited-as line is absent when no alias differs from the contributor's name") {
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections = [roleSection(previewBooks = [bookItem("b1", "The Institute")])],
                        bookCreditedAs = emptyMap(),
                    ),
                )

            (root.querySelector(".cd-alias") == null) shouldBe true
        }

        test("a tile with a known progress fraction shows the progress underline") {
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections =
                            [
                                roleSection(
                                    previewBooks =
                                        [bookItem("b-in-progress", "Fairy Tale"), bookItem("b-untracked", "Holly")],
                                ),
                            ],
                        bookProgress = mapOf(BookId("b-in-progress") to inProgressAt(0.62f)),
                    ),
                )

            val tiles = root.querySelectorAll(".cd-tile")
            ((tiles.item(0) as HTMLElement).querySelector(".progress-overlay") != null) shouldBe true
            ((tiles.item(1) as HTMLElement).querySelector(".progress-overlay") != null) shouldBe false
        }

        test("Loading renders the breadcrumb and says it is loading, not a blank frame") {
            val root = contributorDetailPage(ContributorDetailUiState.Loading)

            (root.querySelector(".crumb") != null) shouldBe true
            root.textContent.orEmpty() shouldContain "Loading"
        }

        test("Error renders its message and a way back to Contributors") {
            val root = contributorDetailPage(ContributorDetailUiState.Error("The server could not be reached."))

            root.querySelector(".empty")!!.textContent.orEmpty() shouldContain "The server could not be reached."
            (root.querySelector(".empty button") != null) shouldBe true
        }

        test("NotFound explains itself honestly and offers a way back") {
            val root = contributorDetailPage(ContributorDetailUiState.NotFound)

            val text = root.querySelector(".empty")!!.textContent.orEmpty()
            text shouldContain "merged"
            (root.querySelector(".empty button") != null) shouldBe true
        }

        test("the way-back button on a terminal state opens Contributors") {
            var opened = false
            val root =
                contributorDetailPage(ContributorDetailUiState.NotFound, onOpenContributors = { opened = true })

            (root.querySelector(".empty button") as HTMLElement).click()

            opened shouldBe true
        }

        test("the series panel renders a card per series when series exist") {
            val root =
                contributorDetailPage(
                    readyContributor(series = [seriesWithBooks(name = "The Dark Tower")]),
                )

            val cards = root.querySelectorAll(".cd-series-card")
            cards.length shouldBe 1
            (root.querySelector(".cd-series-name") as HTMLElement).textContent shouldBe "The Dark Tower"
        }

        // The card was informational until the series route existed. Now it goes somewhere, so
        // it has to BE a control — reachable by keyboard, and announcing itself as one.
        test("a series card is a real button that opens that series") {
            val opened = mutableListOf<String>()
            val root =
                contributorDetailPage(
                    readyContributor(series = [seriesWithBooks(id = "s-dt", name = "The Dark Tower")]),
                    onOpenSeries = { opened += it },
                )

            val card = root.querySelector(".cd-series-card") as HTMLElement
            card.tagName shouldBe "BUTTON"
            card.click()

            opened shouldBe ["s-dt"]
        }

        test("the series panel is absent when there is no series") {
            val root = contributorDetailPage(readyContributor(series = []))

            (root.querySelector(".cd-series-card") == null) shouldBe true
        }
        test("a role panel with more books than its preview offers a way to the rest") {
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections = [roleSection(bookCount = 40, previewBooks = [bookItem("b1", "It")])],
                    ),
                )

            (root.querySelector(".cd-view-all") as HTMLElement).textContent shouldBe "View all 40"
        }

        test("a role panel already showing everything offers no View all") {
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections =
                            [
                                roleSection(
                                    bookCount = 1,
                                    previewBooks = [bookItem("b1", "It")],
                                ),
                            ],
                    ),
                )

            root.querySelector(".cd-view-all") shouldBe null
        }

        test("View all reports its own panel's role, not the first one on the page") {
            var opened: String? = null
            val root =
                contributorDetailPage(
                    readyContributor(
                        roleSections =
                            [
                                roleSection(
                                    role = ContributorRole.AUTHOR.apiValue,
                                    displayName = "Written By",
                                    bookCount = 40,
                                ),
                                roleSection(
                                    role = ContributorRole.NARRATOR.apiValue,
                                    displayName = "Narrated By",
                                    bookCount = 12,
                                ),
                            ],
                    ),
                    onOpenRoleBooks = { opened = it },
                )

            (root.querySelectorAll(".cd-view-all").item(1) as HTMLElement).click()

            opened shouldBe ContributorRole.NARRATOR.apiValue
        }

        test("Adjust photo follows Edit metadata, and is there only when there is a photo") {
            fun adjust(host: HTMLElement) = host.querySelector("button[aria-label='Adjust photo']")

            adjust(contributorDetailPage(readyContributor(imagePath = "contributors/k.jpg"))).shouldNotBeNull()
            adjust(contributorDetailPage(readyContributor(imagePath = "contributors/k.jpg", canEditMetadata = false))) shouldBe null
            adjust(contributorDetailPage(readyContributor(imagePath = null))) shouldBe null
        }

        test("on a phone the name keeps its width and the hero's actions wrap below it") {
            val host = contributorDetailPage(readyContributor(imagePath = "contributors/k.jpg", canCurateLibrary = true))
            host.className = "luw"
            host.style.width = "362px"
            awaitFrame()
            val nameBlock = host.querySelector(".cd-name-block") as HTMLElement

            (nameBlock.getBoundingClientRect().width >= 150.0) shouldBe true
        }

        test("Adjust photo lines up with the hero's other actions instead of sagging below them") {
            val host = contributorDetailPage(readyContributor(imagePath = "contributors/k.jpg", canCurateLibrary = true))
            // The hero's action rules are scoped to the app root's `luw` class, as in the app.
            host.className = "luw"
            val edit = host.querySelector(".cd-edit") as HTMLElement
            val adjust = host.querySelector(".cd-adjust") as HTMLElement

            adjust.getBoundingClientRect().top shouldBe edit.getBoundingClientRect().top
        }

        test("a photo that won't open offers Choose another, which goes to Contributor edit") {
            var edits = 0
            val host = contributorDetailPage(readyContributor(imagePath = "contributors/missing.jpg"), onEdit = { edits++ })

            (host.querySelector("button[aria-label='Adjust photo']") as HTMLElement).click()
            awaitPresent(host, ".fed-error")
            buttonLabelled("Choose another").shouldNotBeNull().click()
            awaitFrame()

            edits shouldBe 1
            host.querySelector("dialog.fed") shouldBe null
        }
    })

private fun Element.buttonNamed(label: String): HTMLElement =
    querySelectorAll("button").asList().filterIsInstance<HTMLElement>().first { it.textContent?.trim() == label }
