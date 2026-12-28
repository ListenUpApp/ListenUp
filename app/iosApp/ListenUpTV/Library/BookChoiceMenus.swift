import SwiftUI
@preconcurrency import Shared

/// Which books are shown: all, or only those they have or haven't got to.
struct ShowMenu: View {
    let choice: BookChoice
    let show: (BookStatusFilter) -> Void

    var body: some View {
        Menu {
            Section(String(localized: "library.status_filters_label")) {
                Picker(
                    String(localized: "library.status_filters_label"),
                    selection: Binding { choice.filter } set: { show($0) }
                ) {
                    ForEach(LibraryStatusOptions.filters, id: \.self) { filter in
                        Text(LibraryStatusOptions.label(filter)).tag(filter)
                    }
                }
                .pickerStyle(.inline)
                .labelsHidden()
            }
        } label: {
            Label(LibraryStatusOptions.label(choice.filter), systemImage: "line.3.horizontal.decrease")
        }
        .accessibilityLabel(String(localized: "library.status_filters_label"))
        .accessibilityValue(LibraryStatusOptions.label(choice.filter))
    }
}

/// What the books are sorted by. Choosing the one that is ticked turns the order round.
struct SortMenu: View {
    let choice: BookChoice
    let sort: (SortCategory) -> Void

    var body: some View {
        Menu {
            Section(String(localized: "library.sort_by_ios")) {
                ForEach(BookChoice.categories, id: \.self) { category in
                    // A picker says nothing when the ticked row is chosen again.
                    Toggle(isOn: Binding { category == choice.category } set: { _ in sort(category) }) {
                        Text(SortLabels.category(category))
                        if category == choice.category { Text(SortLabels.direction(category, choice.direction)) }
                    }
                }
            }
        } label: {
            Label(SortLabels.category(choice.category), systemImage: "arrow.up.arrow.down")
        }
        .accessibilityLabel(String(localized: "library.sort_by_ios"))
        .accessibilityValue(
            "\(SortLabels.category(choice.category)), \(SortLabels.direction(choice.category, choice.direction))"
        )
    }
}

extension BookChoice {
    /// The orders for books, read as keys: a Swift array of the shared enum traps when it crosses from Kotlin.
    static var categories: [SortCategory] {
        let companion = SortCategory.Companion.shared
        return companion.booksCategoryKeys.compactMap { companion.fromKey(key: $0) }
    }

    /// Why there is no book like the ones they asked to see.
    var whyNothing: String? {
        switch filter {
        case .all: nil
        case .inProgress: String(localized: "tv.none_in_progress")
        case .notStarted: String(localized: "tv.none_not_started")
        case .finished: String(localized: "tv.none_finished")
        }
    }
}
