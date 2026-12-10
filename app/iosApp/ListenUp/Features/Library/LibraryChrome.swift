import SwiftUI
@preconcurrency import Shared

/// How a Library screen frames itself for the shell tab that hosts it.
///
/// The compact tab bar has one Library tab, so the screen switches its four sections with a
/// segmented control (HIG, Segmented controls: "consider a segmented control to switch between
/// closely related subviews"). In the iPad sidebar each section is its own entry, so the sidebar is
/// the switcher and the screen is titled by the section it shows — a second, redundant switcher
/// under a title that says only "Library" would leave people unsure which entry they chose.
struct LibraryChrome: Equatable {
    let showsSectionPicker: Bool

    init(tab: ShellTab) {
        if case .librarySection = tab {
            showsSectionPicker = false
        } else {
            showsSectionPicker = true
        }
    }

    /// The navigation title: "Library" above the picker, the section's own name in the sidebar.
    func title(section: LibraryTab) -> String {
        showsSectionPicker ? String(localized: "common.library") : section.title
    }
}

/// What the Library toolbar's Sort menu offers for each section.
enum LibrarySortOptions {
    /// The shared lists, read as keys: a Swift array of the `SortCategory` enum traps when it crosses the Swift
    /// Export bridge, so each category is rebuilt locally from its string key.
    static func categories(for section: LibraryTab) -> [SortCategory] {
        let companion = SortCategory.Companion.shared
        let keys = switch section {
        case .books: companion.booksCategoryKeys
        case .series: companion.seriesCategoryKeys
        case .authors, .narrators: companion.contributorCategoryKeys
        }
        return keys.compactMap { companion.fromKey(key: $0) }
    }

    /// "Ignore A, An, The" only means something while Books sort by Title or Series by Name — the
    /// sorts whose order (and whose section letters) the shared article setting changes.
    static func offersArticleToggle(section: LibraryTab, category: SortCategory) -> Bool {
        switch section {
        case .books: category == .title
        case .series: category == .name
        case .authors, .narrators: false
        }
    }
}

/// The Books subtitle ("248 books · 41 days of listening") and the filtered-empty copy, pure for testing.
/// With a status filter on, the subtitle names it ("6 of 347 books · In Progress"): a grid that is only part
/// of the library must say so. The sort stays in the toolbar menu, which shows it checked.
enum LibrarySubtitle {
    /// "248 books · 41 days of listening": the whole library and its length in the largest whole unit, from the one
    /// rule every platform shares (`libraryLengthOf`). Under a minute of audio, the books alone.
    static func length(count: Int, totalMs: Int64) -> String {
        let books = count == 1
            ? String(format: String(localized: "library.book_count"), count)
            : String(format: String(localized: "library.book_count_plural"), count)
        let length = ExportedKotlinPackages.com.calypsan.listenup.client.presentation.library
            .libraryLengthOf(totalMs: totalMs)
        let span: String? = switch length.sealedType() {
        case .none: nil
        case .days(let days): unit(days.value.count, one: "library.length_days_one", many: "library.length_days")
        case .hours(let hours): unit(hours.value.count, one: "library.length_hours_one", many: "library.length_hours")
        case .minutes(let minutes):
            unit(minutes.value.count, one: "library.length_minutes_one", many: "library.length_minutes")
        }
        guard let span else { return books }
        return String(format: String(localized: "library.count_line"), books, span)
    }

    private static func unit(_ count: Int64, one: String.LocalizationValue, many: String.LocalizationValue) -> String {
        count == 1 ? String(localized: one) : String(format: String(localized: many), Int(count))
    }

    /// The Books subtitle: the whole library, or under a status filter how much of it the grid shows. Nil while
    /// an empty library is still arriving: its status strip says so, and "0 books" under the title would
    /// contradict it.
    static func booksOrNil(
        filter: BookStatusFilter,
        counts: LibraryStatusCounts,
        totalMs: Int64,
        isArriving: Bool
    ) -> String? {
        guard counts.all > 0 || !isArriving else { return nil }
        guard filter != .all else { return length(count: counts.all, totalMs: totalMs) }
        let template = counts.all == 1
            ? String(localized: "library.filtered_count")
            : String(localized: "library.filtered_count_plural")
        let shown = String(format: template, counts.count(for: filter), counts.all)
        return String(format: String(localized: "library.count_line"), shown, LibraryStatusOptions.label(filter))
    }

    static func filteredEmpty(_ filter: BookStatusFilter) -> String {
        switch filter {
        case .inProgress: String(localized: "library.filtered_empty_in_progress")
        case .notStarted: String(localized: "library.filtered_empty_not_started")
        case .finished: String(localized: "library.filtered_empty_finished")
        case .all: ""
        }
    }
}

/// The Library's filter and sort menu: the toolbar's one control for the section on screen.
///
/// `Picker`s inside a `Menu` (HIG, Menus: "a menu can … let people choose one option from a set,
/// displaying a checkmark next to the current choice") — the system draws the checkmarks and the
/// selected state VoiceOver reads. The Books section leads with a "Show" group of reading-state
/// filters, each with its whole-library count (board `Library-iPhone-FilterMenu`).
struct LibrarySortMenu: View {
    let section: LibraryTab
    let sortState: SortState
    let onCategorySelected: (SortCategory) -> Void
    let onDirectionToggle: () -> Void
    let ignoreTitleArticles: Bool
    let onToggleIgnoreArticles: () -> Void
    /// The Books view's status filter; nil in the other sections, which have none.
    var statusFilter: BookStatusFilter?
    var statusCounts: LibraryStatusCounts = .zero
    var onStatusFilterSelected: (BookStatusFilter) -> Void = { _ in }

    var body: some View {
        Menu {
            if let statusFilter {
                Section(String(localized: "library.status_filters_label")) {
                    Picker(String(localized: "library.status_filters_label"), selection: statusBinding(statusFilter)) {
                        ForEach(LibraryStatusOptions.filters, id: \.self) { filter in
                            VStack {
                                Text(LibraryStatusOptions.label(filter))
                                Text("\(statusCounts.count(for: filter))")
                            }
                            .tag(filter)
                        }
                    }
                    .pickerStyle(.inline)
                }
            }
            Section(String(localized: "library.sort_by_ios")) {
                Picker(String(localized: "library.sort_by_ios"), selection: categoryBinding) {
                    ForEach(LibrarySortOptions.categories(for: section), id: \.self) { category in
                        Text(SortLabels.category(category)).tag(category)
                    }
                }
                .pickerStyle(.inline)
            }
            // Each direction named for the category ("A–Z", "Shortest"), not a bare Ascending.
            Picker(String(localized: "library.sort_order"), selection: directionBinding) {
                Label(SortLabels.direction(sortState.category, .ascending), systemImage: "arrow.up")
                    .tag(SortDirection.ascending)
                Label(SortLabels.direction(sortState.category, .descending), systemImage: "arrow.down")
                    .tag(SortDirection.descending)
            }
            if LibrarySortOptions.offersArticleToggle(section: section, category: sortState.category) {
                Toggle(String(localized: "library.ignore_articles_quoted"), isOn: articlesBinding)
            }
        } label: {
            if isFiltering {
                // The fill is the image's own: a toolbar drops a button style set on a `Menu`, and reduces a `Label`
                // to its bare symbol. Accent-tinted only while it means something (HIG, Toolbars: "Reduce the use of
                // toolbar backgrounds and tinted controls").
                Image(systemName: "line.3.horizontal.decrease")
                    .font(.body.weight(.medium))
                    .foregroundStyle(Color.luOnTint)
                    .frame(width: 44, height: 44)
                    .glassEffect(.regular.tint(.luTint).interactive(), in: .circle)
                    .accessibilityLabel(String(localized: "library.filter_and_sort"))
            } else if statusFilter != nil {
                Label(String(localized: "library.filter_and_sort"), systemImage: "line.3.horizontal.decrease")
            } else {
                Label(String(localized: "library.sort"), systemImage: "arrow.up.arrow.down")
            }
        }
        .accessibilityValue(Self.accessibilityValue(statusFilter: statusFilter, category: sortState.category))
        .haptic(.selectionTick, trigger: sortState)
    }

    /// A filter is hiding books from the grid.
    private var isFiltering: Bool { statusFilter.map { $0 != .all } ?? false }

    /// "Filter on: In Progress, Title" while a filter narrows Books, "All, Title" when none does; the sort alone
    /// elsewhere. The words carry what the tint shows.
    static func accessibilityValue(statusFilter: BookStatusFilter?, category: SortCategory) -> String {
        let sort = SortLabels.category(category)
        guard let statusFilter else { return sort }
        let status = LibraryStatusOptions.label(statusFilter)
        guard statusFilter != .all else { return "\(status), \(sort)" }
        return "\(String(format: String(localized: "library.filter_on_a11y"), status)), \(sort)"
    }

    private func statusBinding(_ current: BookStatusFilter) -> Binding<BookStatusFilter> {
        Binding(get: { current }, set: { if $0 != current { onStatusFilterSelected($0) } })
    }

    private var categoryBinding: Binding<SortCategory> {
        Binding(get: { sortState.category }, set: { onCategorySelected($0) })
    }

    private var directionBinding: Binding<SortDirection> {
        Binding(
            get: { sortState.direction },
            set: { if $0 != sortState.direction { onDirectionToggle() } }
        )
    }

    private var articlesBinding: Binding<Bool> {
        Binding(
            get: { ignoreTitleArticles },
            set: { if $0 != ignoreTitleArticles { onToggleIgnoreArticles() } }
        )
    }
}
