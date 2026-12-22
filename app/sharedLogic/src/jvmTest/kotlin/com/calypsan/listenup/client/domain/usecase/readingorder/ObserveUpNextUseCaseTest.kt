package com.calypsan.listenup.client.domain.usecase.readingorder

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.awaitItemMatching
import com.calypsan.listenup.client.data.repository.homeRepositoryOf
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.model.NextInOrder
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first

/** Up next from Room to card: each thing the reader does, and each thing that arrives by sync, moves it. */
class ObserveUpNextUseCaseTest :
    FunSpec({
        test("finishing a book in a followed order gives the next one, with its book's details") {
            withUpNextRig {
                seedCosmere()
                follow("cosmere", "ultimate")
                observeUpNext().test {
                    awaitItem() shouldBe []
                    finish("final-empire")
                    awaitItem() shouldBe
                        [
                            UpNextCard(
                                orderId = "ultimate",
                                orderName = "ultimate",
                                number = 2,
                                total = 4,
                                seriesId = "cosmere",
                                bookId = "well",
                                title = "well",
                                authorNames = "",
                                narratorNames = null,
                                coverPath = null,
                                coverHash = null,
                                isDownloaded = false,
                            ),
                        ]
                    downloads.setStatus("well", completed("well"))
                    awaitItem().single().isDownloaded shouldBe true
                }
            }
        }

        test("starting the book removes the card, and discarding, restarting or finishing it brings one back") {
            withUpNextRig {
                seedCosmere()
                follow("cosmere", "ultimate")
                finish("final-empire")
                observeUpNext().test {
                    awaitBooks("well")
                    listen("well")
                    awaitBooks()
                    val _ = positions.discardProgress(BookId("well"))
                    awaitBooks("well")
                    listen("well")
                    awaitBooks()
                    val _ = positions.restartBook(BookId("well"))
                    awaitBooks("well")
                    finish("well")
                    awaitBooks("warbreaker")
                }
            }
        }

        test("a book loaded in the player counts as started before its first position is saved, unless it is finished") {
            withUpNextRig {
                seedCosmere()
                follow("cosmere", "ultimate")
                finish("final-empire")
                observeUpNext().test {
                    awaitBooks("well")
                    load("well")
                    awaitBooks()
                    load("final-empire")
                    awaitBooks("well")
                    loadedBook.loaded.value = LoadedBook.NothingLoaded
                    expectNoEvents()
                }
            }
        }

        test("following, unfollowing, Undo and deleting the order all act at once") {
            withUpNextRig {
                seedCosmere()
                finish("final-empire")
                observeUpNext().test {
                    awaitBooks()
                    follow("cosmere", "ultimate")
                    awaitBooks("well")
                    follow("cosmere", null)
                    awaitBooks()
                    follow("cosmere", "ultimate")
                    awaitBooks("well")
                    db.readingOrderDao().softDelete("ultimate", deletedAt = 5, revision = 2)
                    awaitBooks()
                }
            }
        }

        test("a held book is passed over until it is released") {
            withUpNextRig {
                seedCosmere()
                follow("cosmere", "ultimate")
                finish("final-empire")
                HeldBookFixture.hold(db, "well")
                observeUpNext().test {
                    awaitItemMatching { it.isNotEmpty() }.single().run { "$bookId $number/$total" } shouldBe "warbreaker 2/3"
                    HeldBookFixture.applyReleaseEcho(db, "well")
                    awaitItemMatching { it.singleOrNull()?.bookId == "well" }.single().run { "$number/$total" } shouldBe "2/4"
                }
            }
        }

        test("a book that syncs late takes its place when it arrives") {
            withUpNextRig {
                seedCosmere()
                order("late", "mistborn", "final-empire", "secret-history", "well")
                follow("mistborn", "late")
                finish("final-empire")
                observeUpNext().test {
                    awaitItemMatching { it.isNotEmpty() }.single().run { "$bookId $number/$total" } shouldBe "well 2/2"
                    book("secret-history", "mistborn")
                    awaitItemMatching { it.singleOrNull()?.bookId == "secret-history" }
                        .single()
                        .run { "$number/$total" } shouldBe "2/3"
                }
            }
        }

        test("the finished book's next book is the Up next card's, not the series' next") {
            withUpNextRig {
                seedCosmere()
                follow("cosmere", "ultimate")
                finish("final-empire")
                finish("well", at = 2_000L)
                val card = observeUpNext().first { it.isNotEmpty() }.single()
                val next = observeNextInSeries("well").first { it != null }!!

                card.bookId shouldBe "warbreaker"
                next.bookId shouldBe card.bookId
                next.order shouldBe NextInOrder(card.orderName, card.number)

                follow("cosmere", null)
                observeNextInSeries("well").first { it?.order == null }?.bookId shouldBe "alloy"
            }
        }

        test("a book of the order still in progress blocks its card, however many were played since") {
            withUpNextRig {
                seedCosmere()
                follow("cosmere", "ultimate")
                finish("final-empire")
                listen("alloy")
                repeat(12) { index ->
                    book("other$index", "mistborn")
                    listen("other$index")
                }
                observeUpNext().first() shouldBe []
            }
        }

        test("the next book is never one to resume: Continue Listening doesn't have it") {
            withUpNextRig {
                seedCosmere()
                follow("cosmere", "ultimate")
                finish("final-empire")
                val home = homeRepositoryOf(bookRepository = books, playbackPositionDao = db.playbackPositionDao())

                observeUpNext().first { it.isNotEmpty() }.single().bookId shouldBe "well"
                home.getContinueListening(10) shouldBe AppResult.Success([])
                home.observeContinueListening(10).first() shouldBe []
            }
        }

        // ── What it costs ───────────────────────────────────────────────────────

        test("a reader who follows no order never reads the library's hierarchy") {
            withUpNextRig {
                seedCosmere()
                finish("final-empire")
                observeUpNext().first() shouldBe []
                hierarchyReads shouldBe 0

                follow("cosmere", "ultimate")
                observeUpNext().first { it.isNotEmpty() }.single().bookId shouldBe "well"
                hierarchyReads shouldBe 1
            }
        }

        test("saving a position a hundred times while a book plays says nothing new") {
            withUpNextRig {
                seedCosmere()
                follow("cosmere", "ultimate")
                finish("final-empire")
                listen("alloy")
                observeFollowedReading().test {
                    val before = awaitItem()
                    repeat(100) { tick -> listen("alloy", positionMs = 60_000L + tick * 1_000L) }
                    finish("well", at = 2_000L)
                    // The very next value is the finish: none of the hundred saves emitted.
                    awaitItem().states.size shouldBe before.states.size + 1
                }
            }
        }
    })

private suspend fun ReceiveTurbine<List<UpNextCard>>.awaitBooks(vararg ids: String) {
    awaitItem().map { it.bookId } shouldBe ids.toList()
}

private fun completed(id: String) = BookDownloadStatus.Completed(id, totalBytes = 1)
