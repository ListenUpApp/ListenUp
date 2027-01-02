import Foundation
import ListenupContract
@preconcurrency import Shared

/// A part of a book, say one story of a collection, that a reading order plays as an entry of its own.
struct PartValue: Equatable {
    let name: String
    let startMs: Int64
    let endMs: Int64

    var lengthMs: Int64 { endMs - startMs }

    func leftMs(at positionMs: Int64) -> Int64 { endMs - min(max(positionMs, startMs), endMs) }

    func holds(_ placeMs: Int64) -> Bool { placeMs >= startMs && placeMs < endMs }

    /// Where its chapters stand among all of the book's.
    func chapters(in rows: [ChapterRowModel]) -> ClosedRange<Int>? {
        guard let first = rows.firstIndex(where: { holds($0.startMs) }),
              let last = rows.lastIndex(where: { holds($0.startMs) })
        else { return nil }
        return first...last
    }
}

/// What the end of a part offers to do with the book.
enum PartsBook: Equatable { case keepPlaying, markFinished, markedFinished, over }

/// What a reading order goes on with after a part.
struct AfterPart: Equatable {
    let orderName: String
    let number: Int
    let total: Int
    let book: BookRow
    /// Nil for a whole book.
    let partName: String?
    let durationMs: Int64

    var name: String { partName ?? book.title }
}

struct PartEndedValue: Equatable {
    let part: PartValue
    let next: AfterPart?
    /// The followed order that has nothing left after the part.
    let completedOrder: String?
    let book: PartsBook
    /// Whether the sleep timer was up there too.
    let isTimerUp: Bool
    /// When they heard it this time, or nil when that isn't known.
    var listened: PartListenedValue?

    /// What there is to do, the most likely first. What concerns the book stays at its place, so that taking it back
    /// needs no other button.
    var actions: [PartEndedAction] {
        let withTheBook: PartEndedAction? = switch book {
        case .keepPlaying: .keepPlaying
        case .markFinished: .markBookFinished
        case .markedFinished: .undoBookFinished
        case .over: nil
        }
        return [next == nil ? nil : .playNext, withTheBook, next == nil ? .listenAgain : nil].compactMap(\.self)
    }

    /// What else there is to know: that the order is over, that every part was heard, that the timer was up.
    /// With `bookTitle` they name the book.
    func notes(bookTitle: String? = nil) -> [String] {
        let heardEvery = bookTitle.map { String(localized: .partHeardEveryNamed($0)) }
            ?? String(localized: "part.heard_every")
        let markedFinished = bookTitle.map { String(localized: .partBookMarkedFinishedNamed($0)) }
            ?? String(localized: "part.book_marked_finished")
        return [
            next == nil ? completedOrder.map { String(localized: .partLastInOrder($0)) } : nil,
            book == .markFinished ? heardEvery : nil,
            book == .markedFinished ? markedFinished : nil,
            isTimerUp ? String(localized: "part.timer_stopped") : nil
        ].compactMap(\.self)
    }
}

/// When a listener began a part, and when they heard the last of it.
struct PartListenedValue: Equatable {
    let startedAt: Date
    let finishedAt: Date
}

/// Something to do at the end of a part.
enum PartEndedAction: Equatable {
    case playNext, keepPlaying, markBookFinished, undoBookFinished, listenAgain

    var title: String {
        switch self {
        case .playNext: String(localized: "part.play_next").titleStyled
        case .keepPlaying: String(localized: "part.keep_playing").titleStyled
        case .markBookFinished: String(localized: "part.mark_book_finished").titleStyled
        case .undoBookFinished: String(localized: "part.undo").titleStyled
        case .listenAgain: PlayerCardModel.Action.listenAgain.title
        }
    }
}

struct PartLeftValue: Equatable {
    let name: String
    let chapterNumber: Int?
}

/// What is different while a part of the loaded book plays.
enum PartState: Equatable {
    case wholeBook
    case playing(PartValue, canComeBack: Bool)
    case ended(PartEndedValue)
    /// The book plays from a chapter that a part was left for.
    case left(PartLeftValue)

    var part: PartValue? {
        switch self {
        case .playing(let part, _): part
        case .ended(let ended): ended.part
        case .wholeBook, .left: nil
        }
    }

    var left: PartLeftValue? { if case .left(let left) = self { left } else { nil } }
}

// MARK: - From the shared types

extension PartState {
    /// With the book that it is about.
    static func read(_ state: any PlayingPartUiState) -> (state: PartState, bookId: String?) {
        switch state.sealedType() {
        case .wholeBook: (.wholeBook, nil)
        case .playing(let playing):
            (.playing(PartValue(playing.value.part), canComeBack: playing.value.canComeBack),
             playing.value.part.bookId.value)
        case .ended(let ended): (.ended(PartEndedValue(ended.value.ending)), ended.value.part.bookId.value)
        case .left(let left):
            (.left(PartLeftValue(
                name: left.value.left.name, chapterNumber: left.value.left.chapterNumber.map(Int.init)
            )),
             left.value.left.bookId.value)
        }
    }
}

private extension PartValue {
    init(_ part: PlayingPart) { self.init(name: part.name, startMs: part.startMs, endMs: part.endMs) }
}

private extension PartEndedValue {
    init(_ ended: PartEnded) {
        self.init(
            part: PartValue(ended.part), next: ended.next.map { AfterPart($0) }, completedOrder: ended.completedOrder,
            book: PartsBook(ended.book), isTimerUp: ended.isTimerUp,
            listened: ended.listened.map { PartListenedValue($0) }
        )
    }
}

private extension PartListenedValue {
    init(_ listened: PartListened) {
        self.init(
            startedAt: Date(timeIntervalSince1970: TimeInterval(listened.startedAtMs) / 1000),
            finishedAt: Date(timeIntervalSince1970: TimeInterval(listened.finishedAtMs) / 1000)
        )
    }
}

private extension PartsBook {
    init(_ book: PartEndedBook) {
        self = switch book {
        case .KeepPlaying: .keepPlaying
        case .MarkFinished: .markFinished
        case .MarkedFinished: .markedFinished
        case .Over: .over
        }
    }
}

private extension AfterPart {
    init(_ next: PartEndedNext) {
        self.init(
            orderName: next.orderName, number: Int(next.number), total: Int(next.total),
            book: BookRow(
                id: next.bookId, title: next.bookTitle, authorNames: "", hasDocuments: false,
                coverPath: next.coverPath, coverHash: next.coverHash
            ),
            partName: next.partName, durationMs: next.durationMs
        )
    }
}
