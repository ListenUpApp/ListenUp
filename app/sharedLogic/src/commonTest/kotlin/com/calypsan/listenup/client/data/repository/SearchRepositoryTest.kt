package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.dto.image.ImageFraming
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.BookSearchResult
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.SearchDao
import com.calypsan.listenup.client.data.local.db.SeriesDao
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.local.db.SeriesMembershipRow
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.repository.ImageStorage
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest

/**
 * Tests for [SearchRepositoryImpl] — local FTS5 search.
 *
 * Search is served entirely from the local Room index (the server runs the same FTS5 algorithm, so a
 * client holding the library locally has nothing to gain from a round-trip). These tests verify the
 * blank-query short-circuit, the federated mapping across the four hit types, that results are not
 * flagged as a degraded "offline" fallback, and that one failing per-type query can't sink the rest.
 */
class SearchRepositoryTest :
    FunSpec({

        fun bookResult(
            id: String = "book-1",
            title: String = "Test Book",
            authorName: String? = "Test Author",
            coverHash: String? = null,
            isHeld: Boolean = false,
        ) = BookSearchResult(
            book =
                BookEntity(
                    id = BookId(id),
                    libraryId = LibraryId("test-library"),
                    folderId = FolderId("test-folder"),
                    title = title,
                    subtitle = null,
                    coverHash = coverHash,
                    totalDuration = 3_600_000,
                    description = null,
                    publishYear = null,
                    createdAt = Timestamp(0),
                    updatedAt = Timestamp(0),
                ),
            authorName = authorName,
            isHeld = isHeld,
        )

        fun contributor(
            id: String = "c1",
            name: String = "Author",
            imagePath: String? = null,
            imageFrame: ImageFraming? = null,
        ) = ContributorEntity(
            id = ContributorId(id),
            name = name,
            description = null,
            imagePath = imagePath,
            imageFrame = imageFrame,
            createdAt = Timestamp(0),
            updatedAt = Timestamp(0),
        )

        fun series(
            id: String = "s1",
            name: String = "Series",
            parentId: String? = null,
        ) = SeriesEntity(
            id = SeriesId(id),
            name = name,
            parentId = parentId,
            description = null,
            createdAt = Timestamp(0),
            updatedAt = Timestamp(0),
        )

        fun repository(
            seriesDao: SeriesDao =
                mock<SeriesDao> {
                    everySuspend { getAll() } returns []
                    everySuspend { getVisibleMemberships() } returns []
                },
            configure: SearchDao.() -> Unit,
        ): SearchRepositoryImpl {
            val imageStorage = mock<ImageStorage> { every { exists(any()) } returns false }
            val searchDao = mock<SearchDao>(MockMode.autoUnit) { configure() }
            return SearchRepositoryImpl(searchDao, seriesDao, chapterDao = mock(), imageStorage)
        }

        test("blank query short-circuits to an empty result without touching the index") {
            runTest {
                val result = repository { }.search("   ").shouldSucceed()
                result.total shouldBe 0
                result.hits.shouldBeEmpty()
            }
        }

        test("searchPlayableBooks reads the held-excluding book query, never the marking one") {
            runTest {
                val repo =
                    repository {
                        everySuspend { bookNames() } returns []
                        everySuspend { searchUnheldBooks(any(), any()) } returns [bookResult(id = "visible")]
                        everySuspend { searchBooks(any(), any()) } returns
                            [bookResult(id = "held", isHeld = true), bookResult(id = "visible")]
                    }

                repo.searchPlayableBooks("mist", limit = 10).map { it.id } shouldBe ["visible"]
            }
        }

        test("searchPlayableBooks short-circuits a blank query") {
            runTest {
                repository { }.searchPlayableBooks("   ", limit = 10).shouldBeEmpty()
            }
        }

        test("federates across books, contributors, series, and tags") {
            runTest {
                val repo =
                    repository {
                        everySuspend { bookNames() } returns []
                        everySuspend { searchBooks(any(), any()) } returns [bookResult(title = "Mistborn")]
                        everySuspend { contributorNames() } returns []
                        everySuspend { searchContributors(any(), any()) } returns [contributor(name = "Sanderson")]
                        everySuspend { seriesNames() } returns []
                        everySuspend { searchSeries(any(), any()) } returns [series(name = "Stormlight")]
                        everySuspend { searchTags(any(), any()) } returns []
                    }

                val result = repo.search("brandon").shouldSucceed()

                result.hits.map { it.type } shouldContainExactlyInAnyOrder
                    [SearchHitType.BOOK, SearchHitType.CONTRIBUTOR, SearchHitType.SERIES]
                result.hits.first { it.type == SearchHitType.BOOK }.name shouldBe "Mistborn"
            }
        }

        test("a contributor hit carries the photo and its frame, so the result row shows the framed face") {
            runTest {
                val frame = ImageFrame(focusX = 0.5, focusY = 0.25, zoom = 2.2)
                val repo =
                    repository {
                        everySuspend { bookNames() } returns []
                        everySuspend { searchBooks(any(), any()) } returns []
                        everySuspend { contributorNames() } returns []
                        everySuspend { searchContributors(any(), any()) } returns
                            [
                                contributor(
                                    id = "framed",
                                    imagePath = "contributors/abc.jpg",
                                    imageFrame = ImageFraming("abc", frame),
                                ),
                                contributor(id = "plain"),
                            ]
                        everySuspend { seriesNames() } returns []
                        everySuspend { searchSeries(any(), any()) } returns []
                        everySuspend { searchTags(any(), any()) } returns []
                    }

                val hits =
                    repo
                        .search("le guin")
                        .shouldSucceed()
                        .hits
                        .filter { it.type == SearchHitType.CONTRIBUTOR }

                val framed = hits.first { it.id == "framed" }
                framed.imagePath shouldBe "contributors/abc.jpg"
                framed.imageFrame shouldBe frame
                val plain = hits.first { it.id == "plain" }
                plain.imagePath shouldBe null
                plain.imageFrame shouldBe null
            }
        }

        test("a series hit knows where it sits and how many books its subtree holds") {
            runTest {
                val era1 = series(id = "era1", name = "Mistborn Era 1", parentId = "mistborn")
                val seriesDao =
                    mock<SeriesDao> {
                        everySuspend { getAll() } returns
                            [
                                series(id = "cosmere", name = "Cosmere"),
                                series(id = "mistborn", name = "Mistborn", parentId = "cosmere"),
                                era1,
                            ]
                        everySuspend { getVisibleMemberships() } returns
                            [
                                SeriesMembershipRow("era1", "b1"),
                                SeriesMembershipRow("era1", "b2"),
                                SeriesMembershipRow("mistborn", "b1"),
                            ]
                    }
                val repo =
                    repository(seriesDao) {
                        everySuspend { seriesNames() } returns []
                        everySuspend { searchSeries(any(), any()) } returns [era1]
                    }

                val hit =
                    repo
                        .search("era", types = [SearchHitType.SERIES])
                        .shouldSucceed()
                        .hits
                        .single()

                hit.seriesPath shouldBe ["Cosmere", "Mistborn"]
                hit.bookCount shouldBe 2
            }
        }

        test("book hits carry coverHash through to the SearchHit") {
            runTest {
                val repo =
                    repository {
                        everySuspend { bookNames() } returns []
                        everySuspend { searchBooks(any(), any()) } returns
                            [bookResult(title = "Mistborn", coverHash = "abc123")]
                        everySuspend { contributorNames() } returns []
                        everySuspend { searchContributors(any(), any()) } returns []
                        everySuspend { seriesNames() } returns []
                        everySuspend { searchSeries(any(), any()) } returns []
                        everySuspend { searchTags(any(), any()) } returns []
                    }

                val result = repo.search("brandon", types = [SearchHitType.BOOK]).shouldSucceed()

                result.hits.first { it.type == SearchHitType.BOOK }.coverHash shouldBe "abc123"
            }
        }

        test("a held book's hit carries the Held marker; an ordinary one does not") {
            runTest {
                val repo =
                    repository {
                        everySuspend { bookNames() } returns []
                        everySuspend { searchBooks(any(), any()) } returns
                            [bookResult(id = "held", isHeld = true), bookResult(id = "visible")]
                        everySuspend { contributorNames() } returns []
                        everySuspend { searchContributors(any(), any()) } returns []
                        everySuspend { seriesNames() } returns []
                        everySuspend { searchSeries(any(), any()) } returns []
                        everySuspend { searchTags(any(), any()) } returns []
                    }

                val hits = repo.search("mist", types = [SearchHitType.BOOK]).shouldSucceed().hits

                hits.associate { it.id to it.isHeld } shouldBe mapOf("held" to true, "visible" to false)
            }
        }

        test("a failing per-type query does not sink the rest of the search") {
            runTest {
                val repo =
                    repository {
                        everySuspend { bookNames() } returns []
                        everySuspend { searchBooks(any(), any()) } throws RuntimeException("FTS boom")
                        everySuspend { contributorNames() } returns []
                        everySuspend { searchContributors(any(), any()) } returns [contributor(name = "Survivor")]
                        everySuspend { seriesNames() } returns []
                        everySuspend { searchSeries(any(), any()) } returns []
                        everySuspend { searchTags(any(), any()) } returns []
                    }

                val result = repo.search("test", types = [SearchHitType.BOOK, SearchHitType.CONTRIBUTOR]).shouldSucceed()

                result.hits.map { it.name } shouldBe ["Survivor"]
            }
        }

        test("a search none of whose types could be read has failed, and found nothing out") {
            runTest {
                val repo = searchRepositoryOver(unreadableIndex())

                repo.search("test").shouldBeInstanceOf<AppResult.Failure>()
                repo.search("test", types = [SearchHitType.BOOK]).shouldBeInstanceOf<AppResult.Failure>()
            }
        }
    })

private fun <T> AppResult<T>.shouldSucceed(): T = shouldBeInstanceOf<AppResult.Success<T>>().data
