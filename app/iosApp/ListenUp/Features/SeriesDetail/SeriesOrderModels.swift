import Foundation
import Shared

// Native, value-typed projections of the series page's reading orders, snapshotted once in the observer's `apply`
// (iosApp rule 8): a Swift Export-bridged object never reaches a `ForEach` or a menu.

/// An order the reader can pick on a series page.
enum SeriesOrderPick: Hashable {
    /// Each sub-series in turn, then the series' own books.
    case series
    /// By release date.
    case publication
    /// The order someone made, by id.
    case userMade(String)
}

extension SeriesOrderPick {
    init(_ choice: any SeriesOrderChoiceUi) {
        switch choice.sealedType() {
        case .series: self = .series
        case .publication: self = .publication
        case .userMade(let made): self = .userMade(made.value.orderId)
        }
    }

    var kotlinChoice: any SeriesOrderChoiceUi {
        switch self {
        case .series: SeriesOrderChoiceUiSeries.shared
        case .publication: SeriesOrderChoiceUiPublication.shared
        case .userMade(let id): SeriesOrderChoiceUiUserMade(orderId: id)
        }
    }
}

/// One order as the menu and the full list word it.
struct SeriesOrderOption: Identifiable, Hashable {
    let pick: SeriesOrderPick
    let name: String
    /// "By Simon · 12 books", "6 of 12 books here"; nil for the built-in two.
    var detail: String?
    /// The reader made it, or is an admin.
    var canEdit = false

    var id: SeriesOrderPick { pick }
}

/// Orders under one heading: the built-in two, the page's own, or those of a series above it.
struct SeriesOrderGroup: Identifiable, Hashable {
    let id: String
    let title: String
    let options: [SeriesOrderOption]
    /// Made for a series above this page.
    var isFromAbove = false

    static let builtIn = SeriesOrderGroup(
        id: "built-in",
        title: String(localized: "series.order_built_in_ios"),
        options: [
            SeriesOrderOption(pick: .series, name: SeriesOrderText.name(of: .series)),
            SeriesOrderOption(pick: .publication, name: SeriesOrderText.name(of: .publication))
        ]
    )
}

extension SeriesOrderGroup {
    init(_ group: SeriesOrderGroupUi) {
        let isOwn = group.isOwn
        self.init(
            id: group.seriesId,
            title: isOwn ? group.seriesName : SeriesOrderText.from(group.seriesName),
            options: group.options.map { option in
                SeriesOrderOption(
                    pick: .userMade(option.orderId),
                    name: option.name,
                    detail: SeriesOrderText.optionDetail(
                        makerName: isOwn ? option.makerName : nil,
                        booksHere: Int(option.booksHere),
                        total: Int(option.total)
                    ),
                    canEdit: option.canEdit
                )
            },
            isFromAbove: !isOwn
        )
    }
}

/// One row of Publication order, under the year it came out.
struct DatedBook: Identifiable, Hashable {
    let book: BookRow
    let year: Int?

    var id: String { book.id }
}

/// One row of a user-made order: a book, or a part of one. Identified by its place, not its book: an order may hold a
/// book twice.
struct NumberedBook: Identifiable, Hashable {
    let id: String
    /// Its place in the whole order.
    let number: Int
    let book: BookRow
    /// The book's title, or the name of the part of it.
    let title: String
    /// "Mistborn Era 1 · Book 2", "Also in Cosmere", the series' name, or "from Winter Tales · Ch 73–89" for a part.
    let place: String
    /// `place` in words, where it has a run of chapters in it.
    let spokenPlace: String?
    let isPart: Bool
}

/// A user-made order as this page lists it.
struct NumberedOrder: Hashable {
    let name: String
    /// Who made it; nil until their profile has synced.
    var makerName: String?
    let books: [NumberedBook]
    /// How many of the order's books are on this page: one with two places, or several parts, counts once.
    let booksHere: Int
    /// How many books the whole order has for this reader.
    let total: Int
    /// The series it was made for, when that is not this page.
    var fullOrderOn: SeriesCrumbItem?
    /// The page's other books, in Series order.
    var notInOrder: [BookRow] = []
    var isNotInOrderCollapsed = true
}

/// The page's books, in the shape the chosen order lists them.
enum SeriesOrderListing: Hashable {
    /// Series order: the page's own groups, or its flat list.
    case sections
    case byPublication([DatedBook])
    case numbered(NumberedOrder)
}

/// What the page says about an order made for a series above it: how much of it is here, and the way to the rest.
struct FullOrderNote: Hashable {
    let seriesId: String
    /// "From Cosmere"
    let source: String
    /// "6 of its 12 books are in Mistborn. Numbers are their places in the full order."
    let share: String
    /// "See Full Order on Cosmere"
    let link: String
}

/// The page shows an order you don't follow on it.
struct JustLooking: Hashable {
    /// What you do follow here; nil when nobody chose.
    var followed: SeriesOrderPick?
    /// Its name, when someone made it.
    var followedName: String?

    /// "Just looking. You follow Ultimate Read Order here."
    var note: String {
        SeriesOrderText.justLooking(
            following: followed.map { SeriesOrderText.name(of: $0, userMadeName: followedName) }
        )
    }
}

/// Everything the order switcher says, and the list it produces.
struct SeriesOrderPage: Hashable {
    /// Whether the page shows the switcher at all.
    var isOffered = false
    var selected: SeriesOrderPick = .series
    /// The series above whose choice this page follows.
    var inheritedFrom: SeriesCrumbItem?
    /// The user-made orders on offer: the page's own, then each series' above it.
    var userGroups: [SeriesOrderGroup] = []
    var listing: SeriesOrderListing = .sections
    var pageName = ""
    var bookCount = 0
    /// How many of them the chosen order has, those it has only some parts of included.
    var booksInOrder = 0
    /// The series to name where a new order is offered; nil at the top of the hierarchy.
    var newOrderSeriesName: String?
    /// Set while the page shows `selected` without your following it.
    var justLooking: JustLooking?

    /// The order you follow here, which the menu ticks: the one showing, unless you are just looking.
    var followed: SeriesOrderPick {
        guard let justLooking else { return selected }
        return justLooking.followed ?? .series
    }

    /// Most user-made orders the menu lists before it hands over to the full list.
    static let menuLimit = 5

    var numbered: NumberedOrder? {
        if case .numbered(let order) = listing { order } else { nil }
    }

    /// The order showing, when the reader may change it.
    var editable: SeriesOrderOption? {
        userGroups.lazy.flatMap(\.options).first { $0.pick == selected && $0.canEdit }
    }

    /// The order showing, for the button: "Ultimate Read Order".
    var selectedName: String { SeriesOrderText.name(of: selected, userMadeName: numbered?.name) }

    /// Every order, under its heading: the built-in two first.
    var allGroups: [SeriesOrderGroup] { [.builtIn] + userGroups }

    /// True when there are more orders than the menu lists.
    var hasMoreThanMenu: Bool { userGroups.flatMap(\.options).count > Self.menuLimit }

    /// The menu's groups: the first few user-made orders, the one showing and the one you follow always among them.
    var menuGroups: [SeriesOrderGroup] {
        guard hasMoreThanMenu else { return allGroups }
        let picks = userGroups.flatMap(\.options).map(\.pick)
        let kept = Set([selected, followed]).intersection(picks)
        let listed = kept.union(picks.filter { !kept.contains($0) }.prefix(Self.menuLimit - kept.count))
        return [.builtIn] + userGroups.filtered { listed.contains($0.pick) }
    }

    /// "Following on Cosmere": whose choice the page follows. Nil when the order's own note already names that series.
    var followingOn: String? {
        guard let inheritedFrom, inheritedFrom != numbered?.fullOrderOn else { return nil }
        return SeriesOrderText.followingOn(inheritedFrom.name)
    }

    /// "By Simon · 12 of 23 books", for an order made for this page.
    var ownOrderLine: String? {
        guard let numbered, numbered.fullOrderOn == nil else { return nil }
        return SeriesOrderText.ownOrderLine(
            makerName: numbered.makerName,
            booksInOrder: booksInOrder,
            booksOnPage: bookCount,
            total: numbered.total
        )
    }

    var fullOrderNote: FullOrderNote? {
        guard let numbered, let series = numbered.fullOrderOn else { return nil }
        return FullOrderNote(
            seriesId: series.id,
            source: SeriesOrderText.from(series.name),
            share: SeriesOrderText.share(here: numbered.booksHere, total: numbered.total, pageName: pageName),
            link: SeriesOrderText.seeFullOrder(on: series.name)
        )
    }

    /// The button's VoiceOver value: "Ultimate Read Order, From Cosmere". A look says so here too, or it would pass
    /// for the order you follow.
    var accessibilityValue: String {
        let look = justLooking.map { _ in SeriesOrderText.justLooking(following: nil) }
        return [selectedName, fullOrderNote?.source, followingOn, look].compactMap(\.self).joined(separator: ", ")
    }
}

extension [SeriesOrderGroup] {
    /// The groups with only the options `isIncluded` keeps, dropping a group left with none.
    func filtered(_ isIncluded: (SeriesOrderOption) -> Bool) -> [SeriesOrderGroup] {
        compactMap { group in
            let options = group.options.filter(isIncluded)
            guard !options.isEmpty else { return nil }
            return SeriesOrderGroup(
                id: group.id, title: group.title, options: options, isFromAbove: group.isFromAbove
            )
        }
    }

    /// The orders whose name holds `query`; all of them for a blank one.
    func matching(_ query: String) -> [SeriesOrderGroup] {
        let words = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return words.isEmpty ? self : filtered { $0.name.localizedStandardContains(words) }
    }
}

// MARK: - From the shared state

extension SeriesOrderPage {
    init(_ ready: SeriesDetailUiStateReady) {
        let order = ready.order
        self.init(
            isOffered: ready.offersOrders,
            selected: SeriesOrderPick(order.selected),
            inheritedFrom: order.inheritedFrom.map(SeriesCrumbItem.init),
            userGroups: order.groups.map(SeriesOrderGroup.init),
            listing: SeriesOrderListing(order.list, makerName: order.featured?.makerName),
            pageName: ready.seriesName,
            bookCount: ready.books.count,
            booksInOrder: Int(ready.booksInOrder),
            newOrderSeriesName: ready.newOrderSeriesName,
            justLooking: order.justLooking.map { look in
                JustLooking(followed: look.followed.map { SeriesOrderPick($0) }, followedName: look.followedName)
            }
        )
    }
}

extension SeriesOrderListing {
    init(_ list: any SeriesOrderList, makerName: String?) {
        switch list.sealedType() {
        case .sections:
            self = .sections
        case .byPublication(let publication):
            self = .byPublication(publication.value.rows.map { row in
                DatedBook(book: BookRow(row.book), year: row.year.map(Int.init))
            })
        case .numbered(let numbered):
            self = .numbered(NumberedOrder(numbered.value, makerName: makerName))
        }
    }
}

extension NumberedOrder {
    init(_ list: SeriesOrderListNumbered, makerName: String?) {
        self.init(
            name: list.name,
            makerName: makerName,
            books: list.rows.map { row in
                NumberedBook(
                    id: row.entryId,
                    number: Int(row.number),
                    book: BookRow(row.book),
                    title: row.title,
                    place: SeriesOrderText.place(of: row),
                    spokenPlace: SeriesOrderText.spokenPlace(of: row),
                    isPart: row.part != nil
                )
            },
            booksHere: Int(list.booksHere),
            total: Int(list.totalBooks),
            fullOrderOn: list.fullOrderOn.map(SeriesCrumbItem.init),
            notInOrder: list.notInOrder.map { BookRow($0) },
            isNotInOrderCollapsed: list.isNotInOrderCollapsed
        )
    }
}
