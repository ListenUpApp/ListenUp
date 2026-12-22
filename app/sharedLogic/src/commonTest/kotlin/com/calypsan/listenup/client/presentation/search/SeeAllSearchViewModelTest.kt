package com.calypsan.listenup.client.presentation.search

import app.cash.turbine.test
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.repository.searchRepositoryOver
import com.calypsan.listenup.client.data.repository.unreadableIndex
import com.calypsan.listenup.client.domain.model.MIN_SEARCH_QUERY_LENGTH
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.SearchResult
import com.calypsan.listenup.client.domain.repository.SearchRepository
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Tests for [SeeAllSearchViewModel].
 *
 * Every test calls [keepStateHot] because `state` uses `stateIn(WhileSubscribed)` —
 * without an active collector the upstream pipeline is torn down.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeeAllSearchViewModelTest :
    FunSpec({
        val testDispatcher = StandardTestDispatcher()

        class TestFixture {
            val searchRepository: SearchRepository = mock()

            fun build(): SeeAllSearchViewModel = SeeAllSearchViewModel(searchRepository = searchRepository)
        }

        fun TestScope.createFixture(): TestFixture = TestFixture()

        fun TestScope.keepStateHot(viewModel: SeeAllSearchViewModel) {
            backgroundScope.launch { viewModel.state.collect { } }
        }

        fun bookHit(
            id: String,
            name: String = "Book $id",
        ): SearchHit = SearchHit(id = id, type = SearchHitType.BOOK, name = name)

        fun seriesHit(
            id: String,
            name: String = "Series $id",
        ): SearchHit = SearchHit(id = id, type = SearchHitType.SERIES, name = name)

        fun searchResult(hits: List<SearchHit>): AppResult<SearchResult> =
            AppResult.Success(SearchResult(query = "test", total = hits.size, tookMs = 5L, hits = hits))

        beforeTest {
            Dispatchers.setMain(testDispatcher)
        }

        afterTest {
            Dispatchers.resetMain()
        }

        test("initial state is Idle before any load") {
            runTest {
                val viewModel = createFixture().build()
                keepStateHot(viewModel)
                advanceUntilIdle()

                viewModel.state.value shouldBe SeeAllSearchUiState.Idle
            }
        }

        test("load below MIN_SEARCH_QUERY_LENGTH emits TooShort without calling search") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                keepStateHot(viewModel)

                val belowFloor = "a".repeat(MIN_SEARCH_QUERY_LENGTH - 1)
                viewModel.load(query = belowFloor, type = SearchHitType.BOOK)
                advanceUntilIdle()

                viewModel.state.value shouldBe SeeAllSearchUiState.TooShort
                verifySuspend(VerifyMode.not) {
                    fixture.searchRepository.search(any(), any(), any(), any(), any())
                }
            }
        }

        test("load at MIN_SEARCH_QUERY_LENGTH calls search") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.searchRepository.search(any(), any(), any(), any(), any()) } returns
                    searchResult([])
                val viewModel = fixture.build()
                keepStateHot(viewModel)

                val atFloor = "a".repeat(MIN_SEARCH_QUERY_LENGTH)
                viewModel.load(query = atFloor, type = SearchHitType.BOOK)
                advanceUntilIdle()

                viewModel.state.value.shouldBeInstanceOf<SeeAllSearchUiState.Results>()
                verifySuspend {
                    fixture.searchRepository.search(
                        query = atFloor,
                        types = [SearchHitType.BOOK],
                        genres = null,
                        genrePath = null,
                        limit = 100,
                    )
                }
            }
        }

        test("load emits Results carrying the requested type and only that type's hits") {
            runTest {
                val fixture = createFixture()
                val hits = (1..6).map { bookHit("book-$it") }
                everySuspend { fixture.searchRepository.search(any(), any(), any(), any(), any()) } returns
                    searchResult(hits)
                val viewModel = fixture.build()
                keepStateHot(viewModel)

                viewModel.load(query = "dragon", type = SearchHitType.BOOK)
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeeAllSearchUiState.Results>()
                state.type shouldBe SearchHitType.BOOK
                state.query shouldBe "dragon"
                state.hits.size shouldBe 6
                verifySuspend {
                    fixture.searchRepository.search(
                        query = "dragon",
                        types = [SearchHitType.BOOK],
                        genres = null,
                        genrePath = null,
                        limit = 100,
                    )
                }
            }
        }

        test("load filters out hits whose type does not match the request") {
            runTest {
                val fixture = createFixture()
                val mixed = [seriesHit("s-1"), bookHit("b-1"), seriesHit("s-2")]
                everySuspend { fixture.searchRepository.search(any(), any(), any(), any(), any()) } returns
                    searchResult(mixed)
                val viewModel = fixture.build()
                keepStateHot(viewModel)

                viewModel.load(query = "saga", type = SearchHitType.SERIES)
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeeAllSearchUiState.Results>()
                state.hits.map { it.id } shouldBe ["s-1", "s-2"]
            }
        }

        test("Try again runs the same search again after a failure") {
            runTest {
                val fixture = createFixture()
                var reachable = false
                everySuspend {
                    fixture.searchRepository.search(any(), any(), any(), any(), any())
                } calls {
                    if (reachable) searchResult([bookHit("b1")]) else AppResult.Failure(TransportError.NetworkUnavailable())
                }
                val viewModel = fixture.build()
                keepStateHot(viewModel)
                viewModel.load(query = "test", type = SearchHitType.BOOK)
                advanceUntilIdle()
                viewModel.state.value.shouldBeInstanceOf<SeeAllSearchUiState.Error>()

                reachable = true
                viewModel.retry()
                advanceUntilIdle()

                viewModel.state.value
                    .shouldBeInstanceOf<SeeAllSearchUiState.Results>()
                    .hits
                    .map { it.id } shouldBe ["b1"]
            }
        }

        test("load failure emits Error with user-friendly message") {
            runTest {
                val fixture = createFixture()
                everySuspend {
                    fixture.searchRepository.search(any(), any(), any(), any(), any())
                } returns AppResult.Failure(TransportError.NetworkUnavailable())
                val viewModel = fixture.build()
                keepStateHot(viewModel)

                viewModel.load(query = "test", type = SearchHitType.BOOK)
                advanceUntilIdle()

                val state = viewModel.state.value.shouldBeInstanceOf<SeeAllSearchUiState.Error>()
                state.message shouldBe "Search unavailable. Please try again."
            }
        }

        test("an index that can't be read is a failed search, not one that found nothing") {
            runTest {
                val viewModel = SeeAllSearchViewModel(searchRepository = searchRepositoryOver(unreadableIndex()))
                keepStateHot(viewModel)

                viewModel.load(query = "dune", type = SearchHitType.BOOK)

                viewModel.state.first { it is SeeAllSearchUiState.Results || it is SeeAllSearchUiState.Error } shouldBe
                    SeeAllSearchUiState.Error("Search unavailable. Please try again.")
            }
        }

        test("onResultClicked on book emits NavigateToBook") {
            runTest {
                val viewModel = createFixture().build()
                keepStateHot(viewModel)
                advanceUntilIdle()

                viewModel.navActions.test {
                    viewModel.onResultClicked(bookHit("book-123"))
                    advanceUntilIdle()
                    val action = awaitItem().shouldBeInstanceOf<SearchNavAction.NavigateToBook>()
                    action.bookId shouldBe "book-123"
                }
            }
        }

        test("onResultClicked on series emits NavigateToSeries") {
            runTest {
                val viewModel = createFixture().build()
                keepStateHot(viewModel)
                advanceUntilIdle()

                viewModel.navActions.test {
                    viewModel.onResultClicked(seriesHit("series-789"))
                    advanceUntilIdle()
                    val action = awaitItem().shouldBeInstanceOf<SearchNavAction.NavigateToSeries>()
                    action.seriesId shouldBe "series-789"
                }
            }
        }
    })
