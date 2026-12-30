import Foundation

/// A book, as its own page tells it.
struct BookPage: Equatable {
    enum Action: Equatable { case play, resume, listenAgain, unavailable }

    let book: BookRow
    let durationMs: Int64
    let narrators: String?
    let narratedByAi: Bool
    let series: SeriesOfBook?
    let about: String?
    let year: Int?
    let progress: Double?
    let leftMs: Int64?
    let isFinished: Bool
    let action: Action
    let chapters: [ChapterStop]

    /// What the first button does. Signed out nothing plays, whether the server answers or not.
    enum FirstStep { case play, askAgain, signIn }

    func firstStep(isSignedOut: Bool) -> FirstStep {
        if isSignedOut { .signIn } else { action == .unavailable ? .askAgain : .play }
    }

    /// "Narrated by Stephen Fry · 12 hr, 4 min · Finished", or as much of it as is true.
    var voiceAndLength: String {
        let length = DurationFormatting.abbreviated(ms: durationMs)
        let line = if narratedByAi {
            String(localized: .tvAiNarratedAndLength(length))
        } else if let narrators {
            String(localized: .tvNarratedAndLength(narrators, length))
        } else {
            length
        }
        return isFinished ? String(localized: .tvSeriesAndFinished(line)) : line
    }
}

/// The series a book is in, and the other books of it.
struct SeriesOfBook: Equatable {
    let name: String
    let number: String?
    let total: Int?
    let others: [BookRow]

    /// "Book 2 of 9 in Sherlock Holmes", or as much of it as is known.
    var place: String {
        guard let number else { return String(localized: .tvInSeriesUnnumbered(name)) }
        guard let total else { return String(localized: .tvBookAndSeries(number, name)) }
        return String(localized: .tvInSeries(number, Int32(total), name))
    }

    /// The others in order. After a finished book, those that come after it are first.
    static func others(than id: String, in books: [BookRow], isFinished: Bool) -> [BookRow] {
        let before = books.prefix { $0.id != id }
        let after = books.dropFirst(before.count + 1)
        return Array(isFinished ? after + before : before + after)
    }

    /// How many books there are, which is only worth saying when "Book 7 of 3" can't come of it.
    static func total(numbers: [String?]) -> Int? {
        guard !numbers.isEmpty else { return nil }
        let fits = numbers.allSatisfy { number in number.flatMap(Int.init).map { $0 <= numbers.count } ?? false }
        return fits ? numbers.count : nil
    }
}

/// A chapter in a book's list.
struct ChapterStop: Identifiable, Equatable {
    let id: String
    var number: Int?
    var title: String
    let startMs: Int64
    let durationMs: Int64
    var isCurrent = false
    /// What begins with it: a book, and a part of one. A part with a merged track is this chapter.
    var book: String?
    var part: BookPartHeader?

    /// The chapters as the book's page lists them everywhere: by the shared outline when the book has parts.
    static func stops(of chapters: [ChapterStop], outline: [BookOutlineRow]?) -> [ChapterStop] {
        guard let outline else {
            return chapters.enumerated().map { index, chapter in
                var stop = chapter
                stop.number = index + 1
                return stop
            }
        }
        var book: String?
        var opening: BookPartHeader?
        return outline.compactMap { row in
            var stop: ChapterStop?
            switch row {
            case .book(let title, _): book = title
            case .part(let part):
                opening = part
                stop = part.mergedIndex.map { chapters[$0] }
            case .chapter(let index, let number):
                stop = chapters[index]
                stop?.number = number
            }
            guard stop != nil else { return nil }
            stop?.book = book
            stop?.part = opening
            book = nil
            opening = nil
            return stop
        }
    }
}

/// One of their shelves, and whether the book is on it.
struct ShelfChoice: Identifiable, Equatable {
    let id: String
    let name: String
    let bookCount: Int
    var hasBook: Bool
}

/// The part of a book that picking the book plays, and what is left of it: 0 when that starts it over.
struct PickedPartValue: Equatable {
    let name: String
    let leftMs: Int64
}
