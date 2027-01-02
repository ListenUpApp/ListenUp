import Foundation

/// What takes the main controls' place.
enum PlayerSlot: Equatable {
    case transport
    case card(PlayerCardModel)
    case partEnded(PartEndedValue)
    /// A part has just ended, and what comes after it is read in a moment.
    case waiting

    /// A problem comes first. The end of a part is never the book's: that card would ask for a rating.
    init(card: PlayerCardModel?, isFinished: Bool, part: PartState) {
        if let card, case .problem = card.kind {
            self = .card(card)
        } else if isFinished, part.part != nil {
            self = if case .ended(let ended) = part { .partEnded(ended) } else { .waiting }
        } else {
            self = card.map { .card($0) } ?? .transport
        }
    }
}

/// What the player says while it plays a part of the book.
extension PlayerObserver {
    var slot: PlayerSlot { PlayerSlot(card: card, isFinished: snapshot.isFinished, part: part) }

    /// The part's own name while one plays, else the book's.
    var shownTitle: String { part.part?.name ?? bookTitle }

    /// "from Low Water and Other Stories", under a part's name.
    var partNote: String? { part.part.map { PartLine.from(part: $0.name, book: bookTitle) } }

    /// How much of the part is left to hear. Ticks about once a second. Nil at its end, as at a book's: what follows
    /// shows there, and the last tick can be a second short of it.
    var partLeftMs: Int64? { snapshot.isFinished ? nil : part.part?.leftMs(at: displayBookPositionMs) }

    /// Whether `row` plays, or is paused. Once the book or its part has ended, the chapter it stopped in no longer does.
    func isCurrent(_ row: ChapterRowModel) -> Bool { row.index == chapterIndex && !snapshot.isFinished }

    func chapterList(showsAll: Bool) -> PlayerChapterList {
        PlayerChapterList(book: chapterRows, bookDurationMs: bookDurationMs, part: part, showsAll: showsAll)
    }
}

/// The chapters a list shows: a part's own while one plays, and all of the book's when asked.
struct PlayerChapterList: Equatable {
    let rows: [ChapterRowModel]
    let summary: String
    /// What shows the rest of the book, or the part alone again. Nil where the two are the same.
    let toggleTitle: String?
    /// Said where a chapter outside the part can be chosen: that leaves the part.
    let leavingNote: String?

    init(book rows: [ChapterRowModel], bookDurationMs: Int64, part state: PartState, showsAll: Bool) {
        guard let part = state.part, let places = part.chapters(in: rows), places.count < rows.count else {
            self.rows = rows
            summary = ChapterRowModel.summary(of: rows, durationMs: bookDurationMs)
            (toggleTitle, leavingNote) = (nil, nil)
            return
        }
        self.rows = showsAll ? rows : Array(rows[places])
        summary = ChapterRowModel.summary(of: self.rows, durationMs: showsAll ? bookDurationMs : part.lengthMs)
        let title = showsAll
            ? String(localized: "part.show_its_chapters") : String(localized: "part.show_all_chapters")
        toggleTitle = title.titleStyled
        leavingNote = if showsAll, case .playing(_, let canComeBack) = state {
            String(localized: canComeBack ? .partLeaves(part.name) : .partLeavesForGood(part.name))
        } else {
            nil
        }
    }
}
