import KotlinStdlib
import ListenupContract
import Shared
@testable import ListenUp

/// The series page's reading orders over a small Cosmere, as the shared ViewModel states them.
enum SeriesOrderFixture {
    static let ultimate = "Ultimate Read Order"
    static let ultimatePick = SeriesOrderPick.userMade("ultimate")
    static let cosmere = SeriesCrumb(id: "cosmere", name: "Cosmere")
    static let mistborn = SeriesCrumb(id: "mistborn", name: "Mistborn")

    static let elantris = libraryBook("el", title: "Elantris")
    static let finalEmpire = libraryBook("fe", title: "The Final Empire")
    static let heroOfAges = libraryBook("hoa", title: "The Hero of Ages")
    static let warbreaker = libraryBook("wb", title: "Warbreaker")
    static let books = [elantris, finalEmpire, heroOfAges, warbreaker]

    static func option(
        _ id: String, _ name: String, maker: String? = "Simon", booksHere: Int32 = 12, total: Int32 = 12,
        isSelected: Bool = false, canEdit: Bool = false
    ) -> SeriesOrderOptionUi {
        SeriesOrderOptionUi(
            orderId: id, name: name, makerName: maker, booksHere: booksHere, total: total, isSelected: isSelected,
            canEdit: canEdit
        )
    }

    static func group(_ series: SeriesCrumb, isOwn: Bool, _ options: [SeriesOrderOptionUi]) -> SeriesOrderGroupUi {
        SeriesOrderGroupUi(seriesId: series.id, seriesName: series.name, isOwn: isOwn, options: options)
    }

    static func row(
        _ number: Int32, _ book: BookListItem, series: String = "Mistborn Era 1", isAlsoIn: Bool = false,
        sequence: String? = nil, entryId: String? = nil, part: OrderedPartUi? = nil, note: (any EntryNote)? = nil
    ) -> OrderedBookRow {
        OrderedBookRow(
            entryId: entryId ?? "entry-\(number)",
            number: number,
            book: book,
            place: BookPlaceUi(seriesName: series, isAlsoIn: isAlsoIn, sequence: sequence),
            part: part,
            note: note
        )
    }

    static let ultimateRows = [
        row(1, elantris, series: "Elantris"),
        row(2, finalEmpire, sequence: "1"),
        row(3, heroOfAges, sequence: "3")
    ]

    static func numbered(
        rows: [OrderedBookRow] = ultimateRows, total: Int32 = 3, fullOrderOn: SeriesCrumb? = nil,
        notInOrder: [BookListItem] = [warbreaker], isCollapsed: Bool = true
    ) -> SeriesOrderListNumbered {
        SeriesOrderListNumbered(
            name: ultimate, rows: rows, total: total, fullOrderOn: fullOrderOn, notInOrder: notInOrder,
            isNotInOrderCollapsed: isCollapsed, totalBooks: total
        )
    }

    /// Cosmere in the Ultimate Read Order, made for it by Simon.
    static func following(
        _ list: SeriesOrderListNumbered = numbered(), canEdit: Bool = false
    ) -> SeriesOrderUi {
        SeriesOrderUi(
            selected: SeriesOrderChoiceUiUserMade(orderId: "ultimate"),
            inheritedFrom: nil,
            groups: [group(cosmere, isOwn: true, [
                option("in-world", "In-world chronology", maker: "Jess", booksHere: 18, total: 18),
                option("ultimate", ultimate, isSelected: true, canEdit: canEdit)
            ])],
            list: list,
            justLooking: nil
        )
    }

    /// Cosmere opened on the Ultimate Read Order, by a reader who follows `followed` there.
    static func looking(
        following followed: (any SeriesOrderChoiceUi)? = SeriesOrderChoiceUiUserMade(orderId: "in-world"),
        name: String? = "In-world chronology"
    ) -> SeriesOrderUi {
        let order = following()
        return SeriesOrderUi(
            selected: order.selected, inheritedFrom: nil, groups: order.groups, list: order.list,
            justLooking: JustLookingUi(followed: followed, followedName: name, followedInheritedFrom: nil)
        )
    }

    /// A sub-series' page showing Cosmere's order, because `inheritedFrom` follows it.
    static func inherited(
        from inheritedFrom: SeriesCrumb? = cosmere,
        rows: [OrderedBookRow] = [row(2, finalEmpire, sequence: "1"), row(4, heroOfAges, sequence: "3")],
        total: Int32 = 12,
        notInOrder: [BookListItem] = []
    ) -> SeriesOrderUi {
        let here = Int32(rows.count)
        return SeriesOrderUi(
            selected: SeriesOrderChoiceUiUserMade(orderId: "ultimate"),
            inheritedFrom: inheritedFrom,
            groups: [group(cosmere, isOwn: false, [
                option("ultimate", ultimate, booksHere: here, total: total, isSelected: true)
            ])],
            list: numbered(rows: rows, total: total, fullOrderOn: cosmere, notInOrder: notInOrder),
            justLooking: nil
        )
    }

    static func publication() -> SeriesOrderUi {
        SeriesOrderUi(
            selected: SeriesOrderChoiceUiPublication.shared,
            inheritedFrom: nil,
            groups: [],
            list: SeriesOrderListByPublication(rows: [
                DatedBookRow(book: elantris, year: 2005),
                DatedBookRow(book: warbreaker, year: nil)
            ]),
            justLooking: nil
        )
    }

    /// A ten-hour book, `percent` of the way through.
    static func progress(percent: Int64) -> BookProgressInProgress {
        let book: Int64 = 36_000_000
        guard let progress = BookProgress.Companion.shared.of(
            positionMs: book * percent / 100, durationMs: book, finishedFlag: false
        ) as? BookProgressInProgress else { preconditionFailure("\(percent)% is not in progress") }
        return progress
    }

    static func ready(
        name: String = "Cosmere", books: [BookListItem] = books, order: SeriesOrderUi = .builtIn(),
        childSeries: [ChildSeriesUi] = [], bookSections: [SeriesBookSection] = [], resume: SeriesResumeUi? = nil,
        progress: [BookId: BookProgressInProgress] = [:], finished: Set<BookId> = [],
        entryProgress: [String: any EntryProgressUi] = [:],
        canMakeOrders: Bool = false, makingOrders: any FeatureAvailability = FeatureAvailabilityAvailable.shared,
        newOrder: NewOrderUi? = nil, nudge: NewBooksNudgeUi? = nil,
        ancestors: [SeriesCrumb] = []
    ) -> SeriesDetailUiStateReady {
        SeriesDetailUiStateReady(
            seriesId: "page", seriesName: name, seriesDescription: nil, seriesAuthors: [], seriesNarrator: nil,
            coverPath: nil, featuredBookId: nil,
            totalDuration: ExportedKotlinPackages.kotlin.time.Duration.Companion.shared.ZERO,
            books: books, bookProgress: progress, finishedBookIds: finished,
            resumeTarget: resume.map { BookId(value: $0.bookId) },
            ancestors: ancestors, childSeries: childSeries, bookSections: bookSections, resumeBook: resume,
            entryProgress: entryProgress, order: order,
            canMakeOrders: canMakeOrders, makingOrders: makingOrders, newOrder: newOrder, nudge: nudge,
            canEditMetadata: false, isOnline: true
        )
    }

    /// Continue at `heroOfAges`, at place `number` of the order showing.
    static func resume(at number: Int32?) -> SeriesResumeUi {
        SeriesResumeUi(
            bookId: "hoa", title: "The Hero of Ages", seriesName: "Mistborn Era 1", sequence: "3", hasStarted: true,
            order: number.map { ResumeOrderUi(name: ultimate, number: $0, total: 12) }, part: nil
        )
    }

    /// The ViewModel's word that a pick of `choice` was saved.
    static func followed(_ choice: any SeriesOrderChoiceUi, orderName: String?) -> any SeriesDetailEvent {
        SeriesDetailEventOrderFollowed(
            choice: choice, orderName: orderName, seriesId: "cosmere", seriesName: "Cosmere", undo: OrderUndoToken()
        )
    }

    /// An observer showing `state`, over a ViewModel with no series open.
    static func observer(
        _ state: SeriesDetailUiStateReady, partStarter: PartStarterObserver? = nil,
        announce: @escaping @MainActor (String) -> Void = { _ in }
    ) -> SeriesDetailObserver {
        let observer = SeriesDetailObserver(
            viewModel: Dependencies.shared.createSeriesDetailViewModel(),
            playerObserver: .detached(PlayerUiStateNothingLoaded.shared),
            partStarter: partStarter,
            announce: announce
        )
        observer.apply(state)
        return observer
    }
}

extension SeriesOrderUi {
    /// A page nobody has made an order for, in Series order.
    static func builtIn(inheritedFrom: SeriesCrumb? = nil) -> SeriesOrderUi {
        SeriesOrderUi(
            selected: SeriesOrderChoiceUiSeries.shared, inheritedFrom: inheritedFrom, groups: [],
            list: SeriesOrderListSections.shared, justLooking: nil
        )
    }
}
