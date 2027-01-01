package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.playback.EnginePhase
import com.calypsan.listenup.client.playback.KnownParts
import com.calypsan.listenup.client.playback.NoPartsOnRecord
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlayingParts
import com.calypsan.listenup.client.playback.playingPart
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeHomeRepository
import com.calypsan.listenup.client.test.fake.FakeLoadedBookStore
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.client.test.fake.positionFor
import com.calypsan.listenup.client.voice.testContinueListeningBook
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

class LoadedBookRepositoryImplTest :
    FunSpec({
        class Rig(
            stored: String? = null,
            migrated: Boolean = true,
            val home: FakeHomeRepository = FakeHomeRepository(),
            continueListening: HomeRepository = home,
            onRecord: PartsOnRecord = NoPartsOnRecord,
        ) {
            val parts = PlayingParts()
            val positions = FakePlaybackPositionRepository()
            val store = FakeLoadedBookStore(stored, migrated)
            val books = FakeBookRepository()
            val engine = FakePlayerEngine()
            val repository =
                LoadedBookRepositoryImpl(
                    store = store,
                    bookRepository = books,
                    positionRepository = positions,
                    homeRepository = continueListening,
                    engine = engine,
                    parts = parts,
                    partsOnRecord = onRecord,
                )
        }

        test("a fresh install is Restoring, then NothingLoaded, from local storage alone") {
            runTest {
                val rig = Rig()
                rig.repository.observe().test {
                    awaitItem() shouldBe LoadedBook.Restoring
                    awaitItem() shouldBe LoadedBook.NothingLoaded
                }
                rig.store.reads shouldBe 1
            }
        }

        test("a storage read that throws reads as NothingLoaded, never stuck Restoring") {
            runTest {
                val rig = Rig(stored = "b1")
                rig.store.readFailure = IllegalStateException("keystore locked")
                rig.repository.observe().test {
                    awaitItem() shouldBe LoadedBook.Restoring
                    awaitItem() shouldBe LoadedBook.NothingLoaded
                }
                rig.repository.observeLoadedBookId().test {
                    awaitItem() shouldBe null
                }
            }
        }

        test("a persisted id with a Room row restores as Loaded, paused, not finished") {
            runTest {
                val rig = Rig(stored = "b1")
                rig.books.setBookDetail(TestData.bookDetail(id = "b1"))
                rig.repository.observe().test {
                    awaitItem() shouldBe LoadedBook.Restoring
                    awaitItem() shouldBe LoadedBook.Loaded(bookId = "b1", isPlaying = false, isFinished = false)
                }
            }
        }

        context("a book left in a part of it") {
            val part = playingPart(BookId("b1"), startMs = 100_000, endMs = 200_000, bookDurationMs = 300_000)

            fun left(
                entryId: String?,
                isFinished: Boolean = false,
            ) = positionFor("b1", positionMs = 150_000, isFinished = isFinished).copy(readingOrderEntryId = entryId)

            test("restores the part, also when the book is finished") {
                runTest {
                    [false, true].forEach { isFinished ->
                        val rig = Rig(stored = "b1", onRecord = KnownParts(part))
                        rig.books.setBookDetail(TestData.bookDetail(id = "b1"))
                        rig.positions.setPosition(left(part.entryId.value, isFinished))
                        rig.repository.observe().test {
                            awaitItem() shouldBe LoadedBook.Restoring
                            awaitItem() shouldBe
                                LoadedBook.Loaded("b1", isPlaying = false, isFinished = isFinished, part = part.entryId)
                        }
                        rig.parts.of(BookId("b1"))?.entryId shouldBe part.entryId
                    }
                }
            }

            test("restores the book when the part is in no order any more, but not a finished book") {
                runTest {
                    val rig = Rig(stored = "b1")
                    rig.positions.setPosition(left(part.entryId.value))
                    rig.repository.loadedBookId() shouldBe BookId("b1")
                    rig.parts.of(BookId("b1")) shouldBe null

                    val finished = Rig(stored = "b1")
                    finished.positions.setPosition(left(part.entryId.value, isFinished = true))
                    finished.repository.loadedBookId() shouldBe null
                }
            }

            test("gives way to what is in progress once the part has ended") {
                runTest {
                    val last = playingPart(BookId("b1"), startMs = 200_000, endMs = 300_000, bookDurationMs = 300_000)
                    // The last part of a book rests at its beginning.
                    [part to part.stopMs, last to last.startMs].forEach { [ended, restsAt] ->
                        val rig = Rig(stored = "b1", onRecord = KnownParts(ended, finished = setOf(ended.entryId)))
                        rig.positions.setPosition(left(ended.entryId.value).copy(positionMs = restsAt))
                        rig.home.continueListeningBooks = [testContinueListeningBook(bookId = "next")]
                        rig.repository.loadedBookId() shouldBe BookId("next")
                        rig.parts.of(BookId("b1")) shouldBe null
                        rig.store.stored shouldBe "next"
                    }
                }
            }

            test("is restored where they are in a part they had finished before, or have only just begun") {
                runTest {
                    val again = Rig(stored = "b1", onRecord = KnownParts(part, finished = setOf(part.entryId)))
                    again.positions.setPosition(left(part.entryId.value))
                    again.repository.loadedBookId() shouldBe BookId("b1")

                    val last = playingPart(BookId("b1"), startMs = 200_000, endMs = 300_000, bookDurationMs = 300_000)
                    val begun = Rig(stored = "b1", onRecord = KnownParts(last))
                    begun.positions.setPosition(left(last.entryId.value).copy(positionMs = last.startMs))
                    begun.repository.loadedBookId() shouldBe BookId("b1")
                }
            }

            test("leaves alone what the listener chose before it was read") {
                runTest {
                    val rig = Rig(stored = "b1", onRecord = KnownParts(part))
                    rig.positions.setPosition(left(part.entryId.value))
                    rig.parts.chooseBook(BookId("b1"), atMs = 1L)
                    rig.repository.loadedBookId() shouldBe BookId("b1")
                    rig.parts.of(BookId("b1")) shouldBe null
                }
            }
        }

        test("a persisted id whose row is gone reads as NothingLoaded") {
            runTest {
                val rig = Rig(stored = "gone")
                rig.repository.observe().test {
                    awaitItem() shouldBe LoadedBook.Restoring
                    awaitItem() shouldBe LoadedBook.NothingLoaded
                }
            }
        }

        test("it emits on play/pause and on finish, and never on a position tick") {
            runTest {
                val rig = Rig(stored = "b1")
                rig.books.setBookDetail(TestData.bookDetail(id = "b1"))
                rig.positions.setPosition(positionFor("b1", positionMs = 1_000))
                rig.repository.observe().test {
                    awaitItem() shouldBe LoadedBook.Restoring
                    awaitItem() shouldBe LoadedBook.Loaded("b1", isPlaying = false, isFinished = false)
                    rig.engine.loadedBookId.value = BookId("b1")
                    rig.engine.phase.value = EnginePhase.PLAYING
                    awaitItem() shouldBe LoadedBook.Loaded("b1", isPlaying = true, isFinished = false)
                    rig.positions.setPosition(positionFor("b1", positionMs = 11_000))
                    rig.engine.positionMs.value = 11_000
                    expectNoEvents()
                    rig.engine.phase.value = EnginePhase.PAUSED
                    awaitItem() shouldBe LoadedBook.Loaded("b1", isPlaying = false, isFinished = false)
                    rig.positions.setPosition(positionFor("b1", positionMs = 5_400_000, isFinished = true))
                    awaitItem() shouldBe LoadedBook.Loaded("b1", isPlaying = false, isFinished = true)
                }
            }
        }

        test("setLoaded persists and emits; clear persists null") {
            runTest {
                val rig = Rig()
                rig.books.setBookDetail(TestData.bookDetail(id = "b2"))
                rig.repository.setLoaded(BookId("b2"))
                rig.store.stored shouldBe "b2"
                rig.repository.loadedBookId() shouldBe BookId("b2")
                rig.repository.clear()
                rig.store.stored shouldBe null
                rig.repository.loadedBookId() shouldBe null
            }
        }

        test("the engine playing a different book does not count as the loaded book playing") {
            runTest {
                val rig = Rig(stored = "b1")
                rig.books.setBookDetail(TestData.bookDetail(id = "b1"))
                rig.engine.loadedBookId.value = BookId("other")
                rig.engine.phase.value = EnginePhase.PLAYING
                rig.repository.observe().test {
                    awaitItem() shouldBe LoadedBook.Restoring
                    awaitItem() shouldBe LoadedBook.Loaded("b1", isPlaying = false, isFinished = false)
                }
            }
        }

        // ── A launch never brings back a finished book: the player moves on to what is in progress ─────────────

        test("a remembered book that is finished at launch gives way to the first Continue Listening book") {
            runTest {
                val rig = Rig(stored = "finished")
                rig.positions.setPosition(positionFor("finished", positionMs = 5_400_000, isFinished = true))
                rig.home.continueListeningBooks = [testContinueListeningBook(bookId = "next")]
                rig.repository.loadedBookId() shouldBe BookId("next")
                rig.store.stored shouldBe "next"
            }
        }

        test("a remembered book that is finished at launch, with nothing in progress, loads nothing and forgets it") {
            runTest {
                val rig = Rig(stored = "finished")
                rig.positions.setPosition(positionFor("finished", positionMs = 5_400_000, isFinished = true))
                rig.repository.loadedBookId() shouldBe null
                rig.store.stored shouldBe null
            }
        }

        test("a remembered book still in progress is kept, even when another book leads Continue Listening") {
            runTest {
                val rig = Rig(stored = "mine")
                rig.positions.setPosition(positionFor("mine", positionMs = 60_000))
                rig.home.continueListeningBooks = [testContinueListeningBook(bookId = "elsewhere")]
                rig.repository.loadedBookId() shouldBe BookId("mine")
                rig.store.stored shouldBe "mine"
            }
        }

        test("a finished book whose replacement cannot be read loads nothing now and is retried next launch") {
            runTest {
                val home = FakeHomeRepository()
                val unreadable =
                    object : HomeRepository by home {
                        override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> =
                            AppResult.Failure(PlaybackError.CouldNotStart())
                    }
                val rig = Rig(stored = "finished", home = home, continueListening = unreadable)
                rig.positions.setPosition(positionFor("finished", positionMs = 5_400_000, isFinished = true))
                rig.repository.loadedBookId() shouldBe null
                rig.store.stored shouldBe "finished"
            }
        }

        // ── The upgrade: an install from before the loaded-book key has none, so it is seeded once ──────────────

        test("the first read after the upgrade seeds the first Continue Listening book and records that it did") {
            runTest {
                val rig = Rig(migrated = false)
                rig.home.continueListeningBooks = [testContinueListeningBook(bookId = "b1")]
                rig.repository.loadedBookId() shouldBe BookId("b1")
                rig.store.stored shouldBe "b1"
                rig.store.migrated shouldBe true
            }
        }

        test("once seeded, a book the listener closed stays closed: Continue Listening's first book is not brought back") {
            runTest {
                val rig = Rig(stored = null, migrated = true)
                rig.home.continueListeningBooks = [testContinueListeningBook(bookId = "b1")]
                rig.repository.loadedBookId() shouldBe null
                rig.store.stored shouldBe null
            }
        }

        test("an upgrade with nothing ever played loads nothing, and records the seed so it never runs again") {
            runTest {
                val rig = Rig(migrated = false)
                rig.repository.loadedBookId() shouldBe null
                rig.store.stored shouldBe null
                rig.store.migrated shouldBe true
            }
        }

        test("a key already written is kept over Continue Listening's first book, and the seed is recorded") {
            runTest {
                val rig = Rig(stored = "b2", migrated = false)
                rig.home.continueListeningBooks = [testContinueListeningBook(bookId = "b1")]
                rig.repository.loadedBookId() shouldBe BookId("b2")
                rig.store.migrated shouldBe true
            }
        }

        test("a history that cannot be read loads nothing now and leaves the seed for the next launch") {
            runTest {
                val home = FakeHomeRepository()
                val unreadable =
                    object : HomeRepository by home {
                        override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> =
                            AppResult.Failure(PlaybackError.CouldNotStart())
                    }
                val rig = Rig(migrated = false, home = home, continueListening = unreadable)
                rig.repository.loadedBookId() shouldBe null
                rig.store.migrated shouldBe false
            }
        }
    })
