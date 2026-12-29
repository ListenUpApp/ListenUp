@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.CollectionBookSyncPayload
import com.calypsan.listenup.api.sync.CollectionSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ShelfId
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.db.UserRoleColumn
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.hardcover.HardcoverShelfEntryState
import com.calypsan.listenup.server.hardcover.HardcoverShelfEntryStore
import com.calypsan.listenup.server.services.ActivityRecorder
import com.calypsan.listenup.server.services.ActivityRepository
import com.calypsan.listenup.server.services.ActivitySyncRepository
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.CollectionBookRepository
import com.calypsan.listenup.server.sync.CollectionRepository
import com.calypsan.listenup.server.sync.ShelfBookRepository
import com.calypsan.listenup.server.sync.ShelfRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.FixedClock
import com.calypsan.listenup.server.testing.seedTestBook
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import app.cash.sqldelight.db.SqlDriver
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * Gating and happy-path tests for [ShelfServiceImpl].
 *
 * Uses a real in-memory migrated SQLite database + real repositories; no mocks.
 * The acting caller is supplied via a [PrincipalProvider] stub; [actAs] rebinds the
 * service to a chosen `(userId, role)` so a single test can exercise multiple callers.
 *
 * The deep access-filtering matrix (non-owner public/private views, discovery hiding)
 * lives in `ShelfAccessTest` (Task 4); this covers ownership gating, validation, and the
 * owner happy path.
 */
class ShelfServiceTest :
    FunSpec({

        val fixedClock = FixedClock(Instant.fromEpochMilliseconds(1_700_000_000_000L))

        fun principalFor(
            userId: String,
            role: UserRole = UserRole.MEMBER,
        ): PrincipalProvider = PrincipalProvider { UserPrincipal(UserId(userId), SessionId("session-$userId"), role) }

        fun makeService(
            sql: ListenUpDatabase,
            driver: SqlDriver,
            hardcoverShelfEntries: HardcoverShelfEntryStore? = null,
        ): ShelfServiceImpl {
            val bus = ChangeBus()
            val registry = SyncRegistry()
            return ShelfServiceImpl(
                shelfRepo = ShelfRepository(db = sql, bus = bus, registry = registry),
                shelfBookRepo = ShelfBookRepository(db = sql, bus = bus, registry = registry),
                bookAccessPolicy = BookAccessPolicy(sql, driver),
                readAssembler = ShelfReadAssembler(sql),
                clock = fixedClock,
                principal = principalFor("u1"),
                hardcoverShelfEntries = hardcoverShelfEntries,
            )
        }

        fun makeServiceWithRecorder(
            sql: ListenUpDatabase,
            driver: SqlDriver,
        ): ShelfServiceImpl {
            val bus = ChangeBus()
            val registry = SyncRegistry()
            return ShelfServiceImpl(
                shelfRepo = ShelfRepository(db = sql, bus = bus, registry = registry),
                shelfBookRepo = ShelfBookRepository(db = sql, bus = bus, registry = registry),
                bookAccessPolicy = BookAccessPolicy(sql, driver),
                readAssembler = ShelfReadAssembler(sql),
                clock = fixedClock,
                principal = principalFor("u1"),
                activityRecorder =
                    ActivityRecorder(syncRepo = ActivitySyncRepository(db = sql, bus = bus, registry = registry, driver = driver)),
            )
        }

        fun ShelfServiceImpl.actAs(
            userId: String,
            role: UserRole = UserRole.MEMBER,
        ): ShelfServiceImpl = copyWith(principalFor(userId, role))

        fun <T> AppResult<T>.value(): T {
            this.shouldBeInstanceOf<AppResult.Success<T>>()
            return data
        }

        // ── create / list / update / delete ────────────────────────────────────

        test("createShelf then the owner's stored shelves include it") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val service = makeService(sql, driver).actAs("u1")
                    val created = service.createShelf(name = "To Read", description = "later", isPrivate = false).value()
                    created.name shouldBe "To Read"
                    created.description shouldBe "later"
                    created.bookCount shouldBe 0

                    val mine = ownedShelves(sql, "u1")
                    mine shouldHaveSize 1
                    mine.first().id shouldBe created.id.value
                }
            }
        }

        test("createShelf of a public shelf records one shelf_created with shelfId and shelfName") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val activities = ActivityRepository(db = sql)
                    val created =
                        makeServiceWithRecorder(sql, driver)
                            .actAs("u1")
                            .createShelf(name = "Winter Reads", isPrivate = false)
                            .value()

                    val recorded =
                        activities.page(before = null, limit = 50).filter { it.type == ActivityType.SHELF_CREATED }
                    recorded shouldHaveSize 1
                    recorded.single().userId shouldBe "u1"
                    recorded.single().shelfId shouldBe created.id.value
                    recorded.single().shelfName shouldBe "Winter Reads"
                }
            }
        }

        test("createShelf of a private shelf records no activity") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val activities = ActivityRepository(db = sql)
                    makeServiceWithRecorder(sql, driver)
                        .actAs("u1")
                        .createShelf(name = "Secret", isPrivate = true)
                        .value()

                    activities
                        .page(before = null, limit = 50)
                        .filter { it.type == ActivityType.SHELF_CREATED }
                        .shouldHaveSize(0)
                }
            }
        }

        test("updateShelf changes name, description, and privacy") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val service = makeService(sql, driver).actAs("u1")
                    val created = service.createShelf(name = "Old", isPrivate = false).value()

                    val updated =
                        service.updateShelf(created.id, name = "New", description = "fresh", isPrivate = true).value()
                    updated.name shouldBe "New"
                    updated.description shouldBe "fresh"
                    updated.isPrivate shouldBe true
                }
            }
        }

        test("deleteShelf removes it from the owner's stored shelves") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val service = makeService(sql, driver).actAs("u1")
                    val created = service.createShelf(name = "Temp").value()

                    service.deleteShelf(created.id).value()
                    ownedShelves(sql, "u1").shouldHaveSize(0)
                }
            }
        }

        test("createShelf with a blank name fails with InvalidName") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val result = makeService(sql, driver).actAs("u1").createShelf(name = "   ")
                    result.shouldBeInstanceOf<AppResult.Failure>()
                    result.error.shouldBeInstanceOf<ShelfError.InvalidName>()
                }
            }
        }

        test("createShelf rejects a description over 2,000 characters and creates nothing") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val service = makeService(sql, driver).actAs("u1")
                    val result = service.createShelf(name = "Long", description = "x".repeat(2_001))
                    result.shouldBeInstanceOf<AppResult.Failure>()
                    val error = result.error.shouldBeInstanceOf<ValidationError>()
                    error.field shouldBe "description"
                    ownedShelves(sql, "u1").shouldHaveSize(0)
                }
            }
        }

        test("createShelf accepts a description of exactly 2,000 characters") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val service = makeService(sql, driver).actAs("u1")
                    service.createShelf(name = "Boundary", description = "x".repeat(2_000)).value()
                    ownedShelves(sql, "u1").shouldHaveSize(1)
                }
            }
        }

        test("updateShelf rejects a description over 2,000 characters and keeps the old one") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val service = makeService(sql, driver).actAs("u1")
                    val created = service.createShelf(name = "Short", description = "ok").value()
                    val result = service.updateShelf(created.id, name = "Short", description = "x".repeat(2_001), isPrivate = false)
                    result.shouldBeInstanceOf<AppResult.Failure>()
                    val error = result.error.shouldBeInstanceOf<ValidationError>()
                    error.field shouldBe "description"
                    ownedShelves(sql, "u1").single().description shouldBe "ok"
                }
            }
        }

        // ── book membership + ordering (owner) ─────────────────────────────────

        test("addBook, reorder, and getShelf reflect the owner's ordering with titles and authors") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestBook("b1")
                sql.seedTestBook("b2")
                seedAuthor(sql, bookId = "b1", contributorId = "c1", name = "Ada Lovelace")
                runTest {
                    // Under pure union, u1 must see b1/b2 to shelve them. The simplest reach
                    // is a u1-owned collection (owner branch — no grant, no system user needed).
                    val bus = ChangeBus()
                    val registry = SyncRegistry()
                    val collectionRepo =
                        CollectionRepository(
                            db = sql,
                            bus = bus,
                            registry = registry,
                            driver = driver,
                        )
                    val collectionBookRepo =
                        CollectionBookRepository(
                            db = sql,
                            bus = bus,
                            registry = registry,
                            driver = driver,
                        )
                    collectionRepo.upsert(
                        CollectionSyncPayload(
                            id = "u1-col",
                            libraryId = "test-library",
                            ownerId = "u1",
                            name = "u1 Collection",
                            isInbox = false,
                            revision = 0L,
                            updatedAt = 0L,
                        ),
                    )
                    collectionBookRepo.upsert(
                        CollectionBookSyncPayload(id = "u1-col:b1", collectionId = "u1-col", bookId = "b1", createdAt = 0L, revision = 0L),
                    )
                    collectionBookRepo.upsert(
                        CollectionBookSyncPayload(id = "u1-col:b2", collectionId = "u1-col", bookId = "b2", createdAt = 0L, revision = 0L),
                    )

                    val service = makeService(sql, driver).actAs("u1")
                    val shelf = service.createShelf(name = "Reading").value()

                    service.addBookToShelf(shelf.id, BookId("b1")).value()
                    service.addBookToShelf(shelf.id, BookId("b2")).value()

                    val initial = service.getShelf(shelf.id).value()
                    initial.isOwner shouldBe true
                    initial.bookCount shouldBe 2
                    initial.books.map { it.bookId } shouldContainExactly ["b1", "b2"]
                    initial.books.first().authors shouldContainExactly ["Ada Lovelace"]

                    service.reorderShelfBooks(shelf.id, [BookId("b2"), BookId("b1")]).value()
                    val reordered = service.getShelf(shelf.id).value()
                    reordered.books.map { it.bookId } shouldContainExactly ["b2", "b1"]

                    service.removeBookFromShelf(shelf.id, BookId("b2")).value()
                    service
                        .getShelf(shelf.id)
                        .value()
                        .books
                        .map { it.bookId } shouldContainExactly ["b1"]
                }
            }
        }

        test("reorderShelfBooks accepts an ordering at the cap") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestBook("b1")
                sql.seedTestBook("b2")
                runTest {
                    seedOwnedCollection(sql, driver, "u1-col-at-cap", "b1", "b2")
                    val service = makeService(sql, driver).actAs("u1")
                    val shelf = service.createShelf(name = "Reading").value()
                    service.addBookToShelf(shelf.id, BookId("b1")).value()
                    service.addBookToShelf(shelf.id, BookId("b2")).value()

                    service.reorderShelfBooks(shelf.id, orderingOf(MAX_BOOKS_PER_SHELF_REORDER, "b2", "b1")).value()

                    // The cap must not bite an ordering that is exactly at it — the flip was applied.
                    service
                        .getShelf(shelf.id)
                        .value()
                        .books
                        .map { it.bookId } shouldContainExactly ["b2", "b1"]
                }
            }
        }

        test("reorderShelfBooks rejects an ordering one past the cap and writes nothing") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestBook("b1")
                sql.seedTestBook("b2")
                runTest {
                    seedOwnedCollection(sql, driver, "u1-col-over-cap", "b1", "b2")
                    val service = makeService(sql, driver).actAs("u1")
                    val shelf = service.createShelf(name = "Reading").value()
                    service.addBookToShelf(shelf.id, BookId("b1")).value()
                    service.addBookToShelf(shelf.id, BookId("b2")).value()

                    val result =
                        service.reorderShelfBooks(shelf.id, orderingOf(MAX_BOOKS_PER_SHELF_REORDER + 1, "b2", "b1"))
                    result.shouldBeInstanceOf<AppResult.Failure>()
                    result.error.shouldBeInstanceOf<BookError.InvalidInput>()

                    // A bound that rejects after writing is not a bound: the stored ordering is untouched.
                    service
                        .getShelf(shelf.id)
                        .value()
                        .books
                        .map { it.bookId } shouldContainExactly ["b1", "b2"]
                }
            }
        }

        test("addBookToShelf with a book the owner cannot access fails with NotFound") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestUser("u2")
                sql.seedTestBook("hidden")
                runTest {
                    // "hidden" is in u2's PRIVATE collection — invisible to MEMBER u1.
                    val bus = ChangeBus()
                    val registry = SyncRegistry()
                    val collectionRepo =
                        CollectionRepository(
                            db = sql,
                            bus = bus,
                            registry = registry,
                            driver = driver,
                        )
                    val collectionBookRepo =
                        CollectionBookRepository(
                            db = sql,
                            bus = bus,
                            registry = registry,
                            driver = driver,
                        )
                    collectionRepo.upsert(
                        CollectionSyncPayload(
                            id = "priv",
                            libraryId = "test-library",
                            ownerId = "u2",
                            name = "Private",
                            isInbox = false,
                            revision = 0L,
                            updatedAt = 0L,
                        ),
                    )
                    collectionBookRepo.upsert(
                        CollectionBookSyncPayload(
                            id = "priv:hidden",
                            collectionId = "priv",
                            bookId = "hidden",
                            createdAt = 0L,
                            revision = 0L,
                        ),
                    )

                    val service = makeService(sql, driver).actAs("u1")
                    val shelf = service.createShelf(name = "Reading").value()

                    val result = service.addBookToShelf(shelf.id, BookId("hidden"))
                    result.shouldBeInstanceOf<AppResult.Failure>()
                    result.error.shouldBeInstanceOf<ShelfError.NotFound>()
                }
            }
        }

        // ── ownership gating (PermissionDenied vs NotFound) ───────────────────────────

        test("a non-owner MEMBER is denied mutating another user's shelf") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestUser("u2")
                sql.seedTestBook("b1")
                runTest {
                    val owner = makeService(sql, driver).actAs("u1")
                    val shelf = owner.createShelf(name = "Mine").value()

                    val intruder = makeService(sql, driver).actAs("u2")
                    intruder.updateShelf(shelf.id, "Hijacked", "", false).expectDenied()
                    intruder.deleteShelf(shelf.id).expectDenied()
                    intruder.addBookToShelf(shelf.id, BookId("b1")).expectDenied()
                    intruder.removeBookFromShelf(shelf.id, BookId("b1")).expectDenied()
                    intruder.reorderShelfBooks(shelf.id, [BookId("b1")]).expectDenied()
                }
            }
        }

        test("an ADMIN cannot change a member's personal shelf either") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestUser("a1", UserRoleColumn.ADMIN)
                sql.seedTestBook("b1")
                runTest {
                    val shelf = makeService(sql, driver).actAs("u1").createShelf(name = "Mine").value()

                    val admin = makeService(sql, driver).actAs("a1", UserRole.ADMIN)
                    admin.updateShelf(shelf.id, "Hijacked", "", false).expectDenied()
                    admin.deleteShelf(shelf.id).expectDenied()
                    admin.addBookToShelf(shelf.id, BookId("b1")).expectDenied()
                    admin.removeBookFromShelf(shelf.id, BookId("b1")).expectDenied()
                    admin.reorderShelfBooks(shelf.id, [BookId("b1")]).expectDenied()
                }
            }
        }

        test("mutating a non-existent shelf fails with NotFound") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                runTest {
                    val service = makeService(sql, driver).actAs("u1")
                    val result = service.updateShelf(ShelfId("ghost"), "x", "", false)
                    result.shouldBeInstanceOf<AppResult.Failure>()
                    result.error.shouldBeInstanceOf<ShelfError.NotFound>()
                }
            }
        }

        // A shelf summary's book count comes from ShelfBookRepository.countLiveForShelves — this proves
        // it matches the shelf's live rows, including a shelf with zero live rows.
        test("a shelf summary reports its live book count, including an empty shelf") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestBook("b1")
                sql.seedTestBook("b2")
                runTest {
                    val bus = ChangeBus()
                    val registry = SyncRegistry()
                    val collectionRepo = CollectionRepository(db = sql, bus = bus, registry = registry, driver = driver)
                    val collectionBookRepo = CollectionBookRepository(db = sql, bus = bus, registry = registry, driver = driver)
                    collectionRepo.upsert(
                        CollectionSyncPayload(
                            id = "u1-col-counts",
                            libraryId = "test-library",
                            ownerId = "u1",
                            name = "u1 Collection",
                            isInbox = false,
                            revision = 0L,
                            updatedAt = 0L,
                        ),
                    )
                    collectionBookRepo.upsert(
                        CollectionBookSyncPayload(
                            id = "u1-col-counts:b1",
                            collectionId = "u1-col-counts",
                            bookId = "b1",
                            createdAt = 0L,
                            revision = 0L,
                        ),
                    )
                    collectionBookRepo.upsert(
                        CollectionBookSyncPayload(
                            id = "u1-col-counts:b2",
                            collectionId = "u1-col-counts",
                            bookId = "b2",
                            createdAt = 0L,
                            revision = 0L,
                        ),
                    )

                    val service = makeService(sql, driver).actAs("u1")
                    val twoBookShelf = service.createShelf(name = "Two Books").value()
                    val emptyShelf = service.createShelf(name = "Empty").value()
                    service.addBookToShelf(twoBookShelf.id, BookId("b1")).value()
                    service.addBookToShelf(twoBookShelf.id, BookId("b2")).value()

                    service.updateShelf(twoBookShelf.id, "Two Books", "", isPrivate = false).value().bookCount shouldBe 2
                    service.updateShelf(emptyShelf.id, "Empty", "", isPrivate = false).value().bookCount shouldBe 0

                    // A book removed from the library keeps its row on the shelf but leaves the count.
                    sql.booksQueries.softDeleteById(
                        revision = 99L,
                        updated_at = 1L,
                        deleted_at = 1L,
                        client_op_id = null,
                        id = "b2",
                    )
                    service.updateShelf(twoBookShelf.id, "Two Books", "", isPrivate = false).value().bookCount shouldBe 1
                }
            }
        }

        // ── getShelf access basics (full matrix is ShelfAccessTest) ─────────────

        test("getShelf returns NotFound to a non-owner on a private shelf") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestUser("u2")
                runTest {
                    val base = makeService(sql, driver)
                    val shelf = base.actAs("u1").createShelf(name = "Secret", isPrivate = true).value()

                    val result = base.actAs("u2").getShelf(shelf.id)
                    result.shouldBeInstanceOf<AppResult.Failure>()
                    result.error.shouldBeInstanceOf<ShelfError.NotFound>()
                }
            }
        }

        test("taking a book Hardcover shelved off by hand is remembered — on that shelf only") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestBook("b1")

                runTest {
                    seedOwnedCollection(sql, driver, "u1-col", "b1")
                    val entries = HardcoverShelfEntryStore(sql, fixedClock)
                    val service = makeService(sql, driver, hardcoverShelfEntries = entries).actAs("u1")
                    val toRead = service.createShelf(name = "To Read").value()
                    val other = service.createShelf(name = "Favourites").value()
                    service.addBookToShelf(toRead.id, BookId("b1")).value()
                    service.addBookToShelf(other.id, BookId("b1")).value()
                    entries.putOnShelf("u1", "b1", toRead.id.value, hcUserBookId = 7L, seenAt = 1L)

                    service.removeBookFromShelf(other.id, BookId("b1")).value()
                    entries.recordFor("u1", "b1")!!.state shouldBe HardcoverShelfEntryState.ON_SHELF

                    service.removeBookFromShelf(toRead.id, BookId("b1")).value()
                    entries.recordFor("u1", "b1")!!.state shouldBe HardcoverShelfEntryState.USER_REMOVED
                }
            }
        }

        test("Hardcover's own removal, through the repository, is never taken for the user's") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestBook("b1")

                runTest {
                    seedOwnedCollection(sql, driver, "u1-col", "b1")
                    val entries = HardcoverShelfEntryStore(sql, fixedClock)
                    val service = makeService(sql, driver, hardcoverShelfEntries = entries).actAs("u1")
                    val toRead = service.createShelf(name = "To Read").value()
                    service.addBookToShelf(toRead.id, BookId("b1")).value()
                    entries.putOnShelf("u1", "b1", toRead.id.value, hcUserBookId = 7L, seenAt = 1L)

                    ShelfBookRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry())
                        .removeBook(toRead.id.value, "b1", userId = "u1")

                    entries.recordFor("u1", "b1")!!.state shouldBe HardcoverShelfEntryState.ON_SHELF
                }
            }
        }
    })

/**
 * An ordering of exactly [size] entries: [leading] first — the shelf's real members, whose relative
 * order the reorder is expected to apply — then ids the shelf does not hold, which
 * [com.calypsan.listenup.server.sync.ShelfBookRepository.reorder] skips. Lets a size-bound test reach
 * the bound without seeding thousands of books, while still making the applied (or unapplied)
 * ordering observable.
 */
private fun orderingOf(
    size: Int,
    vararg leading: String,
): List<BookId> = List(size) { index -> BookId(leading.getOrNull(index) ?: "unshelved-$index") }

/**
 * Puts [bookIds] into a `u1`-owned collection [collectionId] so MEMBER `u1` can see them — the
 * simplest reach under the pure-union access rule (owner branch: no grant, no system user needed).
 */
private suspend fun seedOwnedCollection(
    sql: ListenUpDatabase,
    driver: SqlDriver,
    collectionId: String,
    vararg bookIds: String,
) {
    val bus = ChangeBus()
    val registry = SyncRegistry()
    CollectionRepository(db = sql, bus = bus, registry = registry, driver = driver)
        .upsert(
            CollectionSyncPayload(
                id = collectionId,
                libraryId = "test-library",
                ownerId = "u1",
                name = "u1 Collection",
                isInbox = false,
                revision = 0L,
                updatedAt = 0L,
            ),
        ).shouldSucceed()
    val collectionBookRepo = CollectionBookRepository(db = sql, bus = bus, registry = registry, driver = driver)
    for (bookId in bookIds) {
        collectionBookRepo
            .upsert(
                CollectionBookSyncPayload(
                    id = "$collectionId:$bookId",
                    collectionId = collectionId,
                    bookId = bookId,
                    createdAt = 0L,
                    revision = 0L,
                ),
            ).shouldSucceed()
    }
}

/** Asserts the result is the one denial shape, [AuthError.PermissionDenied]. */
private fun AppResult<*>.expectDenied() {
    this.shouldBeInstanceOf<AppResult.Failure>()
    error.shouldBeInstanceOf<AuthError.PermissionDenied>()
}

/** Seeds an `author`-role contributor credit linking [contributorId] ([name]) to [bookId]. */
private fun seedAuthor(
    sql: ListenUpDatabase,
    bookId: String,
    contributorId: String,
    name: String,
) {
    sql.transaction {
        val _ =
            sql.contributorsQueries.insert(
                id = contributorId,
                normalized_name = name.lowercase(),
                name = name,
                sort_name = name,
                revision = 0L,
                created_at = 0L,
                updated_at = 0L,
                deleted_at = null,
                client_op_id = null,
                asin = null,
                description = null,
                image_path = null,
                birth_date = null,
                death_date = null,
                website = null,
            )
        val _ =
            sql.bookContributorsQueries.insert(
                book_id = bookId,
                contributor_id = contributorId,
                role = "author",
                credited_as = null,
                ordinal = 0,
            )
    }
}

/** The live shelves [ownerId] owns, as stored. */
private suspend fun ownedShelves(
    sql: com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase,
    ownerId: String,
): List<com.calypsan.listenup.api.sync.ShelfSyncPayload> =
    ShelfRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry()).listOwnedBy(ownerId)
