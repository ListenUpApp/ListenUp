import SwiftUI

/// The books of the order's series that could go in it, under the series page's headings, to choose several at once. A
/// search looks through the rest of the library too.
/// Pushed inside the editor's sheet. Chosen books go in at the end; one already in the order says where it is. A book
/// with chapters can go in part by part, the one in the order already included.
struct AddBooksToOrderView: View {
    let list: AddBooksList
    let onSearch: (String) -> Void
    let onToggle: (String) -> Void
    var onChooseWhole: (String) -> Void = { _ in }
    var onChooseParts: (String) -> Void = { _ in }
    let onAdd: () -> Void

    @State private var query = EchoedText()

    var body: some View {
        List {
            ForEach(list.groups) { group in
                Section {
                    ForEach(group.books) { rows($0) }
                } header: {
                    if let title = group.title { Text(title) }
                }
            }
            if let rest = list.restOfLibrary, rest.hasSomethingToShow {
                Section(String(localized: "series.order_add_from_rest_ios")) {
                    if !rest.support.isAvailable { OutsideBooksReasonRow(availability: rest.support) }
                    ForEach(rest.books) { rows($0) }
                }
            }
        }
        .listStyle(.insetGrouped)
        // An empty list paints itself plain, not grouped.
        .scrollContentBackground(.hidden)
        .background(Color(.systemGroupedBackground))
        .overlay {
            if list.isLoading {
                LoadingStateView()
            } else if list.hasNoMatches {
                ContentUnavailableView(
                    String(localized: "series.order_add_no_matches"), systemImage: "magnifyingglass"
                )
            }
        }
        .searchable(
            text: Binding(get: { query.text }, set: { if query.type($0) { onSearch($0) } }),
            placement: .navigationBarDrawer(displayMode: .always),
            prompt: Text(String(localized: "search.search_your_library"))
        )
        // A search comes back with the books that couldn't be added.
        .onChange(of: list.query, initial: true) { _, known in query.hear(known) }
        .navigationTitle(String(localized: "series.order_add_books_ios"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button(ReadingOrderEditorText.addButton(list.selectedCount), action: onAdd)
                    .disabled(list.selectedCount == 0)
            }
        }
    }
}

extension AddBooksToOrderView {
    @ViewBuilder
    private func rows(_ book: BookToAdd) -> some View {
        BookToAddRow(book: book) { onToggle(book.id) }
        if book.asksHowMuch {
            HowMuchRows(
                book: book,
                partsSupport: list.partsSupport,
                onWhole: { onChooseWhole(book.id) },
                onParts: { onChooseParts(book.id) }
            )
        }
    }
}

/// Why the books from outside the series aren't there: the connected server doesn't take them. A tap says more.
private struct OutsideBooksReasonRow: View {
    let availability: OptionAvailability

    var body: some View {
        ExplainedOption(.addingOutsideBooks, availability) { explain in
            Button { explain?() } label: {
                UnavailableReason(availability: availability)
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
            }
            .speaksReason(
                String(localized: "server_support.outside_books_option"), availability: availability
            )
        }
    }
}

/// How much of a chosen book goes in: all of it, or the parts that are chosen. A book in the order already is there
/// whole, so only its parts are on offer. On a server that takes no parts, choosing them says why instead.
private struct HowMuchRows: View {
    let book: BookToAdd
    let partsSupport: OptionAvailability
    let onWhole: () -> Void
    let onParts: () -> Void

    @ScaledMetric(relativeTo: .body) private var checkSize: CGFloat = 24

    private var hasChosenParts: Bool { !book.partNames.isEmpty }

    var body: some View {
        Group {
            if !book.isInOrder {
                SelectableOptionRow(
                    title: String(localized: "series.order_whole_book_ios"), isSelected: !hasChosenParts,
                    onSelect: onWhole
                )
                .accessibilityValue(book.title)
            }
            ExplainedOption(.addingPartOfBook, partsSupport) { explain in
                if let explain { unavailableParts(explain) } else { parts }
            }
        }
        // In line with the title they belong to; VoiceOver hears the title instead.
        .padding(.leading, min(checkSize, 40) + Spacing.s)
    }

    private var parts: some View {
        SelectableOptionRow(
            title: hasChosenParts
                ? ReadingOrderEditorText.parts(book.partNames.count)
                : String(localized: "series.order_choose_parts_ios"),
            subtitle: hasChosenParts ? book.partNames.joined(separator: ", ") : nil,
            isSelected: hasChosenParts,
            onSelect: onParts
        )
        .accessibilityValue(book.title)
    }

    private func unavailableParts(_ explain: @escaping () -> Void) -> some View {
        let title = String(localized: "series.order_choose_parts_ios")
        return Button(action: explain) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .foregroundStyle(Color.primary)
                    .opacity(UnavailableStyle.opacity)
                UnavailableReason(availability: partsSupport)
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .speaksReason(title, value: book.title, availability: partsSupport)
    }
}

private struct BookToAddRow: View {
    let book: BookToAdd
    let onToggle: () -> Void

    @ScaledMetric(relativeTo: .body) private var checkSize: CGFloat = 24

    var body: some View {
        Button(action: onToggle) {
            HStack(spacing: Spacing.s) {
                CircularCheckMark(isOn: book.isSelected || book.isInOrder, size: min(checkSize, 40))
                    .opacity(book.canToggle ? 1 : 0.4)
                VStack(alignment: .leading, spacing: 0) {
                    Text(book.title)
                        .foregroundStyle(book.canToggle ? Color.primary : Color.secondary)
                    if let detail = book.detail {
                        Text(detail)
                            .font(.footnote)
                            .foregroundStyle(Color.secondary)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([book.title, book.detail].compactMap(\.self).joined(separator: ", "))
        .accessibilityAddTraits(book.isSelected ? [.isButton, .isSelected] : .isButton)
        .accessibilityAction { if book.canToggle { onToggle() } }
        .disabled(!book.canToggle)
    }
}
