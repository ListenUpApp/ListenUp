import SwiftUI

/// The heading over the series page's books, with the order they are listed in beside it. Where the two can't share a
/// line — a long name, large text — the order takes the next one, full width. Underneath, what the button can't say:
/// whose choice the page follows, or who made the order and how much of the page it covers.
struct SeriesBooksHeader: View {
    let title: String
    let count: Int
    let order: SeriesOrderPage
    /// Set where the list can be reversed.
    var isReversed: Binding<Bool>?
    let actions: SeriesOrderActions

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            if order.isOffered {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: Spacing.xs) {
                        SeriesSectionTitle(title: title, total: count).fixedSize()
                        Spacer(minLength: Spacing.xs)
                        menu(fillsWidth: false).fixedSize()
                        reverseButton
                    }
                    VStack(alignment: .leading, spacing: Spacing.xs) {
                        titleLine
                        menu(fillsWidth: true)
                    }
                }
                ForEach([order.followingOn, order.ownOrderLine].compactMap(\.self), id: \.self) { line in
                    Text(line)
                        .font(.footnote)
                        // The colour, not the style: a list header already dims its text once.
                        .foregroundStyle(Color.secondary)
                }
                if let look = order.justLooking {
                    JustLookingNote(look: look, orderName: order.selectedName) { actions.choose(order.selected) }
                }
            } else {
                titleLine
            }
        }
        .textCase(nil)
    }

    private var titleLine: some View {
        HStack {
            SeriesSectionTitle(title: title, total: count)
            Spacer()
            reverseButton
        }
    }

    private func menu(fillsWidth: Bool) -> some View {
        SeriesOrderMenu(order: order, fillsWidth: fillsWidth, actions: actions)
    }

    @ViewBuilder private var reverseButton: some View {
        if let isReversed {
            let isUp = isReversed.wrappedValue
            Button { isReversed.wrappedValue.toggle() } label: {
                Image(systemName: isUp ? "arrow.up" : "arrow.down")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.luTint)
                    .minimumTapTarget(visualSize: 20)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(
                String(localized: isUp ? "series.sort_ascending_a11y" : "series.sort_descending_a11y")
            )
        }
    }
}

/// "Just looking. You follow Ultimate Read Order here.", with Follow, which takes the next line when large text leaves
/// it no room.
private struct JustLookingNote: View {
    let look: JustLooking
    let orderName: String
    let onFollow: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0))
            : AnyLayout(HStackLayout(spacing: Spacing.s))
        layout {
            Text(look.note)
                .font(.footnote)
                .foregroundStyle(Color.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(action: onFollow) {
                Text(String(localized: "series.order_follow"))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.luTintInk)
                    .frame(minWidth: TapTarget.minimum, minHeight: TapTarget.minimum)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(SeriesOrderText.follow(orderName))
        }
    }
}

/// An order made for a series above this page: whose it is, how much of it is here, and the way to the whole of it.
struct FullOrderNoteRows: View {
    let note: FullOrderNote

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xxs) {
            Text(note.source)
                .font(.subheadline.weight(.semibold))
            Text(note.share)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
        NavigationLink(value: SeriesDestination(id: note.seriesId)) {
            Text(note.link).foregroundStyle(Color.luTint)
        }
    }
}

/// "2 new books in Cosmere aren't in this order", for the reader who made it, and the way to add them.
struct NewBooksNoteRows: View {
    let note: NewBooksNote
    let onAdd: () -> Void

    var body: some View {
        Text(note.text).font(.subheadline)
        Button(note.action, action: onAdd)
            .foregroundStyle(Color.luTint)
    }
}

/// "Not in This Order", over the page's books that the order leaves out.
struct NotInOrderHeader: View {
    let numbered: NumberedOrder
    let onToggle: () -> Void

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Spacing.xs) {
            Text(String(localized: "series.order_not_in_ios"))
                .font(.title3.bold())
                .foregroundStyle(.primary)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: Spacing.xs)
            Text(SeriesHierarchyText.books(numbered.notInOrder.count))
                .font(.subheadline)
                .foregroundStyle(.secondary)
            SeriesFoldButton(isCollapsed: numbered.isNotInOrderCollapsed, onToggle: onToggle)
        }
        .textCase(nil)
    }
}

/// One place of a user-made order: its number in the whole order, the cover, the title and where the book sits among
/// the series, or the name of a part of a book and where that is from. A book outside the order has no number. One
/// VoiceOver element: "4, The Hero of Ages, Mistborn Era 1 · Book 3, 42%, Up next".
struct SeriesOrderedBookRow: View {
    let book: BookRow
    /// The name of the part of `book`, where the row is one.
    var partName: String?
    let number: Int?
    let place: String
    /// `place` for VoiceOver, where it says it otherwise.
    var spokenPlace: String?
    let progress: ListeningProgress?
    let isFinished: Bool
    /// The place Continue resumes.
    let isNext: Bool

    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.restrictedBooks) private var restrictedBooks
    @ScaledMetric(relativeTo: .headline) private var numberWidth: CGFloat = 28

    private var title: String { partName ?? book.title }

    private var status: String? {
        SeriesOrderText.status(percent: progress?.percent, isFinished: isFinished, isNext: isNext)
    }

    var body: some View {
        // At accessibility sizes the number and cover sit above the text, so the title is never squeezed.
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.s))
            : AnyLayout(HStackLayout(alignment: .center, spacing: Spacing.s))
        layout {
            HStack(spacing: Spacing.s) {
                if let number {
                    Text(String(number))
                        .font(.headline)
                        .monospacedDigit()
                        .foregroundStyle(isFinished ? Color.secondary : Color.luTintInk)
                        .frame(minWidth: numberWidth)
                }
                SeriesBookCover(book: book, isFinished: isFinished)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(.primary)
                Text(SeriesOrderText.rowDetail(place, status: status))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                if let progress, !isFinished {
                    ProgressBar(progress: progress.fraction)
                        .frame(maxWidth: 150)
                        .frame(height: 4)
                        .padding(.top, Spacing.xxs)
                }
            }
        }
        .padding(.vertical, Spacing.xxs)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            SeriesOrderText.rowLabel(
                number: number,
                title: RestrictedMarker.label(title, isRestricted: restrictedBooks?.isRestricted(book.id) == true),
                place: spokenPlace ?? place,
                status: SeriesOrderText.spokenStatus(
                    percent: progress?.percent, isFinished: isFinished, isNext: isNext
                )
            )
        )
    }
}
