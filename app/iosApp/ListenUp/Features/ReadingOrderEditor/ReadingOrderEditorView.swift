import SwiftUI

/// The sheet that makes and edits one reading order: its name, its books in sequence, and deleting it.
///
/// Every change saves as it is made, offline included, so there is Done and no Cancel. Presented by the window's shell
/// (``ShellSheet``), so it outlives a fold or a resize.
struct ReadingOrderEditorView: View {
    let orderId: String

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        WithObserver(id: orderId) { deps in
            ReadingOrderEditorObserver(viewModel: deps.createReadingOrderEditorViewModel(orderId: orderId))
        } content: { observer in
            ReadingOrderEditorContent(observer: observer)
                .onChange(of: observer.didFinish) { _, finished in
                    if finished { dismiss() }
                }
                .onDisappear { observer.leave() }
        }
    }
}

struct ReadingOrderEditorContent: View {
    let observer: ReadingOrderEditorObserver

    var body: some View {
        NavigationStack {
            Group {
                if observer.isLoading {
                    LoadingStateView()
                } else {
                    ReadingOrderEditorList(observer: observer)
                }
            }
            .navigationTitle(String(localized: "series.order_edit_title_ios"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if observer.canUndo {
                    ToolbarItem(placement: .topBarLeading) {
                        Button(String(localized: "match.undo"), systemImage: "arrow.uturn.backward") {
                            observer.undoRemoval()
                        }
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(localized: "common.done")) { observer.finish() }
                }
            }
            .navigationDestination(
                isPresented: Binding(
                    get: { observer.isAddingBooks },
                    set: { if !$0 { observer.closeAddBooks() } }
                )
            ) {
                AddBooksToOrderView(
                    list: observer.booksToAdd,
                    seriesName: observer.seriesName,
                    onSearch: observer.searchBooks,
                    onToggle: observer.toggleBook,
                    onAdd: observer.addSelectedBooks
                )
            }
        }
    }
}

private struct ReadingOrderEditorList: View {
    let observer: ReadingOrderEditorObserver

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .body) private var badgeSize: CGFloat = 22
    @FocusState private var isNameFocused: Bool
    @AccessibilityFocusState private var focus: ReadingOrderFocus?

    var body: some View {
        List {
            if !observer.isOnline {
                Section { ReadingOrderOfflineNote() }
            }
            nameSection
            Section {
                LabeledContent(String(localized: "series.order_series_label"), value: observer.seriesName)
            } footer: {
                Text(ReadingOrderEditorText.seriesNote(
                    seriesName: observer.seriesName, hasSubSeries: observer.hasSubSeries
                ))
            }
            booksSection
            deleteSection
        }
        .listStyle(.insetGrouped)
        .environment(\.editMode, .constant(.active))
        .disabled(observer.isDeleting)
        .animation(reduceMotion ? nil : .default, value: observer.rows)
        .animation(reduceMotion ? nil : .default, value: observer.isOnline)
        .scrollDismissesKeyboard(.interactively)
    }

    private var nameSection: some View {
        Section(String(localized: "series.order_name_label")) {
            AppTextField(
                placeholder: String(localized: "series.order_name_label"),
                text: Binding(get: { observer.name.text }, set: { observer.typeName($0) }),
                entry: .words,
                error: observer.nameError,
                submitLabel: .done,
                onSubmit: { observer.commitName() }
            )
            .focused($isNameFocused)
            .onChange(of: isNameFocused) { _, isFocused in
                if !isFocused { observer.commitName() }
            }
        }
    }

    private var booksSection: some View {
        Section(ReadingOrderEditorText.booksHeading(observer.rows.count)) {
            Button { observer.openAddBooks() } label: {
                HStack(spacing: Spacing.m) {
                    // The system's own insert badge, above its delete badges, which stop growing at about this size.
                    Image(systemName: "plus.circle.fill")
                        .resizable()
                        .foregroundStyle(.white, Color(.systemGreen))
                        .frame(width: min(badgeSize, 40), height: min(badgeSize, 40))
                        .opacity(observer.isDeleting ? 0.4 : 1)
                    Text(String(localized: "series.order_add_books_button_ios"))
                        .foregroundStyle(observer.isDeleting ? Color.secondary : Color.luTint)
                }
            }
            .accessibilityFocused($focus, equals: .addBooks)
            ForEach(observer.rows) { row in
                ReadingOrderEditorRow(row: row)
                    .accessibilityActions { actions(for: row) }
                    .accessibilityFocused($focus, equals: .row(row.id))
                    // `disabled` leaves the list's own handles and buttons working.
                    .moveDisabled(observer.isDeleting)
                    .deleteDisabled(observer.isDeleting)
            }
            .onDelete { offsets in
                for index in offsets { remove(observer.rows[index]) }
            }
            .onMove { observer.move(fromOffsets: $0, toOffset: $1) }
        }
    }

    private var deleteSection: some View {
        Section {
            if observer.isDeleting {
                HStack(spacing: Spacing.xs) {
                    ProgressView()
                    Text(String(localized: "series.order_deleting")).foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .accessibilityElement(children: .combine)
            } else {
                Button(role: .destructive) { observer.openDelete() } label: {
                    HStack(spacing: Spacing.xs) {
                        if observer.isCountingFollowers { ProgressView().accessibilityHidden(true) }
                        Text(String(localized: "series.order_delete_ios")).multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                }
                    .confirmationDialog(
                        observer.deletion.map { _ in ReadingOrderEditorText.deleteTitle(observer.name.text) } ?? "",
                        isPresented: Binding(
                            get: { observer.isConfirmingDelete },
                            set: { if !$0 { observer.dismissDelete() } }
                        ),
                        titleVisibility: .hidden
                    ) {
                        Button(String(localized: "series.order_delete_ios"), role: .destructive) {
                            observer.confirmDelete()
                        }
                        Button(String(localized: "common.cancel"), role: .cancel) {}
                    } message: {
                        Text(observer.deletion?.message ?? "")
                    }
            }
        }
    }

    /// What VoiceOver can do with a row. A move that would go nowhere is not offered.
    @ViewBuilder
    private func actions(for row: ReadingOrderRow) -> some View {
        if !observer.isDeleting {
            if row.id != observer.rows.first?.id {
                Button(String(localized: "series.order_move_up_ios")) {
                    observer.moveUp(row.id)
                    focus = .row(row.id)
                }
            }
            if row.id != observer.rows.last?.id {
                Button(String(localized: "series.order_move_down_ios")) {
                    observer.moveDown(row.id)
                    focus = .row(row.id)
                }
            }
            Button(String(localized: "series.order_remove_book_ios")) { remove(row) }
        }
    }

    private func remove(_ row: ReadingOrderRow) {
        let next = observer.rows.focusAfterRemoving(row.id)
        observer.remove(row.id)
        focus = next
    }
}

/// One place of the order: its number, the title, and where the book sits among the series. The list's edit mode adds
/// the remove button and the handle.
private struct ReadingOrderEditorRow: View {
    let row: ReadingOrderRow

    @Environment(\.dynamicTypeSize) private var typeSize
    @ScaledMetric(relativeTo: .body) private var numberWidth: CGFloat = 22

    var body: some View {
        // Edit mode takes a button and a handle from the row, so at accessibility sizes the number sits above.
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.xxs))
            : AnyLayout(HStackLayout(spacing: Spacing.s))
        layout {
            Text(String(row.number))
                .fontWeight(.bold)
                .monospacedDigit()
                .foregroundStyle(Color.luTintInk)
                .frame(minWidth: typeSize.isAccessibilitySize ? nil : numberWidth)
            VStack(alignment: .leading, spacing: 0) {
                Text(row.title)
                Text(SeriesOrderText.rowDetail(row.place, status: nil))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            SeriesOrderText.rowLabel(number: row.number, title: row.title, place: row.place, status: nil)
        )
    }
}

/// "You're Offline": the order still saves, here, and the others see it later.
private struct ReadingOrderOfflineNote: View {
    var body: some View {
        HStack(alignment: .top, spacing: Spacing.s) {
            IconTile(systemImage: "wifi.slash", tint: Color(.systemGray), size: 32, style: .solid)
            VStack(alignment: .leading, spacing: 0) {
                Text(String(localized: "series.order_offline_title_ios")).font(.headline)
                Text(String(localized: "series.order_offline_body_ios"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
