package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.SearchResult
import com.calypsan.listenup.client.presentation.search.SearchUiState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

private fun hits(
    type: SearchHitType,
    count: Int,
) = (1..count).map { SearchHit(id = "$type$it", type = type, name = "$type $it", bookCount = it) }

private fun results(hits: List<SearchHit>) =
    SearchUiState.Results(
        query = "holmes",
        selectedTypes = [],
        result = SearchResult(query = "holmes", total = hits.size, tookMs = 0, hits = hits),
    )

class TvSearchContentTest :
    FunSpec({
        test("four books, and three of each other kind") {
            val all = [SearchHitType.BOOK, SearchHitType.SERIES, SearchHitType.CONTRIBUTOR].flatMap { hits(it, 9) }

            val found = results(all).onTelevision().shouldBeInstanceOf<TvSearchContent.Found>()

            found.books.map { it.id } shouldBe ["BOOK1", "BOOK2", "BOOK3", "BOOK4"]
            found.series.map { it.id } shouldBe ["SERIES1", "SERIES2", "SERIES3"]
            found.people.map { it.id } shouldBe ["CONTRIBUTOR1", "CONTRIBUTOR2", "CONTRIBUTOR3"]
        }

        test("a tag alone is nothing found, for a television has no page to open it on") {
            results(hits(SearchHitType.TAG, 2)).onTelevision() shouldBe TvSearchContent.Nothing("holmes")
        }

        test("a series that only holds other series doesn't say that it has no books") {
            val parent = SearchHit(id = "s", type = SearchHitType.SERIES, name = "Parent", bookCount = 0)

            results([parent]).onTelevision() shouldBe
                TvSearchContent.Found(books = [], series = [TvFound("s", "Parent", bookCount = null)], people = [])
        }

        test("too few letters is not nothing found") {
            SearchUiState.TooShort("ho", []).onTelevision() shouldBe TvSearchContent.TooShort
        }
    })
