package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDetail
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.web.features.listeninghistory.DetailActions
import com.calypsan.listenup.web.features.listeninghistory.EVENING
import com.calypsan.listenup.web.features.listeninghistory.FakeHistory
import com.calypsan.listenup.web.features.listeninghistory.HistoryActions
import com.calypsan.listenup.web.features.listeninghistory.HistoryClock
import com.calypsan.listenup.web.features.listeninghistory.HistoryListMemory
import com.calypsan.listenup.web.features.listeninghistory.HistoryPage
import com.calypsan.listenup.web.features.listeninghistory.SittingColumn
import com.calypsan.listenup.web.features.listeninghistory.SittingSheet
import com.calypsan.listenup.web.features.listeninghistory.TODAY
import com.calypsan.listenup.web.features.listeninghistory.TestHistoryPage
import com.calypsan.listenup.web.features.listeninghistory.ZONE
import com.calypsan.listenup.web.features.listeninghistory.book
import com.calypsan.listenup.web.features.listeninghistory.brief
import com.calypsan.listenup.web.features.listeninghistory.day
import com.calypsan.listenup.web.features.listeninghistory.detailOf
import com.calypsan.listenup.web.features.listeninghistory.readyHistory
import com.calypsan.listenup.web.features.listeninghistory.sitting
import io.kotest.core.spec.style.FunSpec

/**
 * Every class the listening history renders is defined in the design sheet. A failure names the shape that rendered
 * the undefined class; see [ClassContractTest] for why the contract exists.
 */
class HistoryClassContractTest :
    FunSpec({
        test("every class the listening history renders is defined in the design sheet") {
            assertClassesDefined(historyShapes())
        }
    })

private fun historyShapes(): Map<String, @Composable () -> Unit> =
    shapes(
        shape("loading") { TestHistoryPage(FakeHistory(ListeningHistoryUiState.Loading)) },
        shape("empty") { TestHistoryPage(FakeHistory(ListeningHistoryUiState.Empty)) },
        shape("error") { TestHistoryPage(FakeHistory(ListeningHistoryUiState.Error)) },
        shape("days, brief plays open") {
            val memory = HistoryListMemory().apply { opened += "2026-12-15" }
            HistoryPage(everyRow(), bookId = null, historyActions(), memory, landsOnDay = false)
        },
        shape("one book's days") { TestHistoryPage(FakeHistory(everyRow()), bookId = "b") },
        shape("the column") { SittingColumn(detailOf(EVENING), "2026-12-15", clock, detailActions(), onHeading = {}) },
        shape("the sheet, held") { SittingSheet(heldDetail(), "2026-12-15", clock, detailActions()) },
    )

private val clock = HistoryClock(TODAY, ZONE)

private fun everyRow(): ListeningHistoryUiState.Ready {
    val gone = HistoryBook.Removed("gone")
    return readyHistory(
        [
            day("2026-12-15", [EVENING, sitting("gone", gone)], [brief("b1"), brief("b2", gone)]),
            day("2026-11-28", [sitting("november")]),
        ],
    )
}

private fun heldDetail(): HistoryDetail = detailOf(sitting("held", book = book("b-held", "Winter Signal", isHeld = true)))

private fun detailActions() = DetailActions(onPlayFrom = {}, onOpenBookHistory = {}, onClose = {})

private fun historyActions() =
    HistoryActions(
        onOpenHome = {},
        onOpenLibrary = {},
        onOpenBook = {},
        onOpenBookHistory = {},
        onRetry = {},
        onOpenSitting = {},
        onCloseSitting = {},
        onPlayFrom = {},
    )
