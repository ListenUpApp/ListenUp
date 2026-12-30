import SwiftUI

/// The books of the order's series that could go in it, under the series page's headings, to choose several at once.
/// Pushed inside the editor's sheet. Chosen books go in at the end; one already in the order says where it is. A book
/// with chapters can go in part by part, the one in the order already included.
struct AddBooksToOrderView: View {
    let list: AddBooksList
    let seriesName: String
    let onSearch: (String) -> Void
    let onToggle: (String) -> Void
    var onChooseWhole: (String) -> Void = { _ in }
    var onChooseParts: (String) -> Void = { _ in }
    let onAdd: () -> Void

    @State private var query = ""

    var body: some View {
        List {
            ForEach(list.groups) { group in
                Section {
                    ForEach(group.books) { book in
                        BookToAddRow(book: book) { onToggle(book.id) }
                        if book.asksHowMuch, list.partsSupport.isAvailable {
                            HowMuchRows(
                                book: book,
                                onWhole: { onChooseWhole(book.id) },
                                onParts: { onChooseParts(book.id) }
                            )
                        }
                    }
                } header: {
                    if let title = group.title { Text(title) }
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
            text: $query,
            placement: .navigationBarDrawer(displayMode: .always),
            prompt: Text(ReadingOrderEditorText.search(seriesName))
        )
        .onChange(of: query) { _, words in onSearch(words) }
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

/// How much of a chosen book goes in: all of it, or the parts that are chosen. A book in the order already is there
/// whole, so only its parts are on offer.
private struct HowMuchRows: View {
    let book: BookToAdd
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
            }
            SelectableOptionRow(
                title: hasChosenParts
                    ? ReadingOrderEditorText.parts(book.partNames.count)
                    : String(localized: "series.order_choose_parts_ios"),
                subtitle: hasChosenParts ? book.partNames.joined(separator: ", ") : nil,
                isSelected: hasChosenParts,
                onSelect: onParts
            )
        }
        // In line with the title they belong to; VoiceOver hears the title instead.
        .padding(.leading, min(checkSize, 40) + Spacing.s)
        .accessibilityValue(book.title)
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
