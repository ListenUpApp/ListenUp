package com.calypsan.listenup.web

import com.calypsan.listenup.client.presentation.bookedit.BookEditForm
import com.calypsan.listenup.web.editingBook
import com.calypsan.listenup.web.features.admin.fixedInboxBadge
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.ContributorRole
import com.calypsan.listenup.client.domain.model.FacetKind
import com.calypsan.listenup.client.domain.model.Mood
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.SearchResult
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.Tag
import com.calypsan.listenup.client.presentation.admin.AdminUiState
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsEvent
import com.calypsan.listenup.client.presentation.admin.OrganizeSettingsEvent
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailNavAction
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.bookedit.BookEditUiState
import com.calypsan.listenup.client.presentation.books.BookMultiSelectEvent
import com.calypsan.listenup.client.presentation.books.SelectionMode
import com.calypsan.listenup.client.presentation.bulkedit.BulkEditEvent
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorEvent
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterSetProblem
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditNavAction
import com.calypsan.listenup.client.presentation.genredestination.SubGenre
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.api.dto.match.MatchReceipt
import com.calypsan.listenup.client.presentation.match.BookMatchEvent
import com.calypsan.listenup.client.presentation.match.MatchReceiptUiState
import com.calypsan.listenup.client.presentation.match.PersonMatchEvent
import com.calypsan.listenup.web.features.match.andyResults
import com.calypsan.listenup.web.features.match.fixedPersonMatch
import com.calypsan.listenup.web.features.match.noProfiles
import com.calypsan.listenup.web.features.match.personReceipt
import com.calypsan.listenup.web.features.match.fixedBookMatch
import com.calypsan.listenup.web.features.match.fixedMatchDetails
import com.calypsan.listenup.web.features.match.fixedMatchReceipt
import com.calypsan.listenup.web.features.match.receipt
import com.calypsan.listenup.web.features.match.results
import com.calypsan.listenup.client.presentation.notifications.NotificationPrefsUiState
import com.calypsan.listenup.client.presentation.notifications.NotificationsUiState
import com.calypsan.listenup.client.presentation.profile.UserProfileUiState
import com.calypsan.listenup.client.presentation.search.SearchNavAction
import com.calypsan.listenup.client.presentation.search.SearchUiState
import com.calypsan.listenup.client.presentation.search.SeeAllSearchUiState
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditNavAction
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.GenreId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.ShelfId
import com.calypsan.listenup.web.features.admin.adminUser
import com.calypsan.listenup.web.features.admin.fixedAdmin
import com.calypsan.listenup.web.features.admin.fixedLibrarySettings
import com.calypsan.listenup.web.features.admin.fixedOrganize
import com.calypsan.listenup.web.features.admin.fixedUserDetail
import com.calypsan.listenup.web.features.admin.readyLibrary
import com.calypsan.listenup.web.features.admin.readyOrganize
import com.calypsan.listenup.web.features.admin.readyUser
import com.calypsan.listenup.web.features.bookdetail.fixedBookDetail
import com.calypsan.listenup.web.features.bookdetail.readyBook
import com.calypsan.listenup.web.features.bookedit.fixedBookEdit
import com.calypsan.listenup.web.features.books.fixedMultiSelect
import com.calypsan.listenup.web.features.browse.facetReady
import com.calypsan.listenup.web.features.browse.fixedBrowseFacet
import com.calypsan.listenup.web.features.browse.fixedGenreDestination
import com.calypsan.listenup.web.features.browse.genreReady
import com.calypsan.listenup.web.features.bulkedit.editing
import com.calypsan.listenup.web.features.bulkedit.fixedBulkEdit
import com.calypsan.listenup.web.features.chaptereditor.chapter
import com.calypsan.listenup.web.features.contributordetail.ContributorDetailSession
import com.calypsan.listenup.web.features.contributordetail.OpenContributorDetail
import com.calypsan.listenup.web.features.contributordetail.fixedContributorDetail
import com.calypsan.listenup.web.features.contributordetail.readyContributor
import com.calypsan.listenup.web.features.contributordetail.roleSection
import com.calypsan.listenup.web.features.contributordetail.seriesWithBooks
import com.calypsan.listenup.web.features.contributors.contributor
import com.calypsan.listenup.web.features.home.OpenHome
import com.calypsan.listenup.web.features.home.fixedHome
import com.calypsan.listenup.web.features.library.OpenLibrary
import com.calypsan.listenup.web.features.library.contractBook
import com.calypsan.listenup.web.features.library.contractLibrary
import com.calypsan.listenup.web.features.library.fakeLibrary
import com.calypsan.listenup.web.features.notifications.fixedNotificationBell
import com.calypsan.listenup.web.features.notifications.fixedNotificationPrefs
import com.calypsan.listenup.web.features.notifications.fixedNotifications
import com.calypsan.listenup.web.features.notifications.notification
import com.calypsan.listenup.web.features.notifications.pref
import com.calypsan.listenup.web.features.nowplaying.fixedPlayback
import com.calypsan.listenup.web.features.profile.ProfileSession
import com.calypsan.listenup.web.features.profile.fixedProfile
import com.calypsan.listenup.web.features.profile.readyProfile
import com.calypsan.listenup.web.features.readers.fixedBookReaders
import com.calypsan.listenup.web.features.readers.reader
import com.calypsan.listenup.web.features.readers.readersData
import com.calypsan.listenup.web.features.search.OpenSearch
import com.calypsan.listenup.web.features.search.SearchSession
import com.calypsan.listenup.web.features.search.bookHit
import com.calypsan.listenup.web.features.search.contributorHit
import com.calypsan.listenup.web.features.search.fixedSearch
import com.calypsan.listenup.web.features.search.fixedSeeAll
import com.calypsan.listenup.web.features.search.searchResult
import com.calypsan.listenup.web.features.search.seriesHit
import com.calypsan.listenup.web.features.search.tagHit
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.web.features.seriesdetail.readySeries
import com.calypsan.listenup.web.features.settings.fixedSettings
import com.calypsan.listenup.web.nav.Route
import com.calypsan.listenup.web.nav.Router
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailNavAction
import kotlinx.coroutines.flow.MutableSharedFlow
import org.w3c.dom.HTMLDialogElement
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.asList
import org.w3c.dom.events.Event

/**
 * The root wiring: the sidebar drives the URL and the URL drives the sidebar. This is where the
 * "URL is the contract" rule becomes observable behaviour rather than a codec property.
 */
class WebAppRootTest :
    FunSpec({

        var originalUrl = ""

        beforeTest {
            originalUrl = window.location.pathname + window.location.search
        }

        afterTest {
            window.history.replaceState(null, "", originalUrl)
        }

        fun navLabels(host: HTMLElement): List<String> {
            val items = host.querySelectorAll(".nav-i")
            return (0 until items.length).map { (items.item(it) as HTMLElement).textContent.orEmpty() }
        }

        /** The sidebar entry labeled [label] — the one that carries `on` when its page is showing. */
        fun navItem(
            host: HTMLElement,
            label: String,
        ): HTMLElement {
            val items = host.querySelectorAll(".nav-i")
            return (0 until items.length)
                .map { items.item(it) as HTMLElement }
                .first { it.textContent == label }
        }

        /** The rendered facet chip labeled [label], wherever it sits in the current page. */
        fun facetChip(
            host: HTMLElement,
            label: String,
        ): HTMLElement {
            val chips = host.querySelectorAll(".lib-seg-i")
            return (0 until chips.length)
                .map { chips.item(it) as HTMLElement }
                .first { it.textContent == label }
        }

        test("the Admin entry waits for proof of admin") {
            // The entry used to be hardcoded for everyone — a member saw an Admin item whose
            // every destination would refuse them. The sidebar renders it only once the
            // repository says so.
            val [host, router, composition] = mountAt("/")

            try {
                val labels = navLabels(host)
                labels.none { it.contains("Admin") } shouldBe true
                labels.any { it.contains("Settings") } shouldBe true
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("an admin gets the Admin entry") {
            val [host, router, composition] = mountAt("/", isAdmin = flowOf(true))

            try {
                // collectAsState starts false; the flow flips it on the next recomposition.
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (navLabels(host).none { it.contains("Admin") }) delay(10)
                }
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("the active sidebar item derives from the URL") {
            val [host, router, composition] = mountAt("/library")

            try {
                val activeItem = host.querySelector(".nav-i.on") as HTMLElement
                activeItem.textContent.orEmpty() shouldContain "Library"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("the root URL is Home") {
            val [host, router, composition] = mountAt("/")

            try {
                val activeItem = host.querySelector(".nav-i.on") as HTMLElement
                activeItem.textContent.orEmpty() shouldContain "Home"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("clicking a sidebar item rewrites the URL") {
            val [host, router, composition] = mountAt("/")

            try {
                val items = host.querySelectorAll(".nav-i")
                (items.item(1) as HTMLElement).click()

                window.location.pathname shouldBe "/library"
                // Recomposition is frame-scheduled, so the re-rendered active item only exists
                // after the next frame.
                awaitFrame()
                (host.querySelector(".nav-i.on") as HTMLElement)
                    .textContent
                    .orEmpty() shouldContain "Library"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/library/contributors renders the contributors page with Authors active") {
            val [host, router, composition] = mountAt("/library/contributors")

            try {
                host.querySelectorAll(".lib-header").length shouldBe 1
                facetChip(host, "Authors").classList.contains("is-active") shouldBe true
                facetChip(host, "Narrators").classList.contains("is-active") shouldBe false
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("?role=narrator renders the contributors page with Narrators active") {
            val [host, router, composition] = mountAt("/library/contributors?role=narrator")

            try {
                facetChip(host, "Narrators").classList.contains("is-active") shouldBe true
                facetChip(host, "Authors").classList.contains("is-active") shouldBe false
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("a junk role falls back to Author, not Narrator, not no chip at all") {
            val [host, router, composition] = mountAt("/library/contributors?role=banana")

            try {
                facetChip(host, "Authors").classList.contains("is-active") shouldBe true
                facetChip(host, "Narrators").classList.contains("is-active") shouldBe false
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("selecting a facet navigates to the route it stands for") {
            // The facet row is part of the Loaded library render — a Loading library shows the
            // "Loading…" placeholder and no chips at all — so this needs a library that has
            // actually answered, unlike the routing-only specs above.
            val [host, router, composition] = mountAt("/library", openLibrary = fakeLibrary(contractLibrary()))

            try {
                facetChip(host, "Authors").click()
                window.location.pathname shouldBe "/library/contributors"
                window.location.search shouldBe ""

                facetChip(host, "Narrators").click()
                window.location.pathname shouldBe "/library/contributors"
                window.location.search shouldBe "?role=narrator"

                facetChip(host, "Books").click()
                window.location.pathname shouldBe "/library"
                window.location.search shouldBe ""
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        // The property the old per-role session proved, now that the role selects which of the
        // library's two already-loaded lists is rendered rather than opening a session: switching
        // must actually change the people on screen, not just the chip above them.
        test("switching facet role renders the other role's people, not the first role's") {
            val [host, router, composition] =
                mountAt(
                    "/library/contributors",
                    openLibrary =
                        fakeLibrary(
                            contractLibrary(
                                authors = [contributor("c1", "Andy Weir", 3)],
                                narrators = [contributor("c2", "Rosamund Pike", 9)],
                            ),
                        ),
                )

            try {
                (host.querySelector(".contrib-name") as HTMLElement).textContent shouldBe "Andy Weir"

                facetChip(host, "Narrators").click()
                awaitFrame()

                (host.querySelector(".contrib-name") as HTMLElement).textContent shouldBe "Rosamund Pike"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        // ⛔ The regression this route shipped with before a spec existed: the routing edit silently
        // never landed, `/library/series` fell through to the bare Library branch, and the Series
        // chip rendered the book grid. Every page-level spec stayed green — they mount the page
        // directly and never ask the router to find it.
        test("/library/series renders the series list, not the book grid under a Series chip") {
            val [host, router, composition] =
                mountAt(
                    "/library/series",
                    openLibrary =
                        fakeLibrary(
                            contractLibrary(
                                books = [contractBook("b1", "The Institute")],
                                series = [routedSeries()],
                            ),
                        ),
                )

            try {
                (host.querySelector(".srs-name") as HTMLElement).textContent shouldBe "The Dark Tower"
                host.querySelector(".lib-grid") shouldBe null
                (host.querySelector(".lib-seg-i.is-active") as HTMLElement).textContent shouldBe "Series"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("the Series chip navigates to the series list") {
            val [host, router, composition] = mountAt("/library", openLibrary = fakeLibrary(contractLibrary()))

            try {
                facetChip(host, "Series").click()
                awaitFrame()

                router.current.segments shouldBe ["library", "series"]
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/library still renders the book grid now that a sibling route shares its prefix") {
            val [host, router, composition] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "The Institute")])),
                )

            try {
                host.querySelector(".srs-grid") shouldBe null
                (host.querySelector(".lib-seg-i.is-active") as HTMLElement).textContent shouldBe "Books"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        // Series joined the row when it got a page to lead to. "In progress" still has none, so it
        // still must not appear — a chip whose only outcome is nothing is a lie.
        test("the facet row offers Series but still no 'In progress' chip") {
            val [host, router, composition] = mountAt("/library", openLibrary = fakeLibrary(contractLibrary()))

            try {
                val chips = host.querySelectorAll(".lib-seg-i")
                val labels = (0 until chips.length).map { (chips.item(it) as HTMLElement).textContent }
                labels shouldBe ["Books", "Series", "Authors", "Narrators"]
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/book/{id}/edit renders the form over that book, not its page") {
            // ⛔ The oldest editing route on the web client, and until this spec the only one of
            // the five `/{thing}/{id}/edit`-shaped routes with nothing proving it resolves —
            // sabotage stubbed `editingBookId` to null and every suite stayed green.
            val asked = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/book/b-stormlight/edit",
                    openBookEdit =
                        fixedBookEdit(
                            editingBook(BookEditForm(title = "The Way of Kings")),
                            onOpen = { asked += it },
                        ),
                )

            try {
                asked shouldBe ["b-stormlight"]
                host.querySelector(".edit-body").shouldNotBeNull()
                // ⛔ The book's own page must not also be up. `/book/{id}` is a prefix of this
                // route, and a branch order that tests it first makes the form unreachable.
                host.querySelector(".bd-head") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("/search/{type} opens that group alone, uncapped") {
            val asked = mutableListOf<Pair<String, SearchHitType>>()
            val hits = (1..9).map { bookHit("b$it", "Book $it") }
            val [host, router] =
                mountAt(
                    "/search/books?q=dune",
                    openSeeAll =
                        fixedSeeAll(
                            SeeAllSearchUiState.Results(SearchHitType.BOOK, "dune", hits),
                            onOpen = { query, type -> asked += query to type },
                        ),
                )

            try {
                asked shouldBe ["dune" to SearchHitType.BOOK]
                host.querySelectorAll(".search-name").length shouldBe 9
                // ⛔ The main search page must not also be up. `/search` is a prefix of this route,
                // and a branch order that tests it first makes every see-all link resolve to the
                // page it was meant to expand.
                host.querySelector(".search-types") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("the type in the URL is the one the page opens") {
            val asked = mutableListOf<Pair<String, SearchHitType>>()
            val [_, router] =
                mountAt(
                    "/search/contributors?q=herbert",
                    openSeeAll =
                        fixedSeeAll(
                            SeeAllSearchUiState.Loading,
                            onOpen = { query, type -> asked += query to type },
                        ),
                )

            try {
                asked shouldBe ["herbert" to SearchHitType.CONTRIBUTOR]
            } finally {
                router.dispose()
            }
        }

        test("a /search/{word} that names no type is still the search page") {
            // An old or hand-typed link must not render a see-all over nothing.
            val [host, router] = mountAt("/search/wombats?q=dune")

            try {
                host.querySelector(".search-types").shouldNotBeNull()
                host.querySelector(".sall") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("All on the search page reaches the session, not just the page") {
            // ⛔ Deliberately at the root, not on SearchPage. A page-level spec proves the pill
            // calls the lambda it was handed; it says nothing about whether `WebAppRoot` handed it
            // the session's. Wiring the page to a no-op is the shape of every gap this parity work
            // has been closing, so it gets its own spec rather than being assumed from a green page.
            var cleared = 0
            val [host, router] =
                mountAt(
                    "/search?q=dune",
                    openSearch =
                        fixedSearch(
                            SearchUiState.Idle(query = "dune", selectedTypes = setOf(SearchHitType.SERIES)),
                            onClearTypes = { cleared++ },
                        ),
                )

            try {
                val all =
                    host
                        .querySelectorAll(".search-types .pill")
                        .asList()
                        .filterIsInstance<HTMLElement>()
                        .first { it.textContent == "All" }
                all.click()
                awaitFrame()

                cleared shouldBe 1
            } finally {
                router.dispose()
            }
        }

        test("See all on a capped group opens that group's own page, carrying the query") {
            val hits = (1..9).map { bookHit("b$it", "Book $it") }
            val [host, router] =
                mountAt(
                    "/search?q=dune",
                    openSearch =
                        fixedSearch(
                            SearchUiState.Results(
                                query = "dune",
                                selectedTypes = emptySet(),
                                result = searchResult(query = "dune", hits = hits),
                            ),
                        ),
                )

            try {
                (host.querySelector(".search-seeall") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/search/books"
                window.location.search shouldBe "?q=dune"
            } finally {
                router.dispose()
            }
        }

        test("/book/{id}/readers lists everyone on that book, under the book's own name") {
            val asked = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/book/b-stormlight/readers",
                    openBookDetail = fixedBookDetail(readyBook()),
                    openBookReaders =
                        fixedBookReaders(
                            readersData(reader(userId = "u1", displayName = "Ada Lovelace", progressPct = 42)),
                            onOpen = { asked += it },
                        ),
                )

            try {
                asked shouldBe ["b-stormlight"]
                host.querySelectorAll(".rdr-row").length shouldBe 1
                (host.querySelector(".crumb a") as HTMLElement).textContent?.trim() shouldBe "The Institute"
                // ⛔ The book's own page must not also be up — `/book/{id}` is a prefix of this route.
                host.querySelector(".bd-head") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("the Readers panel on a book leads to the full list") {
            val many = (1..7).map { reader(userId = "u$it", displayName = "Reader $it", progressPct = it) }
            val [host, router] =
                mountAt(
                    "/book/b-stormlight",
                    openBookDetail = fixedBookDetail(readyBook()),
                    openBookReaders = fixedBookReaders(readersData(*many.toTypedArray())),
                )

            try {
                host.querySelectorAll(".rdr-row").length shouldBe 3

                (host.querySelector(".rdr-all") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/book/b-stormlight/readers"
            } finally {
                router.dispose()
            }
        }

        test("clicking a reader opens their profile") {
            val [host, router] =
                mountAt(
                    "/book/b-stormlight",
                    openBookDetail = fixedBookDetail(readyBook()),
                    openBookReaders = fixedBookReaders(readersData(reader(userId = "u-ada", progressPct = 12))),
                )

            try {
                (host.querySelector(".rdr-row") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/profile/u-ada"
            } finally {
                router.dispose()
            }
        }

        test("/admin/upload renders the picker") {
            val [host, router] = mountAt("/admin/upload", isAdmin = flowOf(true))

            try {
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Upload books"
                host.querySelector(".adm") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("/admin/organize renders the organizer over its loaded rules") {
            val [host, router] =
                mountAt(
                    "/admin/organize",
                    isAdmin = flowOf(true),
                    openOrganize = fixedOrganize(readyOrganize()),
                )

            try {
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "File organization"
                host.textContent.orEmpty() shouldContain "Organize library"
            } finally {
                router.dispose()
            }
        }

        test("the organizer's one-shot confirmations reach the reader once") {
            // ⛔ A Channel, not a state flag: re-collecting must never replay a snackbar the
            // reader already dismissed, which is exactly what a StateFlow<Event?> would do.
            val events = Channel<OrganizeSettingsEvent>(Channel.BUFFERED)
            val toasts = mutableListOf<String>()
            val [_, router] =
                mountAt(
                    "/admin/organize",
                    isAdmin = flowOf(true),
                    openOrganize = fixedOrganize(readyOrganize(), events = events.receiveAsFlow()),
                    onToast = { toasts += it },
                )

            try {
                events.send(OrganizeSettingsEvent.RulesSaved)
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (toasts.isEmpty()) delay(NAV_POLL)
                }
                toasts shouldBe ["Organization settings saved."]

                events.send(OrganizeSettingsEvent.AlreadyOrganized)
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (toasts.size < 2) delay(NAV_POLL)
                }
                toasts[1] shouldBe "Your library is already organized."
            } finally {
                router.dispose()
            }
        }

        test("Upload books and File organization are both reachable from the People page") {
            val [host, router] = mountAt("/admin", isAdmin = flowOf(true), openAdmin = fixedAdmin(readyAdmin()))

            try {
                val links = host.querySelectorAll(".adm-link").asList().filterIsInstance<HTMLElement>()
                links.first { it.textContent?.trim() == "Upload books" }.click()
                awaitFrame()
                window.location.pathname shouldBe "/admin/upload"
            } finally {
                router.dispose()
            }
        }

        test("/admin/invite renders the invite form") {
            val [host, router] = mountAt("/admin/invite", isAdmin = flowOf(true))

            try {
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Invite someone"
                // The People page must not also be up — `/admin` is a prefix of this route.
                host.querySelector(".adm") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("/admin/user/{id} renders that member's page") {
            val asked = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/admin/user/u-ada",
                    isAdmin = flowOf(true),
                    openUserDetail =
                        fixedUserDetail(readyUser(adminUser(displayName = "Ada Lovelace")), onOpen = { asked += it }),
                )

            try {
                asked shouldBe ["u-ada"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Ada Lovelace"
            } finally {
                router.dispose()
            }
        }

        test("/admin/user with nobody named opens nobody") {
            // ⛔ Asserted on the session, not on the markup: a member page that rendered with an
            // empty id would sit in Loading forever and draw nothing a spec could see missing.
            // What matters is that no session was opened at all.
            val asked = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/admin/user",
                    isAdmin = flowOf(true),
                    openUserDetail = fixedUserDetail(readyUser(), onOpen = { asked += it }),
                )

            try {
                asked shouldBe []
                host.querySelector(".usr") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("Invite someone on the People page opens the form") {
            val [host, router] = mountAt("/admin", isAdmin = flowOf(true), openAdmin = fixedAdmin(readyAdmin()))

            try {
                host
                    .querySelectorAll(".adm-link")
                    .asList()
                    .filterIsInstance<HTMLElement>()
                    .first { it.textContent?.trim() == "Invite someone" }
                    .click()
                awaitFrame()

                window.location.pathname shouldBe "/admin/invite"
            } finally {
                router.dispose()
            }
        }

        test("a member's name on the People page opens their page") {
            // ⛔ The name, not the row: the row carries Remove, and a destructive button inside a
            // link is a click away from the wrong outcome.
            val [host, router] =
                mountAt(
                    "/admin",
                    isAdmin = flowOf(true),
                    openAdmin = fixedAdmin(readyAdmin(users = [adminUser(id = "u-ada")])),
                )

            try {
                (host.querySelector(".adm-row-open") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/admin/user/u-ada"
            } finally {
                router.dispose()
            }
        }

        test("somebody who has not joined yet has no page to open") {
            val [host, router] =
                mountAt(
                    "/admin",
                    isAdmin = flowOf(true),
                    openAdmin = fixedAdmin(readyAdmin(pendingUsers = [adminUser(id = "u-pending")])),
                )

            try {
                // The pending row renders, and its name is plain text rather than a control.
                host.textContent.orEmpty() shouldContain "Ada Lovelace"
                host.querySelector(".adm-row-open") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("/book/{id}/chapters renders the chapter editor, not the book's page") {
            val recorder = RecordingChapterEditor()
            val [host, router] = mountAt("/book/b-stormlight/chapters", openChapterEditor = recorder.open)

            try {
                recorder.requestedIds shouldBe ["b-stormlight"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Edit chapters"
                // ⛔ The book's own page must not also be up. `/book/{id}` is a prefix of this
                // route, and a branch order that tests it first makes the editor unreachable.
                host.querySelector(".bd-head") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("Edit chapters on a book's chapters pane opens the editor") {
            val [host, router] =
                mountAt("/book/b-stormlight/map", openBookDetail = fixedBookDetail(readyBook()))

            try {
                (host.querySelector(".bd-chapters-edit button") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/book/b-stormlight/chapters"
            } finally {
                router.dispose()
            }
        }

        test("a saved chapter set lands back on the book it belongs to") {
            val recorder = RecordingChapterEditor(flowOf(ChapterEditorEvent.Saved))
            val [_, router] = mountAt("/book/b-stormlight/chapters", openChapterEditor = recorder.open)

            try {
                awaitFrame()

                window.location.pathname shouldBe "/book/b-stormlight"
            } finally {
                router.dispose()
            }
        }

        // ⛔ The editor holds the only copy of the reader's unsaved work, so Back is a question
        // rather than a navigation while the draft is dirty.
        test("leaving a dirty chapter draft asks before it is thrown away") {
            val recorder = RecordingChapterEditor(chapters = [chapter("c1", "One", 0L, 1_000L)])
            val [host, router] = mountAt("/book/b-stormlight/chapters", openChapterEditor = recorder.open)

            try {
                awaitFrame()
                host
                    .querySelectorAll("button")
                    .asList()
                    .filterIsInstance<HTMLButtonElement>()
                    .first { it.textContent?.trim() == "Back" }
                    .click()
                awaitFrame()

                host
                    .querySelector("dialog")
                    .shouldNotBeNull()
                    .textContent
                    .shouldNotBeNull() shouldContain
                    "The changes you made here will be lost."
                window.location.pathname shouldBe "/book/b-stormlight/chapters"
                recorder.resets shouldBe []

                host
                    .querySelectorAll("dialog button")
                    .asList()
                    .filterIsInstance<HTMLButtonElement>()
                    .first { it.textContent?.trim() == "Discard" }
                    .click()
                awaitFrame()

                recorder.resets.size shouldBe 1
                window.location.pathname shouldBe "/book/b-stormlight"
            } finally {
                router.dispose()
            }
        }

        // ⛔ A refused save must SAY which row is wrong. The ViewModel reports the problems and
        // nothing else on the page would: `SaveFailed` goes to the error bus, but `Invalid` means
        // nothing ever left the device.
        test("a chapter set refused before it is sent names the row responsible") {
            val recorder =
                RecordingChapterEditor(
                    events = flowOf(ChapterEditorEvent.Invalid([ChapterSetProblem.BlankTitle("c2")])),
                    chapters = [chapter("c1", "One", 0L, 1_000L), chapter("c2", "", 1_000L, 1_000L)],
                )
            val [host, router] = mountAt("/book/b-stormlight/chapters", openChapterEditor = recorder.open)

            try {
                awaitFrame()

                host.querySelector(".ched-problem")?.textContent shouldBe "Chapter 2 needs a title."
                window.location.pathname shouldBe "/book/b-stormlight/chapters"
            } finally {
                router.dispose()
            }
        }

        test("/book/{id}/match opens Match details for that book, and not the book's own page") {
            val opened = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/book/b-kings/match",
                    openBookDetail = fixedBookDetail(readyBook()),
                    matchDetails = fixedMatchDetails(opened = { opened += it }),
                )

            try {
                awaitFrame()

                opened shouldBe ["b-kings"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Match details"
                host.querySelector(".bd-head") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("/book/{id}/match?view=compare is Compare editions over the same session") {
            val opened = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/book/b-kings/match?view=compare",
                    matchDetails = fixedMatchDetails(opened = { opened += it }),
                )

            try {
                awaitFrame()

                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Compare editions"
                opened shouldBe ["b-kings"]
            } finally {
                router.dispose()
            }
        }

        test("Match details on a book's page opens Match details") {
            val [host, router] = mountAt("/book/b-kings", openBookDetail = fixedBookDetail(readyBook()))

            try {
                // In the More menu now (spec §2.7), not a hero icon button.
                (host.querySelector(".bd-actions .bd-menu") as HTMLElement).click()
                awaitFrame()
                host
                    .querySelectorAll(".menu-i")
                    .asList()
                    .map { it as HTMLElement }
                    .first { it.textContent?.trim() == "Match details…" }
                    .click()
                awaitFrame()

                window.location.pathname shouldBe "/book/b-kings/match"
            } finally {
                router.dispose()
            }
        }

        test("Book Detail shows the receipt Match details left") {
            val receipt =
                MutableStateFlow<MatchReceiptUiState>(
                    MatchReceiptUiState.Shown(receipt(), undoing = false, undoError = null),
                )
            val [host, router] =
                mountAt(
                    "/book/b-kings",
                    openBookDetail = fixedBookDetail(readyBook()),
                    matchDetails = fixedMatchDetails(receipt = fixedMatchReceipt(state = receipt)),
                )

            try {
                awaitFrame()

                host.querySelector(".bmx-receipt .bmx-receipt-t")?.textContent shouldBe
                    "Changed 5 fields, cover from Hardcover, 16 chapter names"
            } finally {
                router.dispose()
            }
        }

        test("a deleted book leaves its own page for the library, and says why") {
            // ⛔ The book's row is about to vanish when the tombstone syncs. Staying would leave the
            // reader on a page describing a book that no longer exists; leaving silently would read
            // as the app losing their place.
            val navActions = Channel<BookDetailNavAction>(Channel.BUFFERED)
            val toasts = mutableListOf<String>()
            val [_, router] =
                mountAt(
                    "/book/b-kings",
                    openBookDetail = fixedBookDetail(readyBook(), navActions = navActions.receiveAsFlow()),
                    onToast = { toasts += it },
                )

            try {
                awaitFrame()
                navActions.send(BookDetailNavAction.BookDeleted)
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (window.location.pathname != "/library") delay(NAV_POLL)
                }

                window.location.pathname shouldBe "/library"
                toasts shouldBe ["“The Institute” was deleted."]
            } finally {
                router.dispose()
            }
        }

        test("an applied match lands back on the book it changed") {
            val applied = Channel<BookMatchEvent>(Channel.BUFFERED)
            applied.trySend(BookMatchEvent.Applied(MatchReceipt("r-1", 0, [], undoable = true)))
            val [_, router] =
                mountAt(
                    "/book/b-kings/match",
                    openBookDetail = fixedBookDetail(readyBook()),
                    matchDetails =
                        fixedMatchDetails(match = {
                            fixedBookMatch(MutableStateFlow(results()), events = applied.receiveAsFlow())
                        }),
                )

            try {
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (window.location.pathname != "/book/b-kings") delay(NAV_POLL)
                }

                window.location.pathname shouldBe "/book/b-kings"
            } finally {
                router.dispose()
            }
        }

        // MARK: multi-select over the library

        test("the bulk bar appears once selection is on, and counts what is picked") {
            val [host, router] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "Kings")])),
                    openMultiSelect = fixedMultiSelect(selectionMode = SelectionMode.Active(setOf("b1", "b2"))),
                )

            try {
                host.querySelector(".bulk")?.textContent.shouldNotBeNull() shouldContain "2 selected"
            } finally {
                router.dispose()
            }
        }

        test("no bar while selection is off") {
            val [host, router] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "Kings")])),
                    openMultiSelect = fixedMultiSelect(selectionMode = SelectionMode.None),
                )

            try {
                host.querySelector(".bulk").shouldBeNull()
            } finally {
                router.dispose()
            }
        }

        // ⛔ Nothing selected means no actions, not disabled ones. The bar is already saying
        // "0 selected"; a row of greyed-out verbs under that says nothing the count has not.
        test("an empty selection offers a count and a way out, and no verbs") {
            val [host, router] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "Kings")])),
                    openMultiSelect = fixedMultiSelect(selectionMode = SelectionMode.Active(emptySet())),
                )

            try {
                host.querySelector(".bulk").shouldNotBeNull()
                // Select all chooses books rather than acting on them, so it is offered with nothing picked.
                host.querySelectorAll(".bulk-b:not(.bulk-all)").asList().size shouldBe 0
                host.querySelector(".bulk-all")!!.getAttribute("aria-label") shouldBe "Select all 1"
            } finally {
                router.dispose()
            }
        }

        // Collections are admin-managed, the same rule Book Detail's own collection picker follows.
        test("only an admin is offered bulk edit and collections") {
            val books = [contractBook("b1", "Kings")]
            val member =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = books)),
                    openMultiSelect =
                        fixedMultiSelect(selectionMode = SelectionMode.Active(setOf("b1")), isAdmin = false),
                )
            try {
                member.first
                    .querySelectorAll(".bulk-b:not(.bulk-all)")
                    .asList()
                    .map { it.textContent } shouldBe
                    ["Add to shelf"]
            } finally {
                member.second.dispose()
            }

            val admin =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = books)),
                    openMultiSelect =
                        fixedMultiSelect(selectionMode = SelectionMode.Active(setOf("b1")), isAdmin = true),
                )
            try {
                admin.first
                    .querySelectorAll(".bulk-b:not(.bulk-all)")
                    .asList()
                    .map { it.textContent } shouldBe
                    ["Edit", "Add to shelf", "Add to collection"]
            } finally {
                admin.second.dispose()
            }
        }

        test("the shelf picker lists the reader's shelves and reports the one chosen") {
            val picked = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "Kings")])),
                    openMultiSelect =
                        fixedMultiSelect(
                            selectionMode = SelectionMode.Active(setOf("b1", "b2")),
                            myShelves = [testShelf("s1", "Winter reading")],
                            onAddToShelf = { picked += it },
                        ),
                )

            try {
                host
                    .querySelectorAll(".bulk-b")
                    .asList()
                    .filterIsInstance<HTMLButtonElement>()
                    .first { it.textContent == "Add to shelf" }
                    .click()
                awaitFrame()

                host.querySelector("dialog")?.textContent.shouldNotBeNull() shouldContain "2 books"
                val target = host.querySelector(".sel-target") as HTMLButtonElement
                target.textContent.shouldNotBeNull() shouldContain "Winter reading"
                target.click()
                awaitFrame()

                picked shouldBe ["s1"]
            } finally {
                router.dispose()
            }
        }

        // ⛔ A picker with no create path strands the reader whose first bulk action is exactly the
        // reason they want a new shelf.
        test("the shelf picker can make a new shelf and add to it in one step") {
            val created = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "Kings")])),
                    openMultiSelect =
                        fixedMultiSelect(
                            selectionMode = SelectionMode.Active(setOf("b1")),
                            onCreateShelfAndAdd = { created += it },
                        ),
                )

            try {
                host
                    .querySelectorAll(".bulk-b")
                    .asList()
                    .filterIsInstance<HTMLButtonElement>()
                    .first { it.textContent == "Add to shelf" }
                    .click()
                awaitFrame()

                host.querySelector(".empty-line")?.textContent shouldBe "You have no shelves yet."

                val field = host.querySelector("#sel-new-name") as HTMLInputElement
                field.value = "Winter reading"
                field.dispatchEvent(Event("input", EventInit(bubbles = true)))
                awaitFrame()

                host
                    .querySelectorAll("dialog button")
                    .asList()
                    .filterIsInstance<HTMLButtonElement>()
                    .first { it.textContent == "Create and add" }
                    .click()
                awaitFrame()

                created shouldBe ["Winter reading"]
            } finally {
                router.dispose()
            }
        }

        // ⛔ A blank name cannot create anything. Sabotage proved the earlier spec never exercised
        // this: it typed a name before pressing, so a Create that accepted "" passed it.
        test("creating is refused until the new shelf has a name") {
            val [host, router] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "Kings")])),
                    openMultiSelect = fixedMultiSelect(selectionMode = SelectionMode.Active(setOf("b1"))),
                )

            try {
                host
                    .querySelectorAll(".bulk-b")
                    .asList()
                    .filterIsInstance<HTMLButtonElement>()
                    .first { it.textContent == "Add to shelf" }
                    .click()
                awaitFrame()

                val create =
                    host
                        .querySelectorAll("dialog button")
                        .asList()
                        .filterIsInstance<HTMLButtonElement>()
                        .first { it.textContent == "Create and add" }
                create.hasAttribute("disabled") shouldBe true

                val field = host.querySelector("#sel-new-name") as HTMLInputElement
                field.value = "   "
                field.dispatchEvent(Event("input", EventInit(bubbles = true)))
                awaitFrame()

                host
                    .querySelectorAll("dialog button")
                    .asList()
                    .filterIsInstance<HTMLButtonElement>()
                    .first { it.textContent == "Create and add" }
                    .hasAttribute("disabled") shouldBe true
            } finally {
                router.dispose()
            }
        }

        test("a completed bulk action is confirmed with the number the reader cannot see") {
            val said = mutableListOf<String>()
            val [_, router] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "Kings")])),
                    openMultiSelect =
                        fixedMultiSelect(
                            selectionMode = SelectionMode.Active(setOf("b1")),
                            events = flowOf(BookMultiSelectEvent.BooksAddedToShelf(count = 12)),
                        ),
                    onToast = { said += it },
                )

            try {
                awaitFrame()

                said shouldBe ["12 books added to shelf"]
            } finally {
                router.dispose()
            }
        }

        // MARK: the bulk editor

        test("Edit on the bulk bar carries the selection into the editor's URL") {
            val [host, router] =
                mountAt(
                    "/library",
                    openLibrary = fakeLibrary(contractLibrary(books = [contractBook("b1", "Kings")])),
                    // Bulk edit is an admin's.
                    openMultiSelect =
                        fixedMultiSelect(selectionMode = SelectionMode.Active(setOf("b1", "b2")), isAdmin = true),
                )

            try {
                host
                    .querySelectorAll(".bulk-b")
                    .asList()
                    .filterIsInstance<HTMLButtonElement>()
                    .first { it.textContent == "Edit" }
                    .click()
                awaitFrame()

                window.location.pathname shouldBe "/books/edit"
                // ⛔ The ids ride the query, and all of them do: an editor opened over a subset of
                // what was picked would write to fewer books than the reader chose.
                window.location.search shouldContain "ids=b1,b2"
            } finally {
                router.dispose()
            }
        }

        test("/books/edit?ids=… opens the editor over exactly those books") {
            val [host, router] =
                mountAt(
                    "/books/edit?ids=b1,b2,b3",
                    openBulkEdit = fixedBulkEdit(editing(bookCount = 3)),
                )

            try {
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Edit 3 books"
            } finally {
                router.dispose()
            }
        }

        // ⛔ No ids is not an empty editor — it is not this route at all. A bulk editor over nothing
        // would offer a Change button with no books behind it.
        //
        // ⛔ Asserts on `.bke`, the editor's own container, NOT on `.page-t`. The default session is
        // Loading, which draws a skeleton and no title — so a `.page-t` assertion passed even when
        // the route DID match, which sabotage proved.
        test("/books/edit with no ids is not the editor") {
            val [host, router] = mountAt("/books/edit")

            try {
                host.querySelector(".bke") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("a finished bulk edit says what it changed and lands back on the library") {
            val said = mutableListOf<String>()
            val [_, router] =
                mountAt(
                    "/books/edit?ids=b1,b2",
                    openBulkEdit =
                        fixedBulkEdit(
                            state = editing(bookCount = 2),
                            events = flowOf(BulkEditEvent.Applied(changedCount = 2)),
                        ),
                    onToast = { said += it },
                )

            try {
                awaitFrame()

                said shouldBe ["2 books updated"]
                window.location.pathname shouldBe "/library"
            } finally {
                router.dispose()
            }
        }

        // ⛔ There is no rollback, so a failure that does not name how many books were already
        // committed leaves the reader unable to tell what state their library is in.
        test("a bulk edit that stopped partway says how far it got") {
            val said = mutableListOf<String>()
            val [_, router] =
                mountAt(
                    "/books/edit?ids=b1,b2",
                    openBulkEdit =
                        fixedBulkEdit(
                            state = editing(bookCount = 2),
                            events =
                                flowOf(
                                    BulkEditEvent.Failed(
                                        error = InternalError(debugInfo = "nope"),
                                        appliedCount = 7,
                                    ),
                                ),
                        ),
                    onToast = { said += it },
                )

            try {
                awaitFrame()

                said.single() shouldContain "Stopped after 7 books"
                window.location.pathname shouldBe "/library"
            } finally {
                router.dispose()
            }
        }

        test("/contributor/{id} renders the detail page for that id") {
            val recorder = RecordingContributorDetail()
            val [host, router] = mountAt("/contributor/c-king", openContributorDetail = recorder.open)

            try {
                recorder.requestedIds shouldBe ["c-king"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Contributor c-king"
            } finally {
                router.dispose()
            }
        }

        test("Delete on a contributor page reaches the session, not just the page") {
            // ⛔ At the root deliberately. A page spec proves the dialog calls the lambda it was
            // handed; only this proves `WebAppRoot` handed it the session's. Wiring a page to a
            // no-op is the shape of every gap this parity work has closed.
            var deleted = 0
            val [host, router] =
                mountAt(
                    "/contributor/c-king",
                    openContributorDetail =
                        fixedContributorDetail(
                            readyContributor(name = "Stephen King"),
                            onConfirmDelete = { deleted++ },
                        ),
                )

            try {
                (host.querySelector(".cd-delete") as HTMLElement).click()
                awaitFrame()
                (host.querySelector("dialog") as HTMLDialogElement)
                    .querySelectorAll("button")
                    .asList()
                    .filterIsInstance<HTMLElement>()
                    .first { it.textContent?.trim() == "Delete" }
                    .click()
                awaitFrame()

                deleted shouldBe 1
            } finally {
                router.dispose()
            }
        }

        test("a deleted contributor takes the reader off the page that described them") {
            // ⛔ `replace`, not `navigate`: Back must not return to the page of someone who no
            // longer exists. The ViewModel emits Deleted and the router has to obey it — without
            // this the reader is left looking at the remains of a person they just removed.
            val deletedActions = MutableSharedFlow<ContributorDetailNavAction>(replay = 1)
            deletedActions.tryEmit(ContributorDetailNavAction.Deleted)
            val [_, router] =
                mountAt(
                    "/contributor/c-king",
                    openContributorDetail =
                        fixedContributorDetail(readyContributor(), navActions = deletedActions),
                )

            try {
                awaitFrame()
                window.location.pathname shouldBe "/library/contributors"
            } finally {
                router.dispose()
            }
        }

        test("/contributor/{id}/books opens that person's list in the role the query names") {
            val recorder = RecordingContributorBooks()
            val [host, router] =
                mountAt("/contributor/c-king/books?role=narrator", openContributorBooks = recorder.open)

            try {
                recorder.requested shouldBe ["c-king" to "narrator"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Role narrator"
            } finally {
                router.dispose()
            }
        }

        test("a books route with no role at all falls back to author rather than rendering nothing") {
            val recorder = RecordingContributorBooks()
            val [host, router] = mountAt("/contributor/c-king/books", openContributorBooks = recorder.open)

            try {
                recorder.requested shouldBe ["c-king" to "author"]
                host.querySelector(".cb") shouldNotBe null
            } finally {
                router.dispose()
            }
        }

        // ⛔ The regression the two-chip `parseContributorRole` would cause if it were reused here:
        // it folds every role but Narrator into Author, so an Editor link would quietly open the
        // Author list under an Editor heading.
        test("a books route for a role beyond the two the Contributors list offers keeps that role") {
            val recorder = RecordingContributorBooks()
            val [_, router] = mountAt("/contributor/c-king/books?role=editor", openContributorBooks = recorder.open)

            try {
                recorder.requested shouldBe ["c-king" to "editor"]
            } finally {
                router.dispose()
            }
        }

        test("a junk role opens the author list rather than a page with no books in it") {
            val recorder = RecordingContributorBooks()
            val [_, router] = mountAt("/contributor/c-king/books?role=banana", openContributorBooks = recorder.open)

            try {
                recorder.requested shouldBe ["c-king" to "author"]
            } finally {
                router.dispose()
            }
        }

        // The prefix regression: /contributor/{id}/books is also a /contributor/{id}, so a branch
        // order that tests the bare detail route first makes the book list unreachable by link.
        test("/contributor/{id} still renders the detail page now that a sub-route shares its prefix") {
            val detail = RecordingContributorDetail()
            val books = RecordingContributorBooks()
            val [host, router] =
                mountAt("/contributor/c-king", openContributorDetail = detail.open, openContributorBooks = books.open)

            try {
                detail.requestedIds shouldBe ["c-king"]
                books.requested shouldBe []
                host.querySelector(".cb") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("View all on a role panel navigates to that role's book list") {
            val books = RecordingContributorBooks()
            val [host, router] =
                mountAt(
                    "/contributor/c-king",
                    openContributorDetail =
                        fixedContributorDetail(
                            readyContributor(roleSections = [roleSection(bookCount = 40)]),
                        ),
                    openContributorBooks = books.open,
                )

            try {
                (host.querySelector(".cd-view-all") as HTMLElement).click()
                awaitFrame()

                router.current.segments shouldBe ["contributor", "c-king", "books"]
                books.requested shouldBe ["c-king" to "author"]
            } finally {
                router.dispose()
            }
        }

        // The session is keyed on the role as well as the id. Keyed on the id alone, this second
        // navigation reuses the first session and the reader reads Author books under Narrated By.
        test("switching role on the same person opens a second session, not the first one again") {
            val recorder = RecordingContributorBooks()
            val [_, router] =
                mountAt("/contributor/c-king/books?role=author", openContributorBooks = recorder.open)

            try {
                router.navigate(Route(["contributor", "c-king", "books"], mapOf("role" to "narrator")))
                awaitFrame()

                recorder.requested shouldBe ["c-king" to "author", "c-king" to "narrator"]
            } finally {
                router.dispose()
            }
        }

        test("selecting a contributor row on the list navigates to that contributor's page") {
            val [host, router] =
                mountAt(
                    "/library/contributors",
                    openLibrary = fakeLibrary(contractLibrary(authors = [contributor("c1", "Andy Weir", 3)])),
                )

            try {
                (host.querySelector(".contrib-row") as HTMLElement).click()

                window.location.pathname shouldBe "/contributor/c1"
            } finally {
                router.dispose()
            }
        }

        test("/contributor/{id}/match opens Match details for that person, not their page") {
            val opened = mutableListOf<String>()
            val [host, router] =
                mountAt("/contributor/c-king/match", matchDetails = fixedMatchDetails(opened = { opened += it }))

            try {
                awaitFrame()

                opened shouldBe ["c-king"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Match details"
                // ⛔ `/contributor/{id}` is a prefix of this route; a branch order that tests it
                // first makes Match details unreachable by link.
                host.querySelector(".cd-hero") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("Match details on a contributor's page opens Match details") {
            val [host, router] =
                mountAt("/contributor/c-king", openContributorDetail = fixedContributorDetail(readyContributor()))

            try {
                (host.querySelector("button[aria-label=\"Match details\"]") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/contributor/c-king/match"
            } finally {
                router.dispose()
            }
        }

        test("an applied person match lands back on the person it changed") {
            val applied = Channel<PersonMatchEvent>(Channel.BUFFERED)
            applied.trySend(PersonMatchEvent.Applied(MatchReceipt("r-p", 0, [], undoable = true)))
            val [_, router] =
                mountAt(
                    "/contributor/c-king/match",
                    matchDetails =
                        fixedMatchDetails(person = {
                            fixedPersonMatch(MutableStateFlow(andyResults()), events = applied.receiveAsFlow())
                        }),
                )

            try {
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (window.location.pathname != "/contributor/c-king") delay(NAV_POLL)
                }

                window.location.pathname shouldBe "/contributor/c-king"
            } finally {
                router.dispose()
            }
        }

        test("Edit by hand, when no source has a profile, opens the person's own form") {
            val [host, router] =
                mountAt(
                    "/contributor/c-king/match",
                    matchDetails = fixedMatchDetails(person = { fixedPersonMatch(MutableStateFlow(noProfiles())) }),
                )

            try {
                awaitFrame()
                (host.querySelectorAll("button").asList().first { it.textContent?.trim() == "Edit by hand" } as HTMLElement)
                    .click()
                awaitFrame()

                window.location.pathname shouldBe "/contributor/c-king/edit"
            } finally {
                router.dispose()
            }
        }

        test("the contributor page shows the receipt Match details left, focused, with Undo and no See what changed") {
            val receipt =
                MutableStateFlow<MatchReceiptUiState>(
                    MatchReceiptUiState.Shown(personReceipt(), undoing = false, undoError = null),
                )
            val calls = mutableListOf<String>()
            val opened = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/contributor/c-king",
                    openContributorDetail = fixedContributorDetail(readyContributor(name = "Ray Porter")),
                    matchDetails =
                        fixedMatchDetails(receipt = { id ->
                            opened += id
                            fixedMatchReceipt(state = receipt, undo = { calls += "undo" })(id)
                        }),
                )

            try {
                awaitFrame()
                awaitFrame()

                opened shouldBe ["c-king"]
                val region = host.querySelector(".bmx-receipt") as HTMLElement
                region.querySelector(".bmx-receipt-t")?.textContent shouldBe "Changed photo and biography for Ray Porter"
                document.activeElement shouldBe region
                region
                    .querySelectorAll("button")
                    .asList()
                    .map { it.textContent?.trim() }
                    .contains("See what changed") shouldBe
                    false
                (region.querySelectorAll("button").asList().first { it.textContent?.trim() == "Undo" } as HTMLElement).click()
                calls shouldBe ["undo"]

                receipt.value = MatchReceiptUiState.Undone
                awaitFrame()
                awaitFrame()

                region.querySelector(".bmx-receipt-t")?.textContent shouldBe "Match undone. Everything it changed is back."
                document.activeElement shouldBe region
            } finally {
                router.dispose()
            }
        }

        test("/contributor/{id}/edit renders the form over that contributor, not their page") {
            val recorder = RecordingContributorEdit()
            val [host, router] = mountAt("/contributor/c-king/edit", openContributorEdit = recorder.open)

            try {
                recorder.requestedIds shouldBe ["c-king"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Person c-king"
                // ⛔ The detail page must not also be up. `/contributor/{id}` is a prefix of this
                // route, and a branch order that tests it first makes the form unreachable by link.
                host.querySelector(".cd-hero") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("the pencil on a contributor's page opens the form over them") {
            val [host, router] =
                mountAt("/contributor/c-king", openContributorDetail = fixedContributorDetail(readyContributor()))

            try {
                (host.querySelector(".cd-edit") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/contributor/c-king/edit"
            } finally {
                router.dispose()
            }
        }

        test("leaving the form lands back on the contributor it was editing") {
            val recorder = RecordingContributorEdit(flowOf(ContributorEditNavAction.NavigateBack))
            val [_, router] = mountAt("/contributor/c-king/edit", openContributorEdit = recorder.open)

            try {
                awaitFrame()

                window.location.pathname shouldBe "/contributor/c-king"
            } finally {
                router.dispose()
            }
        }

        // ⛔ `replace`, not `navigate`. A merge can delete the contributor being edited — the
        // rename-collision path folds them into someone else — so a pushed entry would send Back
        // to the editor of a contributor that no longer exists.
        test("a merge lands on the survivor, and Back does not return to the deleted one") {
            // ⛔ One-shot, not `flowOf`. A cold flow re-emits to the session that a Back would
            // remount, which redirects forward again and hides the pushed entry — sabotage proved
            // `navigate` in place of `replace` survived this spec until the merge fired once.
            val merged = Channel<ContributorEditNavAction>(Channel.BUFFERED)
            merged.trySend(ContributorEditNavAction.NavigateToMerged(ContributorId("c-bachman")))
            val recorder = RecordingContributorEdit(merged.receiveAsFlow())
            // Two pushes, so what lies behind the editor is known: `mountAt` replaces the entry it
            // lands on, and every spec here shares one window, so without this Back returns to
            // whatever an earlier spec happened to push. `history.length` cannot stand in for it —
            // the browser caps the stack, so a push stops growing it long before this spec runs.
            window.history.pushState(null, "", MERGE_SENTINEL_PATH)
            window.history.pushState(null, "", MERGE_SENTINEL_PATH)
            val [_, router] = mountAt("/contributor/c-king/edit", openContributorEdit = recorder.open)

            try {
                awaitFrame()

                window.location.pathname shouldBe "/contributor/c-bachman"

                window.history.back()
                // history.back() is asynchronous; a frame is not enough to see popstate land.
                delay(POPSTATE_SETTLE_MS)

                window.location.pathname shouldBe MERGE_SENTINEL_PATH
            } finally {
                router.dispose()
            }
        }

        test("switching contributor id opens a new session rather than reusing the old one's") {
            // The list-row test above only proves the gesture navigates; this closes the gap that
            // mattered for Task A2's facet-role session — a bare `remember { }` here would show
            // the first person's page forever, no matter which id the URL named next.
            val recorder = RecordingContributorDetail()
            val [host, router] = mountAt("/contributor/c1", openContributorDetail = recorder.open)

            try {
                recorder.requestedIds shouldBe ["c1"]

                router.navigate(Route(["contributor", "c2"]))
                awaitFrame()

                recorder.requestedIds shouldBe ["c1", "c2"]
            } finally {
                router.dispose()
            }
        }

        test("/series/{id} renders the detail page for that id") {
            val recorder = RecordingSeriesDetail()
            val [host, router] = mountAt("/series/s-cosmere", openSeriesDetail = recorder.open)

            try {
                recorder.requestedIds shouldBe ["s-cosmere"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Series s-cosmere"
            } finally {
                router.dispose()
            }
        }

        test("/series/{id}/edit renders the form over that series, not its page") {
            val recorder = RecordingSeriesEdit()
            val [host, router] = mountAt("/series/s-cosmere/edit", openSeriesEdit = recorder.open)

            try {
                recorder.requestedIds shouldBe ["s-cosmere"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Series s-cosmere"
                // ⛔ The detail page must not also be up. `/series/{id}` is a prefix of this route,
                // and a branch order that tests it first makes the form unreachable by link.
                host.querySelector(".sd-head") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("the pencil on a series page opens the form over it") {
            val [host, router] =
                mountAt(
                    "/series/s-cosmere",
                    openSeriesDetail = fixedSeriesDetail(readySeries(canEditMetadata = true)),
                )

            try {
                (host.querySelector(".sd-edit") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/series/s-cosmere/edit"
            } finally {
                router.dispose()
            }
        }

        test("leaving the series form lands back on the series it was editing") {
            val recorder = RecordingSeriesEdit(flowOf(SeriesEditNavAction.NavigateBack))
            val [_, router] = mountAt("/series/s-cosmere/edit", openSeriesEdit = recorder.open)

            try {
                awaitFrame()

                window.location.pathname shouldBe "/series/s-cosmere"
            } finally {
                router.dispose()
            }
        }

        // ⛔ `replace`, not `navigate`. A series merge deletes the series being edited, so a pushed
        // entry would send Back to the editor of a series that no longer exists. See the
        // contributor spec above for why the action fires once and a known entry is pushed first.
        test("a series merge lands on the survivor, and Back does not return to the deleted one") {
            val merged = Channel<SeriesEditNavAction>(Channel.BUFFERED)
            merged.trySend(SeriesEditNavAction.NavigateToMerged(SeriesId("s-mistborn")))
            val recorder = RecordingSeriesEdit(merged.receiveAsFlow())
            window.history.pushState(null, "", MERGE_SENTINEL_PATH)
            window.history.pushState(null, "", MERGE_SENTINEL_PATH)
            val [_, router] = mountAt("/series/s-cosmere/edit", openSeriesEdit = recorder.open)

            try {
                awaitFrame()

                window.location.pathname shouldBe "/series/s-mistborn"

                window.history.back()
                // history.back() is asynchronous; a frame is not enough to see popstate land.
                delay(POPSTATE_SETTLE_MS)

                window.location.pathname shouldBe MERGE_SENTINEL_PATH
            } finally {
                router.dispose()
            }
        }

        // A series is reached FROM the library and belongs to it. Leaving no sidebar entry lit
        // reads as having navigated out of the app entirely.
        test("a series page keeps Library lit in the sidebar") {
            val [host, router] = mountAt("/series/s-cosmere", openSeriesDetail = fixedSeriesDetail(readySeries()))

            try {
                navItem(host, "Library").classList.contains("on") shouldBe true
            } finally {
                router.dispose()
            }
        }

        // My shelves is reached from Home's See all; it belongs to Home, so Home stays lit (the phone bar too).
        test("the My shelves list keeps Home lit") {
            val [host, router] = mountAt("/shelves")

            try {
                navItem(host, "Home").classList.contains("on") shouldBe true
            } finally {
                router.dispose()
            }
        }

        // A breadcrumb step pushes the ancestor's page, so Back still returns to the child.
        test("a series path step opens that ancestor's page") {
            val [host, router] =
                mountAt(
                    "/series/era1",
                    openSeriesDetail =
                        fixedSeriesDetail(
                            readySeries(seriesId = "era1", seriesName = "Mistborn Era 1").copy(
                                ancestors =
                                    [
                                        com.calypsan.listenup.client.presentation.seriesdetail
                                            .SeriesCrumb("cosmere", "Cosmere"),
                                    ],
                            ),
                        ),
                )

            try {
                (host.querySelectorAll("nav.sd-path a").item(1) as HTMLElement).click()

                window.location.pathname shouldBe "/series/cosmere"
            } finally {
                router.dispose()
            }
        }

        // The page's actions reach the ViewModel through the session, not just its state.
        test("folding a group on the series page reaches the session") {
            val toggled = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/series/cosmere",
                    openSeriesDetail =
                        fixedSeriesDetail(
                            com.calypsan.listenup.web.features.seriesdetail
                                .groupedCosmere(),
                            onToggleSection = { toggled += it },
                        ),
                )

            try {
                (host.querySelector(".sd-show-all") as HTMLElement).click()

                toggled shouldBe ["elantris"]
            } finally {
                router.dispose()
            }
        }

        test("switching series id opens a new session rather than reusing the old one's") {
            val recorder = RecordingSeriesDetail()
            val [host, router] = mountAt("/series/s1", openSeriesDetail = recorder.open)

            try {
                recorder.requestedIds shouldBe ["s1"]

                router.navigate(Route(["series", "s2"]))
                awaitFrame()

                recorder.requestedIds shouldBe ["s1", "s2"]
            } finally {
                router.dispose()
            }
        }

        test("a series name in a book's path opens that series") {
            val [host, router] =
                mountAt(
                    "/book/42",
                    openBookDetail =
                        fixedBookDetail(
                            readyBook(
                                series = [BookSeries(seriesId = "s-cosmere", seriesName = "The Cosmere", sequence = 7.0)],
                            ),
                        ),
                )

            try {
                (host.querySelector(".bd-series-link") as HTMLElement).click()

                window.location.pathname shouldBe "/series/s-cosmere"
            } finally {
                router.dispose()
            }
        }

        test("a series card on a contributor's page opens that series") {
            val [host, router] =
                mountAt(
                    "/contributor/c-king",
                    openContributorDetail =
                        fixedContributorDetail(readyContributor(series = [seriesWithBooks(id = "s-dt")])),
                )

            try {
                (host.querySelector(".cd-series-card") as HTMLElement).click()

                window.location.pathname shouldBe "/series/s-dt"
            } finally {
                router.dispose()
            }
        }

        test("/notifications renders the inbox") {
            val [host, router] =
                mountAt(
                    "/notifications",
                    openNotifications = fixedNotifications(NotificationsUiState.Data([notification()])),
                )

            try {
                (host.querySelector(".ntf-t") as HTMLElement).textContent shouldBe "Registration waiting"
            } finally {
                router.dispose()
            }
        }

        // The badge is the only thing on the shell that says there is anything to look at.
        test("the sidebar bell carries the unread count") {
            val [host, router] = mountAt("/", openNotificationBell = fixedNotificationBell(unreadCount = 3))

            try {
                (host.querySelector(".nav-badge") as HTMLElement).textContent shouldBe "3"
            } finally {
                router.dispose()
            }
        }

        // A zero badge is a red dot claiming something is waiting when nothing is.
        test("a read inbox shows no badge at all") {
            val [host, router] = mountAt("/", openNotificationBell = fixedNotificationBell(unreadCount = 0))

            try {
                host.querySelector(".nav-badge") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("a three-digit count stops being a number and says so") {
            val [host, router] = mountAt("/", openNotificationBell = fixedNotificationBell(unreadCount = 128))

            try {
                (host.querySelector(".nav-badge") as HTMLElement).textContent shouldBe "99+"
            } finally {
                router.dispose()
            }
        }

        // The held count rides Library, in amber, for as long as anything waits.
        test("the sidebar Library carries the held count") {
            val [host, router] = mountAt("/", openInboxBadge = fixedInboxBadge(heldCount = 3))

            try {
                val badge = host.querySelector(".nav-i[href='/library'] .nav-badge") as HTMLElement
                badge.textContent shouldBe "3"
                badge.classList.contains("is-held") shouldBe true
            } finally {
                router.dispose()
            }
        }

        test("nothing held, no Library badge") {
            val [host, router] = mountAt("/", openInboxBadge = fixedInboxBadge(heldCount = 0))

            try {
                host.querySelector(".nav-i[href='/library'] .nav-badge") shouldBe null
            } finally {
                router.dispose()
            }
        }

        test("opening a notification marks it read") {
            val marked = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/notifications",
                    openNotifications =
                        fixedNotifications(
                            NotificationsUiState.Data([notification(id = "n9")]),
                            onMarkRead = { marked += it },
                        ),
                )

            try {
                (host.querySelector(".ntf-row") as HTMLElement).click()

                marked shouldBe ["n9"]
            } finally {
                router.dispose()
            }
        }

        // The destination comes from the shared tap mapping, so the browser cannot disagree with
        // the phone about where a notification goes. Web's Admin page IS the approvals surface,
        // and the request sits below the fold — so the link names the section, not just the page.
        test("a pending-registration notification lands on Admin's pending requests") {
            val [host, router] =
                mountAt(
                    "/notifications",
                    isAdmin = flowOf(true),
                    openNotifications =
                        fixedNotifications(
                            NotificationsUiState.Data(
                                [notification(event = NotificationEvent.RegistrationApproval(userId = "u1"))],
                            ),
                        ),
                )

            try {
                (host.querySelector(".ntf-row") as HTMLElement).click()

                window.location.pathname shouldBe "/admin"
                window.location.search shouldBe "?section=pending"
            } finally {
                router.dispose()
            }
        }

        test("a Hardcover reconnect notification lands on Settings > Hardcover") {
            val [host, router] =
                mountAt(
                    "/notifications",
                    openNotifications =
                        fixedNotifications(
                            NotificationsUiState.Data(
                                [notification(event = NotificationEvent.HardcoverReconnect(HardcoverBrokenReason.REVOKED))],
                            ),
                        ),
                )

            try {
                (host.querySelector(".ntf-row") as HTMLElement).click()

                window.location.pathname shouldBe "/settings/hardcover"
            } finally {
                router.dispose()
            }
        }

        test("a Hardcover API token notification lands on the Hardcover section of the admin server settings") {
            val [host, router] =
                mountAt(
                    "/notifications",
                    isAdmin = flowOf(true),
                    openNotifications =
                        fixedNotifications(
                            NotificationsUiState.Data(
                                [notification(event = NotificationEvent.HardcoverApiTokenUnusable(unreadable = true))],
                            ),
                        ),
                )

            try {
                (host.querySelector(".ntf-row") as HTMLElement).click()

                window.location.pathname shouldBe "/admin/settings"
                window.location.search shouldBe "?section=hardcover"
            } finally {
                router.dispose()
            }
        }

        // A notification whose destination has no web surface still acknowledges the press.
        test("a notification with nowhere to go marks read and stays put") {
            val marked = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/notifications",
                    openNotifications =
                        fixedNotifications(
                            NotificationsUiState.Data(
                                [
                                    notification(
                                        id = "n3",
                                        event = NotificationEvent.RegistrationDecision(userId = "u1", approved = true),
                                    ),
                                ],
                            ),
                            onMarkRead = { marked += it },
                        ),
                )

            try {
                (host.querySelector(".ntf-row") as HTMLElement).click()

                marked shouldBe ["n3"]
                window.location.pathname shouldBe "/notifications"
            } finally {
                router.dispose()
            }
        }

        test("/search renders the search page") {
            val [host, router, composition] = mountAt("/search")

            try {
                host.querySelector(".search-page") shouldNotBe null
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/search?q=dune seeds the query into the field from the URL") {
            val [host, router, composition] = mountAt("/search?q=dune", openSearch = reactiveSearch())

            try {
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while ((host.querySelector(".f-input") as HTMLInputElement).value != "dune") delay(10)
                }
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("typing in the search field updates the URL without stacking a history entry") {
            val [host, router, composition] = mountAt("/search", openSearch = reactiveSearch())

            try {
                val lengthBeforeTyping = window.history.length
                val input = host.querySelector(".f-input") as HTMLInputElement

                // One keystroke at a time, the way a reader actually types — if any of these
                // pushed rather than replaced, history.length would grow by one per call.
                ["d", "du", "dun", "dune"].forEach { partial ->
                    input.value = partial
                    input.dispatchEvent(Event("input", EventInit(bubbles = true)))
                }

                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (window.location.search != "?q=dune") delay(10)
                }
                window.history.length shouldBe lengthBeforeTyping
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("clicking a book hit navigates to /book/{id}") {
            val result =
                searchResult(
                    query = "dune",
                    hits = [bookHit("b1", "Dune"), contributorHit("c1", "Frank Herbert")],
                )
            val [host, router, composition] = mountAt("/search", openSearch = hitNavigatingSearch(result))

            try {
                val bookRow =
                    host.querySelectorAll(".search-row").let { rows ->
                        (0 until rows.length)
                            .map { rows.item(it) as HTMLElement }
                            .first { it.textContent.orEmpty().contains("Dune") }
                    }
                bookRow.click()

                // The nav action rides a Channel — the router.navigate() call happens on the
                // next resumption of the collecting coroutine, not synchronously with the click.
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (window.location.pathname == "/search") delay(10)
                }
                window.location.pathname shouldBe "/book/b1"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("clicking a contributor hit navigates to that person's page") {
            // The counterpart to the non-openable spec below: /contributor/{id} exists now, so a
            // person found in search must actually be reachable from it.
            val result =
                searchResult(
                    query = "herbert",
                    hits = [bookHit("b1", "Dune"), contributorHit("c9", "Frank Herbert")],
                )
            val [host, router] = mountAt("/search", openSearch = hitNavigatingSearch(result))

            try {
                val row =
                    host.querySelectorAll(".search-row").let { rows ->
                        (0 until rows.length)
                            .map { rows.item(it) as HTMLElement }
                            .first { it.textContent.orEmpty().contains("Frank Herbert") }
                    }
                row.click()
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (window.location.pathname != "/contributor/c9") delay(10)
                }
            } finally {
                router.dispose()
            }
        }

        test("clicking a series hit opens that series") {
            // This row was the last inert one on the page: `/series/{id}` had existed for a while,
            // and search was still rendering series as data shaped like a control.
            val result = searchResult(query = "dune", hits = [seriesHit("s1", "Dune")])
            val [host, router] = mountAt("/search", openSearch = hitNavigatingSearch(result))

            try {
                val row = host.querySelector(".search-row") as HTMLElement
                row.getAttribute("role") shouldBe "button"

                row.click()
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (window.location.pathname != "/series/s1") delay(NAV_POLL)
                }
            } finally {
                router.dispose()
            }
        }

        test("clicking a tag hit opens that tag's shelf") {
            val result = searchResult(query = "grim", hits = [tagHit("t1", "Grimdark")])
            val [host, router] = mountAt("/search", openSearch = hitNavigatingSearch(result))

            try {
                (host.querySelector(".search-row") as HTMLElement).click()
                withTimeout(RECOMPOSE_TIMEOUT_MS) {
                    while (window.location.pathname != "/tag/t1") delay(NAV_POLL)
                }
            } finally {
                router.dispose()
            }
        }

        test("/tag/{id} opens that tag's shelf, and /mood/{id} opens it as a mood") {
            // ⛔ The two paths share a page and a store; only the FacetKind separates them. A
            // route that passed Tag for both would render a mood titled "Tag" and nobody would
            // notice from the DOM alone.
            val asked = mutableListOf<Pair<FacetKind, String>>()
            val [host, router] =
                mountAt(
                    "/tag/t-grimdark",
                    openBrowseFacet =
                        fixedBrowseFacet(facetReady(kind = FacetKind.Tag, facetName = "Grimdark")) { kind, id ->
                            asked += kind to id
                        },
                )

            try {
                asked shouldBe [FacetKind.Tag to "t-grimdark"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Grimdark"
            } finally {
                router.dispose()
            }

            val moodAsked = mutableListOf<Pair<FacetKind, String>>()
            val [_, moodRouter] =
                mountAt(
                    "/mood/m-cosy",
                    openBrowseFacet =
                        fixedBrowseFacet(facetReady(kind = FacetKind.Mood, facetName = "Cosy")) { kind, id ->
                            moodAsked += kind to id
                        },
                )

            try {
                moodAsked shouldBe [FacetKind.Mood to "m-cosy"]
            } finally {
                moodRouter.dispose()
            }
        }

        test("/genre/{id} opens that genre, and its sub-genre pills lead to siblings") {
            val asked = mutableListOf<String>()
            val [host, router] =
                mountAt(
                    "/genre/g-fantasy",
                    openGenreDestination =
                        fixedGenreDestination(
                            genreReady(name = "Fantasy", subGenres = [SubGenre(GenreId("g-grimdark"), "Grimdark", 8)]),
                            onOpen = { asked += it },
                        ),
                )

            try {
                asked shouldBe ["g-fantasy"]
                (host.querySelector(".page-t") as HTMLElement).textContent shouldBe "Fantasy"

                (host.querySelector(".brw-sub") as HTMLElement).click()
                awaitFrame()

                window.location.pathname shouldBe "/genre/g-grimdark"
            } finally {
                router.dispose()
            }
        }

        test("a book's chips are the way into every shelf it belongs to") {
            // ⛔ The genre chips were inert text shaped like controls before this — the worst of
            // both, because they look pressable and answer nothing. Tags and moods were not shown
            // at all, so a book's own facets were invisible from the book.
            val [host, router] =
                mountAt(
                    "/book/b1",
                    openBookDetail =
                        fixedBookDetail(
                            readyBook(
                                tags = [Tag(id = "t1", name = "Grimdark", slug = "grimdark")],
                                moods = [Mood(id = "m1", name = "Cosy", slug = "cosy")],
                            ),
                        ),
                )

            try {
                val chips =
                    (host.querySelector(".bd-facets") as HTMLElement)
                        .querySelectorAll(".pill")
                        .asList()
                        .filterIsInstance<HTMLElement>()
                chips.map { it.textContent?.trim() } shouldBe ["Horror", "Grimdark", "Cosy"]
                // A chip that navigates owes a reader without a mouse the same affordance.
                chips.forEach { it.getAttribute("role") shouldBe "button" }

                chips[1].click()
                awaitFrame()
                window.location.pathname shouldBe "/tag/t1"
            } finally {
                router.dispose()
            }
        }

        test("the sidebar's Search item lands on the real search page, not the placeholder") {
            val [host, router, composition] = mountAt("/")

            try {
                val items = host.querySelectorAll(".nav-i")
                val searchItem =
                    (0 until items.length).map { items.item(it) as HTMLElement }.first { it.textContent == "Search" }
                searchItem.click()

                window.location.pathname shouldBe "/search"
                awaitFrame()
                host.querySelector(".search-page") shouldNotBe null
                host.textContent.orEmpty() shouldNotContain "This page is not built yet."
            } finally {
                composition.dispose()
                router.dispose()
            }
        }
    })

/** How long `history.back()` takes to become a popstate the router has actually seen. */
private const val NAV_POLL = 10L

private const val POPSTATE_SETTLE_MS = 120L

/** The entry a merge redirect must leave behind it — anything else means it pushed one. */
private const val MERGE_SENTINEL_PATH = "/before-the-editor"

/** A shelf with only the fields the picker reads. */
private fun testShelf(
    id: String,
    name: String,
) = Shelf(
    id = ShelfId(id),
    name = name,
    description = null,
    isPrivate = false,
    ownerId = "u1",
    ownerDisplayName = "Simon",
    bookCount = 0,
    totalDurationSeconds = 0L,
    createdAtMs = 0L,
    updatedAtMs = 0L,
)

/** An Admin page with people on it — the shape the two People-page specs above need. */
private fun readyAdmin(
    users: List<com.calypsan.listenup.client.domain.model.AdminUserInfo> = [],
    pendingUsers: List<com.calypsan.listenup.client.domain.model.AdminUserInfo> = [],
) = AdminUiState.Ready(users = users, pendingUsers = pendingUsers)

/** One series, so the routed page has something to draw rather than its empty state. */
private fun routedSeries(): SeriesWithBooks {
    val books = [contractBook("dt1", "The Gunslinger")]
    return SeriesWithBooks(
        series = Series(id = SeriesId("s-dt"), name = "The Dark Tower"),
        books = books,
        bookSequences = books.associate { it.id.value to null },
    )
}
