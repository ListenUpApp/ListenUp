import Foundation
import Shared

/// Every sentence the series page's reading orders speak. Pure, so each is unit-tested.
enum SeriesOrderText {
    /// Between the facts of one line: "By Simon · 12 books".
    private static let separator = " · "

    /// "Series Order", "Publication Order", or the name its maker gave it.
    static func name(of pick: SeriesOrderPick, userMadeName: String? = nil) -> String {
        switch pick {
        case .series: String(localized: "series.order_series_ios")
        case .publication: String(localized: "series.order_publication_ios")
        case .userMade: userMadeName ?? ""
        }
    }

    // MARK: - The menu

    /// "From Cosmere"
    static func from(_ seriesName: String) -> String { String(localized: .seriesOrderFrom(seriesName)) }

    /// "By Simon · 12 books", or "6 of 12 books here" for one that reaches beyond this page.
    static func optionDetail(makerName: String?, booksHere: Int, total: Int) -> String {
        let count = booksHere == total
            ? SeriesHierarchyText.books(total)
            : String(format: String(localized: "series.order_books_here_ios"), Int32(booksHere), Int32(total))
        return joined(makerName.map(by), count)
    }

    /// "New Reading Order…", or "New Reading Order for Mistborn…" on a sub-series.
    static func makeNew(for seriesName: String?) -> String {
        guard let seriesName else { return String(localized: "series.order_new_menu_ios") }
        return String(localized: .seriesOrderNewForMenuIos(seriesName))
    }

    /// "Edit “Ultimate Read Order”…"
    static func edit(_ orderName: String) -> String { String(localized: .seriesOrderEditIos(orderName)) }

    /// "Search 11 orders"
    static func search(_ count: Int) -> String {
        String(format: String(localized: "series.order_search"), Int32(count))
    }

    /// "Choosing an order here changes Mistborn, not the series above it."
    static func scopeNote(_ seriesName: String) -> String { String(localized: .seriesOrderScopeNote(seriesName)) }

    // MARK: - Just looking

    /// "Just looking. You follow Ultimate Read Order here.", or only "Just looking." where nobody chose an order.
    static func justLooking(following orderName: String?) -> String {
        guard let orderName else { return String(localized: "series.order_just_looking") }
        return String(localized: .seriesOrderJustLookingFollowing(orderName))
    }

    /// "Follow In-world chronology", for VoiceOver; the button says "Follow".
    static func follow(_ orderName: String) -> String { String(localized: .seriesOrderFollowA11Y(orderName)) }

    // MARK: - Where the order comes from

    /// "Made for Cosmere"
    static func madeFor(_ seriesName: String) -> String { String(localized: .seriesOrderMadeFor(seriesName)) }

    /// "Following on Cosmere"
    static func followingOn(_ seriesName: String) -> String { String(localized: .seriesOrderFollowingOn(seriesName)) }

    /// "By Simon · 12 of 23 books", "By Simon · 12 books" when it holds them all, or that it holds none yet. An order
    /// of only books from outside the series says how many of its `total` those are.
    static func ownOrderLine(makerName: String?, booksInOrder: Int, booksOnPage: Int, total: Int) -> String {
        let coverage = switch booksInOrder {
        case 0 where total == 0: String(localized: "series.order_empty")
        case 0: SeriesHierarchyText.books(total)
        case booksOnPage: SeriesHierarchyText.books(booksInOrder)
        default:
            String(format: String(localized: "series.order_books_on_page"), Int32(booksInOrder), Int32(booksOnPage))
        }
        return joined(makerName.map(by), coverage)
    }

    /// How much of an order made for a series above is on this page.
    static func share(here: Int, total: Int, pageName: String) -> String {
        if total == 0 { return String(localized: "series.order_empty") }
        if here == total { return String(localized: .seriesOrderAllInHere(pageName)) }
        if here == 1 {
            return String(format: String(localized: "series.order_in_here_one"), Int32(total), pageName)
        }
        return String(format: String(localized: "series.order_in_here"), Int32(here), Int32(total), pageName)
    }

    /// "See Full Order on Cosmere"
    static func seeFullOrder(on seriesName: String) -> String {
        String(localized: .seriesOrderSeeFullIos(seriesName))
    }

    // MARK: - Rows

    /// "2006", or "No date".
    static func year(_ year: Int?) -> String { year.map(String.init) ?? String(localized: "series.order_undated") }

    /// "Mistborn Era 1 · Book 2", "Also in Cosmere", or the series' name alone.
    static func place(seriesName: String, isAlsoIn: Bool, sequence: String?) -> String {
        if let sequence { return SeriesHierarchyText.continueWhere(seriesName: seriesName, sequence: sequence) }
        return isAlsoIn ? SeriesHierarchyText.alsoIn(seriesName) : seriesName
    }

    /// Where a row of an order comes from: its place among the series, "from Winter Tales · Ch 73–89" for a part of a
    /// book, or another series' name for a book from there.
    static func place(of row: OrderedBookRow) -> String {
        joined(source(of: row), row.part?.chapters.map { String(localized: .partChaptersShort($0.label)) })
    }

    /// `place(of:)` in words, "from Winter Tales, chapters 73 to 89"; nil where it reads well as it is.
    static func spokenPlace(of row: OrderedBookRow) -> String? {
        guard let chapters = row.part?.chapters else { return nil }
        return spoken(chapters, from: source(of: row))
    }

    /// `place(of:)` for a part shown on its own.
    static func place(note: any EntryNote, chapters: ShownChapters?) -> String {
        joined(source(note), chapters.map { String(localized: .partChaptersShort($0.label)) })
    }

    static func spokenPlace(note: any EntryNote, chapters: ShownChapters?) -> String? {
        chapters.map { spoken($0, from: source(note)) }
    }

    private static func spoken(_ chapters: ShownChapters, from: String) -> String {
        let (first, last) = (chapters.first, chapters.last)
        return first == last
            ? String(format: String(localized: "part.chapter_a11y"), from, first)
            : String(format: String(localized: "part.chapters_a11y"), from, first, last)
    }

    private static func source(of row: OrderedBookRow) -> String {
        guard let note = row.note else {
            return place(
                seriesName: row.place.seriesName, isAlsoIn: row.place.isAlsoIn, sequence: row.place.sequence
            )
        }
        return source(note)
    }

    private static func source(_ note: any EntryNote) -> String {
        switch note.sealedType() {
        case .fromBook(let from): return String(localized: .partFrom(from.value.bookTitle))
        case .partOfTheBook: return String(localized: "part.of_the_book")
        case .otherSeries(let other):
            return place(
                seriesName: other.value.seriesName, isAlsoIn: false, sequence: other.value.sequenceLabel
            )
        case .outsideThisSeries: return String(localized: "series.order_outside")
        }
    }

    /// "Finished", "42%", "Up next", or nil for a book not begun.
    static func status(percent: Int?, isFinished: Bool, isNext: Bool) -> String? {
        if isFinished { return String(localized: "series.book_finished") }
        if let percent { return String(format: String(localized: "common.percent"), Int32(percent)) }
        return isNext ? String(localized: "series.order_up_next") : nil
    }

    /// `status` as VoiceOver hears it: "42%, Up next". Once the next book is begun, only its row's colour says so.
    static func spokenStatus(percent: Int?, isFinished: Bool, isNext: Bool) -> String? {
        let shown = status(percent: percent, isFinished: isFinished, isNext: isNext)
        guard let shown, percent != nil, isNext, !isFinished else { return shown }
        return "\(shown), \(String(localized: "series.order_up_next"))"
    }

    /// The line under a row's title: "Mistborn Era 1 · Book 3 · 42%".
    static func rowDetail(_ place: String, status: String?) -> String {
        // Breaks only after a dot, so no line starts with one and "Book 3" or "Ch 73–89" is never split.
        let parts = place.components(separatedBy: separator) + [status].compactMap(\.self)
        return ([parts[0]] + parts.dropFirst().map(HistoryText.unbroken))
            .joined(separator: "\u{00A0}· ")
    }

    /// A row as one VoiceOver element: "4, The Hero of Ages, Mistborn Era 1 · Book 3, 42%".
    static func rowLabel(number: Int?, title: String, place: String, status: String?) -> String {
        [number.map(String.init), title, place, status].compactMap(\.self).joined(separator: ", ")
    }

    // MARK: - The announcement

    /// What VoiceOver hears when a pick takes effect: "Following Ultimate Read Order".
    static func following(_ orderName: String) -> String {
        String(localized: .seriesOrderFollowedA11Y(orderName))
    }

    private static func by(_ makerName: String) -> String { String(localized: .seriesOrderBy(makerName)) }

    private static func joined(_ parts: String?...) -> String {
        parts.compactMap(\.self).joined(separator: separator)
    }
}
