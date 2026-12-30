import KotlinStdlib
import ListenupContract
import Shared
import Testing
@testable import ListenUp

/// Book Detail's reading orders, from the shared state to what the hero draws.
@Suite("Book Detail reading orders")
struct BookDetailOrdersTests {
    @Test func theObserverTakesTheLinesAndTheOtherOrders() {
        let observer = BookDetailObserver(
            viewModel: Dependencies.shared.createBookDetailViewModel(),
            playerObserver: .detached(PlayerUiStateNothingLoaded.shared),
            downloadService: Dependencies.shared.downloadService
        )
        let line = BookOrderLine(
            orderId: "ultimate", orderName: "Ultimate Read Order", number: 2, total: 12, seriesId: "cosmere", parts: []
        )
        let other = ElsewhereFixture.otherRow("in-world", "In-world chronology", maker: "Jess", number: 9, total: 18)
        observer.apply(ready(orderLines: [line], otherOrders: [other]))
        #expect(observer.orderLines == [ElsewhereFixture.lines[0]])
        #expect(observer.otherOrders == [ElsewhereFixture.others[0]])

        observer.apply(ready(orderLines: [], otherOrders: []))
        #expect(observer.orderLines.isEmpty && observer.otherOrders.isEmpty)
    }

    /// Swift Export carries no default arguments, so every field is spelled out.
    private func ready(orderLines: [BookOrderLine], otherOrders: [BookOrderRow]) -> BookDetailUiStateReady {
        BookDetailUiStateReady(
            book: BookDetail(
                id: BookId(value: "fe"), libraryId: LibraryId(value: "lib"), folderId: FolderId(value: "folder"),
                title: "The Final Empire", sortTitle: nil, subtitle: nil, authors: [], narrators: [], duration: 0,
                coverPath: nil, coverHash: nil, addedAt: Timestamp(epochMillis: 0),
                updatedAt: Timestamp(epochMillis: 0), description: nil, series: [], publishYear: nil,
                releaseDate: nil, publisher: nil, language: nil, isbn: nil, asin: nil, abridged: false,
                narratedByAi: false, narratorsEditedByHand: false,
                allContributors: [], genres: [], tags: [], hasScanWarning: false, moods: [], audioFiles: [],
                normalizationGainDb: nil
            ),
            isAdmin: false, canEditMetadata: false, isComplete: false, startedAtMs: nil,
            startDayAvailability: FeatureAvailabilityAvailable.shared,
            finishDayAvailability: FeatureAvailabilityAvailable.shared, isMarkingComplete: false,
            isDiscardingProgress: false, isRestarting: false, subtitle: nil, seriesPaths: [],
            orderLines: orderLines, otherOrders: otherOrders, descriptionText: "", narrators: "", year: nil,
            addedAt: nil, hasScanWarning: false, chapters: [], progress: nil, progressPercent: nil,
            timeRemainingFormatted: nil, genres: [], tags: [], allTags: [], moods: [], isLoadingTags: false,
            showShelfPicker: false, isAddingToShelf: false, shelfError: nil, showCollectionPicker: false,
            isAddingToCollection: false, collectionError: nil, isDeletingBook: false, deleteError: nil,
            isHeld: false, isReleasingFromInbox: false, visibility: nil, isRestoringToAllBooks: false,
            downloadStatus: BookDownloadStatusNotDownloaded(bookId: "fe"), isPlaybackAvailable: true, canPlay: true,
            canDownload: false, showServerWarning: false, isWaitingForWifi: false,
            readingStage: ReadingStageNotStarted.shared, sectionOrder: [], primaryAction: PrimaryActionPlay.shared,
            currentChapter: nil, chapterPreview: [], groupedChapters: nil, timeRemainingMs: nil, finishedSpan: nil,
            downloadSizeBytes: 0, showScanWarning: false
        )
    }
}
