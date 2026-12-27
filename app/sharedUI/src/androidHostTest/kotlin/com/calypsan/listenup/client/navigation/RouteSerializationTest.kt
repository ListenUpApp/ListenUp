package com.calypsan.listenup.client.navigation

import com.calypsan.listenup.client.features.settings.search.SettingLanding
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json

class RouteSerializationTest :
    FunSpec({
        val json = Json { encodeDefaults = true }

        test("every Route subtype encodes and decodes to an equal value") {
            val samples: List<Route> = sampleRoutes()
            for (sample in samples) {
                val encoded = json.encodeToString(Route.serializer(), sample)
                val decoded = json.decodeFromString(Route.serializer(), encoded)
                decoded shouldBe sample
            }
        }

        test("every AuthRoute subtype encodes and decodes to an equal value") {
            val samples: List<AuthRoute> = sampleAuthRoutes()
            for (sample in samples) {
                val encoded = json.encodeToString(AuthRoute.serializer(), sample)
                val decoded = json.decodeFromString(AuthRoute.serializer(), encoded)
                decoded shouldBe sample
            }
        }

        test("a Book Detail saved before it had a focus still decodes, landing at its top") {
            json.decodeFromString(BookDetail.serializer(), """{"bookId":"wok"}""") shouldBe BookDetail("wok", focus = null)
        }

        test("a series page saved before it could look at an order still decodes, showing the followed one") {
            json.decodeFromString(SeriesDetail.serializer(), """{"seriesId":"cosmere"}""") shouldBe
                SeriesDetail("cosmere", lookAtOrderId = null)
        }

        // A back stack is saved by serializing it, so a route that cannot round-trip is a crash on
        // the first process death with it on the stack. The round-trip above only proves the routes
        // it was given — these two make sure it was given all of them.
        test("every Route subtype has a round-trip sample") {
            sampleRoutes().map { it::class }.toSet() shouldBe Route::class.sealedSubclasses.toSet()
        }

        test("every AuthRoute subtype has a round-trip sample") {
            sampleAuthRoutes().map { it::class }.toSet() shouldBe AuthRoute::class.sealedSubclasses.toSet()
        }
    })

/** One sample value per AuthRoute subtype. */
private fun sampleAuthRoutes(): List<AuthRoute> =
    [ServerSelect, ServerSetup, Setup, DeviceCode, Login, Register, ForgotPassword, ClaimInvite]

/**
 * One sample value per Route subtype, with deterministic arguments where the subtype takes any.
 * `every Route subtype has a round-trip sample` fails until a new subtype is added here.
 */
internal fun sampleRoutes(): List<Route> =
    buildList {
        // Core
        add(Shell)
        add(BookDetail(bookId = "test-book-id"))
        add(BookDetail(bookId = "test-book-id", focus = BookDetailFocus.Readers))
        add(BookReaders(bookId = "test-book-id"))
        add(ListeningHistory())
        add(ListeningHistory(bookId = "test-book-id"))
        add(ListeningHistory(openAt = "2026-12-15"))
        add(BookEdit(bookId = "test-book-id"))
        add(MatchDetails(subject = MatchSubject.Book(bookId = "test-book-id")))
        add(MatchDetails(subject = MatchSubject.Person(contributorId = "test-contributor-id")))
        add(ChapterEditor(bookId = "test-book-id"))
        add(BulkEdit(bookIds = ["test-book-a", "test-book-b"]))
        add(SeriesDetail(seriesId = "test-series-id"))
        add(SeriesDetail(seriesId = "test-series-id", lookAtOrderId = "test-order-id", visit = "test-visit"))
        add(
            BrowseFacet(
                kind = com.calypsan.listenup.client.domain.model.FacetKind.Tag,
                facetId = "test-tag-id",
                facetName = "Staff Pick",
            ),
        )
        add(GenreDestination(genreId = "test-genre-id"))
        add(SeriesEdit(seriesId = "test-series-id"))
        add(ReadingOrderEdit(orderId = "test-order-id"))
        add(ContributorDetail(contributorId = "test-contributor-id"))
        add(ContributorBooks(contributorId = "test-contributor-id", role = "author"))
        add(ContributorEdit(contributorId = "test-contributor-id"))

        // Admin
        add(Admin())
        add(Admin(focus = com.calypsan.listenup.client.features.admin.AdminFocus.PENDING_REGISTRATIONS))
        add(CreateInvite)
        add(AdminCollections)
        add(AdminCollectionDetail(collectionId = "test-collection-id"))
        add(AdminInbox)
        add(AdminCategories)
        add(AdminUserDetail(userId = "test-user-id"))
        add(AdminUserPermissions(userId = "test-user-id"))
        add(AdminLibrarySettings)
        add(AdminOrganizeSettings)

        // Admin Backup
        add(AdminBackups)
        add(CreateBackup)
        add(RestoreBackup(backupId = "test-backup-id"))
        add(RestoreFromFile)

        // ABS Import — single linear flow (the legacy list/detail/wizard routes were removed)
        add(ImportFlow)
        add(UploadBooks)

        // Settings / misc
        add(Settings)
        add(Devices())
        add(Devices(landing = SettingLanding(SettingId.SIGN_OUT_OTHER_DEVICES, visit = "test-visit")))
        add(TimeZoneSettings())
        add(TimeZonePicker)
        add(Notifications)
        add(NotificationSettings())
        add(Licenses)
        add(LicenseDetail(uniqueId = "test-license-id"))
        add(TvSearch(words = "holmes"))
        add(Storage)
        add(HardcoverSettings())
        add(HardcoverMatch(bookId = "test-book-id"))
        add(HardcoverKeptOff)

        // Shelf
        add(MyShelves)
        add(ShelfDetail(shelfId = "test-shelf-id"))
        add(CreateShelf)
        add(ShelfEdit(shelfId = "test-shelf-id"))

        // Discover
        add(DiscoverActivity)

        // Library setup
        add(LibrarySetup)

        // Profile
        add(UserProfile(userId = "test-user-id"))
        add(EditProfile)
        add(PinSetup(toAddSomeone = false))
        add(PinSetup(toAddSomeone = true))

        // Document viewer (Android-only PDF viewer)
        add(DocumentViewer(localPath = "/data/data/com.example/cache/doc.pdf", title = "The Salt Roads"))
    }
