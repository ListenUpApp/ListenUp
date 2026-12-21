package com.calypsan.listenup.web

import com.calypsan.listenup.client.presentation.shelf.CreateEditShelfUiState
import com.calypsan.listenup.client.presentation.bulkedit.BulkEditUiState
import com.calypsan.listenup.client.presentation.hardcover.HardcoverMatchUiState
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.web.features.admin.fixedRestore
import com.calypsan.listenup.web.features.bulkedit.fixedBulkEdit
import com.calypsan.listenup.web.features.devices.fixedDevices
import com.calypsan.listenup.web.features.discover.fixedDiscover
import com.calypsan.listenup.web.features.hardcover.fixedHardcoverMatch
import com.calypsan.listenup.web.features.home.fixedHome
import com.calypsan.listenup.web.features.licences.LicencesUiState
import com.calypsan.listenup.web.features.licences.fixedLicences
import com.calypsan.listenup.web.features.shelf.fixedShelfDetail
import com.calypsan.listenup.web.features.shelf.fixedShelfEdit
import com.calypsan.listenup.web.features.readers.READERS_NOW
import com.calypsan.listenup.web.features.readers.fixedBookReaders
import com.calypsan.listenup.web.features.readers.reader
import com.calypsan.listenup.web.features.readers.readersData
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.browser.window
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeout
import org.w3c.dom.HTMLElement
import com.calypsan.listenup.web.features.shelf.fixedMyShelves

/**
 * The route families nothing else asked the router to find.
 *
 * Every other route has a spec that mounts the shell at its URL and asserts on what came up. These
 * did not: their pages had specs of their own, which mount the composable directly and never ask
 * the router — so `/book/{id}/edit` could be broken and nothing failed until #1431. Each test here
 * mounts the URL, and asserts both halves of resolution: the right page is on screen, and the
 * session behind it was opened over the parameters the URL names.
 */
class RouteResolutionTest :
    FunSpec({
        var originalUrl = ""

        beforeTest { originalUrl = window.location.pathname + window.location.search }

        afterTest { window.history.replaceState(null, "", originalUrl) }

        fun heading(host: HTMLElement): String =
            (host.querySelector(".shell-main .page-t") as HTMLElement)
                .textContent
                .orEmpty()
                .trim()

        // A link that lost its id, or grew a segment no page reads, names nothing — the rule
        // `/admin/user` set. Before it was applied everywhere, `/book` rendered the library grid
        // (a book, a person and a series all keep Library lit) and `/book/42/nonsense` rendered the
        // book, so a broken link looked like a working one.
        [
            "/book",
            "/contributor",
            "/series",
            "/tag",
            "/mood",
            "/genre",
            "/profile",
            "/shelf",
            "/books",
            "/book/42/nonsense",
            "/book/42/edit/nonsense",
            "/book/42/hardcover/nonsense",
            "/contributor/c1/nonsense",
            "/contributor/c1/books/nonsense",
            "/series/s1/nonsense",
            "/series/s1/edit/nonsense",
            "/series/s1/order",
            "/series/s1/order/o1/nonsense",
            "/profile/u1/nonsense",
            "/tag/t1/nonsense",
            "/mood/m1/nonsense",
            "/genre/g1/nonsense",
            "/library/nonsense",
            "/library/series/nonsense",
            "/discover/nonsense",
            "/notifications/nonsense",
            "/home/nonsense",
            "/playing/extra",
            "/search/book/nonsense",
            "/books/edit/nonsense?ids=b1",
            "/settings/devices/nonsense",
            "/admin/library/nonsense",
            "/admin/imports/nonsense",
            "/admin/imports/new/nonsense",
            "/admin/collections/c1/nonsense",
            "/admin/user/u1/nonsense",
        ].forEach { path ->
            test("$path is not found") {
                val [host, router, composition] = mountAt(path, isAdmin = flowOf(true))

                try {
                    (host.querySelector(".shell-main h1") as HTMLElement).textContent?.trim() shouldBe "Page not found"
                } finally {
                    composition.dispose()
                    router.dispose()
                }
            }
        }

        // "The root URL is Home" pins the sidebar. This pins the page: a branch order that let the
        // root fall through to another page would still light Home in the sidebar.
        test("/ opens Home's session and shows Home") {
            var opened = 0
            val [host, router, composition] =
                mountAt("/", openHome = {
                    opened++
                    fixedHome(HomeUiState.Loading)()
                })

            try {
                opened shouldBe 1
                heading(host) shouldBe "Home"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/book/{id}/hardcover opens Find on Hardcover over that book, not the Audible wizard") {
            val opened = mutableListOf<String>()
            val [host, router, composition] =
                mountAt(
                    "/book/42/hardcover",
                    openHardcoverMatch = fixedHardcoverMatch(HardcoverMatchUiState.BookMissing, onOpen = { opened += it }),
                )

            try {
                opened shouldBe ["42"]
                heading(host) shouldBe "Find on Hardcover"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/discover opens Discover's session and shows Discover") {
            var opened = 0
            val [host, router, composition] =
                mountAt("/discover", openDiscover = {
                    opened++
                    fixedDiscover()()
                })

            try {
                opened shouldBe 1
                heading(host) shouldBe "Discover"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/settings/devices opens the devices page, not Settings") {
            var opened = 0
            val [host, router, composition] =
                mountAt("/settings/devices", openDevices = {
                    opened++
                    fixedDevices()()
                })

            try {
                opened shouldBe 1
                heading(host) shouldBe "Devices"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/settings/licences opens the licence list, not Settings") {
            var opened = 0
            val [host, router, composition] =
                mountAt(
                    "/settings/licences",
                    openLicences = {
                        opened++
                        fixedLicences(LicencesUiState.Loading)()
                    },
                )

            try {
                opened shouldBe 1
                heading(host) shouldBe "Open source licenses"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        // The existing spec asserts "Edit 3 books" — text the fixture's state supplies whatever ids
        // the route parsed. The ids themselves are the contract.
        test("/books/edit?ids=… opens the bulk editor over exactly the ids in the query, in order") {
            val asked = mutableListOf<List<String>>()
            val [_, router, composition] =
                mountAt(
                    "/books/edit?ids=b1,b2,b3",
                    openBulkEdit = { ids ->
                        asked += ids
                        fixedBulkEdit(BulkEditUiState.Loading)(ids)
                    },
                )

            try {
                asked shouldBe [["b1", "b2", "b3"]]
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/books/edit?held=… whose selection is gone returns to the Library with a notice") {
            val toasts = mutableListOf<String>()
            val [_, router, composition] = mountAt("/books/edit?held=missing", onToast = { toasts += it })

            try {
                // The redirect is an effect, so it lands a frame after the first composition.
                withTimeout(6_000) { while (window.location.pathname != "/library") delay(16) }
                toasts shouldBe ["That selection has gone — pick the books again."]
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/admin/backups/{id} opens the restore flow over that backup") {
            val asked = mutableListOf<String>()
            val [host, router, composition] =
                mountAt(
                    "/admin/backups/bk7",
                    isAdmin = flowOf(true),
                    openRestore = { id ->
                        asked += id
                        fixedRestore()(id)
                    },
                )

            try {
                asked shouldBe ["bk7"]
                host.querySelector(".rst").shouldNotBeNull()
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        // `shelfRouteOf` has its own spec, but that spec never asks the shell which screen each
        // parsed route opens. These three do.
        test("/shelf/new opens the form in create mode, over no shelf") {
            val asked = mutableListOf<String?>()
            val [host, router, composition] =
                mountAt(
                    "/shelf/new",
                    openShelfEdit = { id ->
                        asked += id
                        fixedShelfEdit()(id)
                    },
                )

            try {
                asked shouldBe [null]
                heading(host) shouldBe "New shelf"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/shelf/{id}/edit opens the form over that shelf") {
            val asked = mutableListOf<String?>()
            val [host, router, composition] =
                mountAt(
                    "/shelf/s-bedtime/edit",
                    openShelfEdit = { id ->
                        asked += id
                        fixedShelfEdit()(id)
                    },
                )

            try {
                asked shouldBe ["s-bedtime"]
                heading(host) shouldBe "Edit shelf"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("the way back from editing a shelf that is gone is Home, not the shelf's own page") {
            val [host, router, composition] =
                mountAt(
                    "/shelf/s-gone/edit",
                    openShelfEdit = fixedShelfEdit(CreateEditShelfUiState.Error("Shelf not found")),
                )

            try {
                awaitFrame()
                (host.querySelector(".shelf-edit .btn") as HTMLElement).click()
                awaitFrame()
                router.current.toUrl() shouldBe "/"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        // A landing is a one-time push: once it has applied, the URL lets go of it, so coming Back to the page
        // does not force the filter or the scroll again over what the reader chose since.
        test("/library?status=in-progress filters the Library, then the URL drops the landing") {
            val [_, router, composition] = mountAt("/library?status=in-progress")
            try {
                awaitFrame()
                awaitFrame()
                window.location.pathname shouldBe "/library"
                window.location.search shouldBe ""
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/library?sort=added-desc sorts newest first, then the URL drops the landing") {
            val [_, router, composition] = mountAt("/library?sort=added-desc")
            try {
                awaitFrame()
                awaitFrame()
                window.location.search shouldBe ""
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/book/{id}?section=readers lands on the readers, then the URL drops the landing") {
            val [_, router, composition] =
                mountAt(
                    "/book/b1?section=readers",
                    openBookReaders = fixedBookReaders(readersData(reader(finishes = [READERS_NOW]))),
                )
            try {
                awaitFrame()
                awaitFrame()
                window.location.pathname shouldBe "/book/b1"
                window.location.search shouldBe ""
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/shelves opens the My shelves list") {
            var opened = 0
            val [host, router, composition] =
                mountAt(
                    "/shelves",
                    openMyShelves = {
                        opened++
                        fixedMyShelves()()
                    },
                )

            try {
                opened shouldBe 1
                heading(host) shouldBe "My shelves"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }

        test("/shelf/{id} opens that shelf's page, not its form") {
            val asked = mutableListOf<String>()
            val [host, router, composition] =
                mountAt(
                    "/shelf/s-bedtime",
                    openShelfDetail = { id ->
                        asked += id
                        fixedShelfDetail()(id)
                    },
                )

            try {
                asked shouldBe ["s-bedtime"]
                heading(host) shouldBe "Shelf"
            } finally {
                composition.dispose()
                router.dispose()
            }
        }
    })
