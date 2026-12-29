import Foundation

/// One row in the CarPlay "Chapters" list (the now-playing template's Up Next screen).
///
/// A native value type, same rule as `CarPlayRow`: the list is rebuilt per render, and rows must
/// never hand bridged Kotlin objects to the template layer.
struct CarPlayChapterRow: Equatable, Identifiable {
    /// Chapter index — what selecting the row hands to `PlayerObserver.selectChapter(index:)`.
    let index: Int
    let title: String
    /// Marks the chapter currently playing, rendered as the row's playing indicator.
    let isCurrent: Bool

    var id: Int { index }
}

/// A run of chapters in the car's list, under the name of what they are in.
struct CarPlayChapterSection: Equatable {
    let title: String?
    var rows: [CarPlayChapterRow]
}

/// Builds the chapter rows for the current book.
enum CarPlayChapterRows {
    /// The player's own rows, an untitled chapter named by its number as the phone player does ("Chapter 1"), so the
    /// car never shows a blank row. A chapter shown as its part's heading elsewhere is a row here, by its name.
    static func chapters(_ rows: [ChapterRowModel], currentIndex: Int) -> [CarPlayChapterRow] {
        rows.map { row in
            CarPlayChapterRow(index: row.index, title: title(of: row), isCurrent: row.index == currentIndex)
        }
    }

    /// The same rows under the book and part they are in: a section for each, headed "The War of the Worlds · Part One".
    /// A book without either is one section with no heading, and so is one with more of them than the car has room for.
    static func sections(
        _ rows: [ChapterRowModel], currentIndex: Int, maximumCount: Int = .max
    ) -> [CarPlayChapterSection] {
        var sections: [CarPlayChapterSection] = []
        var book: String?
        for (model, row) in zip(rows, chapters(rows, currentIndex: currentIndex)) {
            if let title = model.book { book = title }
            if sections.isEmpty || model.book != nil || model.part != nil {
                let names = [book, model.part?.title].compactMap { $0 }
                sections.append(
                    CarPlayChapterSection(title: names.isEmpty ? nil : names.joined(separator: " · "), rows: [])
                )
            }
            sections[sections.count - 1].rows.append(row)
        }
        guard sections.count > maximumCount else { return sections }
        return [CarPlayChapterSection(title: nil, rows: sections.flatMap(\.rows))]
    }

    private static func title(of row: ChapterRowModel) -> String {
        guard row.title.isEmpty, let number = row.number else { return row.title }
        return String(format: String(localized: "player.chapter_number"), number)
    }
}

/// One of the car's custom now-playing buttons: its glyph, the name VoiceOver speaks for it, and what it does. The
/// template's image buttons have no title, so the label rides on the image (HIG, CarPlay; VoiceOver — every control needs
/// a label).
///
/// They move by the shared rule every surface uses (§3.3, `ChapterNavigation` through `PlayerObserver`): previous
/// restarts the chapter after 3 s and chapter 1 restarts, so it is enabled in every chaptered book and disabled only in a
/// chapterless one; next is disabled at the last chapter.
struct CarPlayChapterButton: Equatable {
    /// Which way a chapter button moves.
    enum Action: Equatable {
        case previous
        case next
    }

    let symbolName: String
    let accessibilityLabel: String
    let action: Action

    static let previous = CarPlayChapterButton(
        symbolName: "backward.end",
        accessibilityLabel: String(localized: "player.previous_chapter"),
        action: .previous
    )
    static let next = CarPlayChapterButton(
        symbolName: "forward.end",
        accessibilityLabel: String(localized: "player.next_chapter"),
        action: .next
    )

    /// In the order the template shows them.
    static let all: [CarPlayChapterButton] = [.previous, .next]

    /// Whether the button can do anything: previous wherever the book has chapters (it can restart one), next only
    /// before the last.
    func isEnabled(hasPreviousChapter: Bool, hasNextChapter: Bool) -> Bool {
        switch action {
        case .previous: hasPreviousChapter
        case .next: hasNextChapter
        }
    }
}

/// Which chapter moves the car can make: the only facts the custom now-playing buttons depend on.
struct CarPlayNowPlayingButtons: Equatable, Sendable {
    let hasPreviousChapter: Bool
    let hasNextChapter: Bool
}

/// Hands the buttons to the template only when they differ from the ones already there. Rebuilding and re-pushing an
/// identical set makes a head unit drop knob and touchpad focus, so a re-observation that changes nothing must stay
/// silent.
final class CarPlayButtonsPresenter {
    private let push: (CarPlayNowPlayingButtons) -> Void
    private var lastPushed: CarPlayNowPlayingButtons?

    init(push: @escaping (CarPlayNowPlayingButtons) -> Void) {
        self.push = push
    }

    func show(_ buttons: CarPlayNowPlayingButtons) {
        guard buttons != lastPushed else { return }
        lastPushed = buttons
        push(buttons)
    }

    /// Forgets what is on the template, which is being reset: the next connection must push afresh.
    func reset() {
        lastPushed = nil
    }
}
