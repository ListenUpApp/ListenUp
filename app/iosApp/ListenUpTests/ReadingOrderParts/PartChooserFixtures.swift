import Shared
@testable import ListenUp

/// A made-up collection whose stories run over a few chapters each, as the shared chapter chooser states it.
enum PartChooserFixture {
    static let book = "Low Water and Other Stories"

    /// Two stories of three chapters, between a foreword and an afterword that have no number.
    static let titles = [
        "Foreword", "The Ferryman", "The Landing", "The Far Bank", "Low Water", "The Causeway", "Spring Tide",
        "Afterword"
    ]

    static func chapter(_ index: Int, isInPart: Bool = false) -> ChooserChapterUi {
        let hasNumber = index > 0 && index < titles.count - 1
        return ChooserChapterUi(
            index: Int32(index), number: hasNumber ? Int32(index) : nil, title: titles[index],
            durationMs: 46 * 60_000, isInPart: isInPart
        )
    }

    /// The chapters page with `first` to `last` chosen, by their places in the book.
    static func chapters(
        first: Int? = nil, last: Int? = nil, marker: PartEnd = PartEnd.First, query: String = "",
        shown: [Int]? = nil, purpose: PartChooserPurpose = PartChooserPurpose.Add, name: String? = nil,
        isNameTooLong: Bool = false, overlaps: [PartOverlapUi] = [], hasLostChapters: Bool = false,
        hasStories: Bool = false, isSaving: Bool = false
    ) -> PartChooserUiStateChapters {
        let run = first.map { $0...(last ?? $0) }
        let isInPart = { (index: Int) in run?.contains(index) == true }
        let suggested = first.map { titles[$0] } ?? ""
        return PartChooserUiStateChapters(
            bookId: "low", bookTitle: book, purpose: purpose, hasStories: hasStories, query: query,
            chapters: (shown ?? Array(titles.indices)).map { chapter($0, isInPart: isInPart($0)) },
            first: first.map { chapter($0, isInPart: true) },
            last: last.map { chapter($0, isInPart: true) },
            marker: marker, name: name ?? suggested, suggestedName: suggested, isNameTooLong: isNameTooLong,
            chapterCount: Int32(run?.count ?? 0), durationMs: Int64(run?.count ?? 0) * 46 * 60_000,
            overlaps: overlaps, hasLostChapters: hasLostChapters,
            canFinish: first != nil && !hasLostChapters && !isNameTooLong && !isSaving, isSaving: isSaving
        )
    }

    /// The stories page: The Ferryman, and Low Water.
    static func stories(
        chosen: Set<Int32> = [0, 1], purpose: PartChooserPurpose = PartChooserPurpose.Add, bookLeaves: Bool? = true,
        isSaving: Bool = false
    ) -> PartChooserUiStateStories {
        PartChooserUiStateStories(
            bookId: "low", bookTitle: book, purpose: purpose,
            stories: [("The Ferryman", Int32(1)), ("Low Water", Int32(4))].enumerated().map { index, story in
                ChooserStoryUi(
                    index: Int32(index), name: story.0, chapters: ShownChapters(first: story.1, last: story.1 + 2),
                    durationMs: 138 * 60_000, isChosen: chosen.contains(Int32(index))
                )
            },
            chosenCount: Int32(chosen.count), bookLeaves: bookLeaves, canFinish: !chosen.isEmpty && !isSaving,
            isSaving: isSaving
        )
    }

    /// The part "Low Water" of that book, in chapters 4 to 6.
    static func part(
        _ name: String = "Low Water", first: Int32 = 4, last: Int32 = 6, hasLostChapters: Bool = false
    ) -> OrderedPartUi {
        OrderedPartUi(
            name: name, chapters: ShownChapters(first: first, last: last), durationMs: 138 * 60_000,
            hasLostChapters: hasLostChapters
        )
    }

    /// The place of that part in an order.
    static func row(_ number: Int32, entryId: String? = nil, hasLostChapters: Bool = false) -> OrderedBookRow {
        SeriesOrderFixture.row(
            number, libraryBook("low", title: book), series: "Tidewater", entryId: entryId,
            part: part(hasLostChapters: hasLostChapters), note: EntryNoteFromBook(bookTitle: book)
        )
    }
}

/// A chooser whose every request goes to `edits`.
final class ChooserRig {
    let edits = RecordedEdits()
    private(set) var spoken: [String] = []
    private(set) lazy var chooser = PartChooserObserver(editing: edits) { [unowned self] words in
        self.spoken.append(words)
    }

    var asked: [RecordedEdits.ChooserCall] {
        edits.calls.compactMap { if case .chooser(let call) = $0 { call } else { nil } }
    }
}
