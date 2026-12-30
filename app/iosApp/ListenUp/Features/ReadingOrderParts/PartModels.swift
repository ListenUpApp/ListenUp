import Foundation
import Shared

/// How far the listener is with one place of a reading order: a book, or a part of one.
enum EntryProgress: Equatable {
    case inProgress(ListeningProgress)
    case finished

    init(_ progress: any EntryProgressUi) {
        switch progress.sealedType() {
        case .finished:
            self = .finished
        case .inProgress(let type):
            let value = type.value
            self = .inProgress(ListeningProgress(
                fraction: value.fraction, percent: Int(value.percent), remainingMs: value.remainingMs
            ))
        }
    }

    var listening: ListeningProgress? {
        if case .inProgress(let progress) = self { progress } else { nil }
    }
}

/// What the button that plays a part says.
enum PartOffer: Equatable {
    case play
    case `continue`
    case listenAgain
    /// It is finished, was started again and left partway.
    case continueOrStartOver

    init(_ offer: PartPlayOffer) {
        self = switch offer {
        case .Play: .play
        case .Continue: .continue
        case .ListenAgain: .listenAgain
        case .ContinueOrStartOver: .continueOrStartOver
        }
    }
}

/// What the sheet of a part shows.
struct PartDetails: Equatable {
    let bookId: String
    let bookTitle: String
    let name: String
    /// "from Winter Tales · Ch 74–94"
    let place: String
    /// The same in words, where it has a run of chapters in it.
    let spokenPlace: String?
    /// "Not started · 5 hr, 3 min", "39% · 3 hr, 50 min left", "Finished · 23 Dec" or "Finished with Winter Tales".
    let status: String
    /// How full the bar is; nil for no bar.
    let fraction: Float?
    let offer: PartOffer
    let isFinished: Bool
    /// Whether there is a row to mark it. A finished book is marked on its own page.
    let offersMark: Bool
    /// Whether the connected server takes the mark.
    let marking: OptionAvailability
}

extension PartDetails {
    init(_ ready: PartSheetUiStateReady) {
        let progress = ready.progress.map { EntryProgress($0) }
        self.init(
            bookId: ready.bookId,
            bookTitle: ready.bookTitle,
            name: ready.name,
            place: SeriesOrderText.place(note: ready.note, chapters: ready.chapters),
            spokenPlace: SeriesOrderText.spokenPlace(note: ready.note, chapters: ready.chapters),
            status: PartText.status(
                progress, durationMs: ready.durationMs, finishedAtMs: ready.finishedAtMs,
                finishedWith: ready.isFinishedWithBook ? ready.bookTitle : nil
            ),
            fraction: progress?.listening?.fraction,
            offer: PartOffer(ready.play),
            isFinished: ready.isFinished,
            offersMark: ready.offersMark,
            marking: OptionAvailability(ready.marking)
        )
    }
}
