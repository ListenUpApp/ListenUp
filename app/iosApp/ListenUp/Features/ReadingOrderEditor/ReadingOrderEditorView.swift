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

    @Environment(\.scenePhase) private var scenePhase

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
                            observer.undo()
                        }
                        .accessibilityLabel(observer.undoLabel ?? "")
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
                    onSearch: observer.searchBooks,
                    onToggle: observer.toggleBook,
                    onChooseWhole: observer.chooseWholeBook,
                    onChooseParts: observer.partChooser.openForBook,
                    onAdd: observer.addSelectedBooks
                )
                .partChooser(observer.partChooser, isHere: observer.isAddingBooks)
            }
            .partChooser(observer.partChooser, isHere: !observer.isAddingBooks)
        }
        // The chooser's Cancel asks before chosen chapters are lost; swiping the sheet down can't ask, so it waits.
        .interactiveDismissDisabled(observer.partChooser.hasChanges)
        // The app may not come back from the background, so a name half typed is saved on the way out.
        .onChange(of: scenePhase) { _, phase in
            if phase != .active { observer.commitName() }
        }
    }
}

private struct ReadingOrderEditorList: View {
    let observer: ReadingOrderEditorObserver

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .body) private var badgeSize: CGFloat = 22
    @FocusState private var isNameFocused: Bool
    @AccessibilityFocusState private var focus: ReadingOrderFocus?
    @State private var isExplainingEditing = false

    private static let deleteButton = "delete"

    var body: some View {
        ScrollViewReader { proxy in
            list.onChange(of: observer.reveal) { _, reveal in
                if let reveal { Task { await show(reveal.place, in: proxy) } }
            }
            // VoiceOver, or books arriving, may have moved the list all the same. A question whose button is out of
            // sight has nowhere to open, and would turn up when the button did.
            .onChange(of: observer.isConfirmingDelete) { _, isAsking in
                if isAsking { proxy.scrollTo(Self.deleteButton) }
            }
        }
    }

    /// Brings `place` into view, then takes the keyboard or VoiceOver there. A row out of sight isn't there to focus
    /// until the list has scrolled to it.
    private func show(_ place: ReadingOrderReveal.Place, in proxy: ScrollViewProxy) async {
        withAnimation(reduceMotion ? nil : .default) { proxy.scrollTo(place, anchor: .center) }
        for _ in 0..<20 {
            switch place {
            case .name:
                isNameFocused = true
                if isNameFocused { return }
            case .row(let id):
                focus = .row(id)
                return
            }
            try? await Task.sleep(for: .milliseconds(50))
        }
    }

    private var list: some View {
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
        .background(ListDragReader(observer: observer).accessibilityHidden(true))
        // The question opens from the delete button, so the button stays put while the count is on its way.
        .scrollDisabled(observer.isCountingFollowers)
        .serverSupportSheet(
            .readingOrderEditing, observer.booksEditing, isPresented: $isExplainingEditing
        )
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
            .id(ReadingOrderReveal.Place.name)
            .focused($isNameFocused)
            .onChange(of: isNameFocused) { _, isFocused in
                if !isFocused { observer.commitName() }
            }
        }
    }

    private var booksSection: some View {
        Section(ReadingOrderEditorText.booksHeading(observer.rows.count)) {
            ExplainedOption(.readingOrderEditing, observer.booksEditing) { explain in
                if let explain {
                    unavailableAddBooks(explain)
                } else {
                    Button { observer.openAddBooks() } label: {
                        HStack(spacing: Spacing.m) {
                            insertBadge.opacity(observer.canAddBooks ? 1 : UnavailableStyle.opacity)
                            Text(String(localized: "series.order_add_books_button_ios"))
                                .foregroundStyle(observer.canAddBooks ? Color.luTint : Color.secondary)
                        }
                    }
                    .disabled(!observer.canAddBooks)
                }
            }
            .accessibilityFocused($focus, equals: .addBooks)
            ForEach(observer.rows) { row in
                ReadingOrderEditorRow(row: row, onOpen: row.isPart && observer.canEditParts ? { choosePart(row) } : nil)
                    .id(ReadingOrderReveal.Place.row(row.id))
                    .contextMenu {
                        Group { edits(of: row) }.disabled(!observer.booksEditing.isAvailable)
                        whyNoEdits
                    }
                    // VoiceOver lists what a row can do, so it hears the reason instead of moves that do nothing.
                    .accessibilityActions {
                        if observer.booksEditing.isAvailable { edits(of: row) } else { whyNoEdits }
                    }
                    .accessibilityFocused($focus, equals: .row(row.id))
                    // `disabled` leaves the list's own handles and buttons working.
                    .moveDisabled(!observer.canEditBooks)
                    .deleteDisabled(!observer.canEditBooks)
            }
            .onDelete { offsets in
                // Resolved first: the first removal may shorten the list the others count in.
                observer.rows.rows(at: offsets).forEach(remove)
            }
            .onMove { observer.move(fromOffsets: $0, toOffset: $1) }
        }
    }

    /// The system's own insert badge, above its delete badges, which stop growing at about this size.
    private var insertBadge: some View {
        Image(systemName: "plus.circle.fill")
            .resizable()
            .foregroundStyle(.white, Color(.systemGreen))
            .frame(width: min(badgeSize, 40), height: min(badgeSize, 40))
    }

    private func unavailableAddBooks(_ explain: @escaping () -> Void) -> some View {
        let title = String(localized: "series.order_add_books_button_ios")
        return Button(action: explain) {
            HStack(spacing: Spacing.m) {
                insertBadge.opacity(UnavailableStyle.opacity)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).foregroundStyle(Color.primary)
                    UnavailableReason(availability: observer.booksEditing)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .speaksReason(title, availability: observer.booksEditing)
    }

    /// Why the edits of a row are grayed; nothing while they work.
    private var whyNoEdits: some View {
        UnavailableReasonMenuItem(availability: observer.booksEditing) { isExplainingEditing = true }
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
                .id(Self.deleteButton)
                .accessibilityValue(
                    observer.isCountingFollowers ? String(localized: "common.accessibility_loading") : ""
                )
                .confirmationDialog(
                    ReadingOrderEditorText.deleteTitle(observer.orderName),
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

    /// What can be done with a row besides dragging it: its press-and-hold menu, and VoiceOver's actions. A move that
    /// would go nowhere is left out.
    @ViewBuilder
    private func edits(of row: ReadingOrderRow) -> some View {
        if !observer.isDeleting {
            let canMoveUp = row.id != observer.rows.first?.id
            let canMoveDown = row.id != observer.rows.last?.id
            if canMoveUp {
                move(row, String(localized: "series.order_move_up_ios"), "arrow.up", by: observer.moveUp)
            }
            if canMoveDown {
                move(row, String(localized: "series.order_move_down_ios"), "arrow.down", by: observer.moveDown)
            }
            if canMoveUp {
                move(row, String(localized: "series.order_move_to_top_ios"), "arrow.up.to.line", by: observer.moveToTop)
            }
            if canMoveDown {
                move(
                    row, String(localized: "series.order_move_to_bottom_ios"), "arrow.down.to.line",
                    by: observer.moveToBottom
                )
            }
            if observer.canEditParts {
                if row.isPart {
                    Button(String(localized: "series.order_edit_part_ios"), systemImage: "pencil") { choosePart(row) }
                } else if row.offersPart {
                    Button(String(localized: "series.order_add_part_of_ios"), systemImage: "text.badge.plus") {
                        choosePart(row)
                    }
                }
            }
            Button(String(localized: "series.order_remove_book_ios"), systemImage: "trash", role: .destructive) {
                remove(row)
            }
        }
    }

    private func move(
        _ row: ReadingOrderRow, _ title: String, _ systemImage: String, by change: @escaping (String) -> Void
    ) -> some View {
        Button(title, systemImage: systemImage) {
            change(row.id)
            focus = .row(row.id)
        }
    }

    private func choosePart(_ row: ReadingOrderRow) { observer.partChooser.openForRow(row.id) }

    private func remove(_ row: ReadingOrderRow) {
        let next = observer.rows.focusAfterRemoving(row.id)
        observer.remove(row.id)
        focus = next
    }
}

/// One place of the order: its number, the title, and where the book sits among the series. A part of a book opens its
/// name and chapters. The list's edit mode adds the remove button and the handle.
private struct ReadingOrderEditorRow: View {
    let row: ReadingOrderRow
    let onOpen: (() -> Void)?

    @Environment(\.dynamicTypeSize) private var typeSize
    @ScaledMetric(relativeTo: .body) private var numberWidth: CGFloat = 22

    var body: some View {
        if let onOpen {
            Button(action: onOpen) {
                HStack(spacing: Spacing.s) {
                    content.frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.forward")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Color.luLabel3)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(label)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { onOpen() }
        } else {
            content
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(label)
        }
    }

    /// Only a reader who can choose the chapters again is told that they changed.
    private var saysChaptersChanged: Bool { row.hasLostChapters && onOpen != nil }

    private var label: String {
        let place = SeriesOrderText.rowLabel(
            number: row.number, title: row.title, place: row.spokenPlace ?? row.place, status: nil
        )
        return saysChaptersChanged ? "\(place). \(ReadingOrderEditorText.chaptersChanged)" : place
    }

    private var content: some View {
        // Edit mode takes a button and a handle from the row, so at accessibility sizes the number sits above.
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.xxs))
            : AnyLayout(HStackLayout(spacing: Spacing.s))
        return layout {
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
                if saysChaptersChanged {
                    Text(ReadingOrderEditorText.chaptersChanged)
                        .font(.footnote)
                        .foregroundStyle(Color.luTintInk)
                }
            }
        }
    }
}

/// Lets the observer ask whether a row is being dragged: a `List` doesn't say, but the collection view it is made of
/// does.
private struct ListDragReader: UIViewRepresentable {
    let observer: ReadingOrderEditorObserver

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isUserInteractionEnabled = false
        observer.isDragging = { [weak view] in view?.window.map(Self.hasActiveDrag) ?? false }
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {}

    private static func hasActiveDrag(in view: UIView) -> Bool {
        (view as? UICollectionView)?.hasActiveDrag == true || view.subviews.contains(where: hasActiveDrag)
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
