import Foundation
import Shared

/// A part's heading, as a native value. Mirrors the shared `ChapterOutlineRow.PartHeader`. When the part's opening
/// chapter goes by the part's name, that chapter has no row: the heading is a button that plays it.
struct BookPartHeader: Equatable {
    let title: String
    /// The chapter carrying the marker: this part's identity.
    let chapterId: String
    let chapterCount: Int
    let durationMs: Int64
    /// Where the chapter this heading stands for sits in the whole chapter list; nil when it stands for none.
    var mergedIndex: Int?

    /// "13 chapters · 5 hr, 16 min", the quiet line under the title; the length alone in a part that is only its
    /// merged track.
    var summary: String {
        let length = DurationFormatting.abbreviated(ms: durationMs)
        guard chapterCount > 0 else { return length }
        return String(format: String(localized: "book.detail_part_summary"), count, length)
    }

    /// "Part IV: Landfall, 13 chapters, 5 hours, 16 minutes": what VoiceOver reads for the heading, the length spelled
    /// out because "hr" and "min" are abbreviations for the eye, not words for the ear. A heading that plays says so:
    /// "Play from Part IV: Landfall, …".
    var spokenName: String {
        let length = Duration.milliseconds(max(0, durationMs))
            .formatted(.units(allowed: [.hours, .minutes], width: .wide))
        let name = mergedIndex == nil
            ? title
            : String(format: String(localized: "book.detail_part_play_a11y"), title)
        return [name, chapterCount > 0 ? count : nil, length].compactMap { $0 }.joined(separator: ", ")
    }

    private var count: String {
        chapterCount == 1
            ? String(localized: "book.detail_chapter_count_one")
            : String(format: String(localized: "book.detail_chapter_count"), chapterCount)
    }
}

/// One line of the shared outline, flattened once at the observer so the view never sees Kotlin.
enum BookOutlineRow: Equatable, Identifiable {
    case book(title: String, chapterId: String)
    case part(BookPartHeader)
    /// `index` is the chapter's place in the whole chapter list, which indexes it; `number` is the one a reader sees,
    /// which starts again at each book of an omnibus and so never indexes anything.
    case chapter(index: Int, number: Int)

    var id: String {
        switch self {
        case .book(_, let chapterId): "book-\(chapterId)"
        case .part(let part): "part-\(part.chapterId)"
        case .chapter(let index, _): "chapter-\(index)"
        }
    }
}

/// A chapter in a section: where it sits in the whole list, and the number it shows.
struct BookOutlineChapter: Equatable {
    let index: Int
    let number: Int
}

/// One card of the chapter list: the heading of the book that opens here, if one does, the part's divider if it has
/// one, and its chapters. A run of chapters before a book's first part is a card with no divider.
struct BookOutlineSection: Equatable, Identifiable {
    /// The first row the section was built from, so it keeps one identity as the window moves.
    let id: String
    var book: String?
    var part: BookPartHeader?
    var chapters: [BookOutlineChapter] = []
}

/// A marked book's chapters. The grouping is the shared outline's: this carries it, and splits it into the sections
/// the list draws, one inset card per part.
struct BookGroupedChapters: Equatable {
    let rows: [BookOutlineRow]
    let previewRows: [BookOutlineRow]

    /// How many chapters the book is said to have: those with a row of their own.
    var chapterCount: Int {
        rows.count { row in
            if case .chapter = row { true } else { false }
        }
    }

    /// Whether the collapsed list leaves anything out.
    var hasMore: Bool { previewRows.count < rows.count }

    /// Where the chapters the collapsed list shows sit in the whole list, the ones shown as a heading among them.
    var previewIndexes: [Int] {
        previewRows.compactMap { row in
            switch row {
            case .book: nil
            case .part(let part): part.mergedIndex
            case .chapter(let index, _): index
            }
        }
    }

    init(rows: [BookOutlineRow], previewRows: [BookOutlineRow]) {
        self.rows = rows
        self.previewRows = previewRows
    }

    init(_ grouped: GroupedChapters) {
        self.init(rows: grouped.rows.map(Self.row), previewRows: grouped.previewRows.map(Self.row))
    }

    /// `rows` as cards: a new one at every book and part, a book's heading riding on the card of the part that opens
    /// it. A part that is only its merged track is a heading with no chapters.
    static func sections(_ rows: [BookOutlineRow]) -> [BookOutlineSection] {
        rows.reduce(into: []) { sections, row in
            switch row {
            case .book(let title, _):
                sections.append(BookOutlineSection(id: row.id, book: title))
            case .part(let part):
                if let last = sections.last, last.part == nil, last.chapters.isEmpty {
                    sections[sections.count - 1].part = part
                } else {
                    sections.append(BookOutlineSection(id: row.id, part: part))
                }
            case .chapter(let index, let number):
                if sections.isEmpty { sections.append(BookOutlineSection(id: row.id)) }
                sections[sections.count - 1].chapters.append(BookOutlineChapter(index: index, number: number))
            }
        }
    }

    private static func row(_ row: ChapterOutlineRow) -> BookOutlineRow {
        switch row.sealedType() {
        case .bookHeader(let type):
            .book(title: type.value.title, chapterId: type.value.chapterId)
        case .partHeader(let type):
            .part(BookPartHeader(type.value))
        case .chapterRow(let type):
            .chapter(index: Int(type.value.index), number: Int(type.value.number))
        }
    }
}

extension BookPartHeader {
    init(_ header: ChapterOutlineRowPartHeader) {
        self.init(
            title: header.title, chapterId: header.chapterId, chapterCount: Int(header.chapterCount),
            durationMs: header.durationMs, mergedIndex: header.mergedTrack.map { Int($0.index) }
        )
    }
}
