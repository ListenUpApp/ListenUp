import SwiftUI
import Shared

/// Admin inbox — freshly-scanned books awaiting triage before release into the library.
///
/// Layout is width-responsive (iosApp rule 12): compact width = a system inset-grouped `List`
/// (scan issues, then the held books — each a lazily built row); regular width (iPad, wide Split
/// View) = an adaptive multi-column grid of book cards.
/// A row opens its book's triage page (spec §8), pushed onto this stack. Select (the toolbar) enters
/// selection, where a row toggles instead; select-all and release then appear (`InboxMode`).
/// Release confirmation is a native alert. Transient errors surface as an alert.
/// A release confirms itself: the books leave the inbox, with a success haptic and the count
/// spoken to VoiceOver. A partial release speaks both counts — the only place it is reported — and
/// keeps the books that stayed held selected; a release in which nothing left reaches the error bus.
///
/// SSE updates flow through the shared VM into the observer — no extra wiring here.
struct AdminInboxView: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var showingReleaseConfirm = false
    /// Bumped once per landed release, to fire the release haptic.
    @State private var releases = 0
    /// The haptic the next landed release plays — a warning when some books stayed held.
    @State private var releaseHaptic: Haptic = .commit
    /// A partial release's confirmation, shown as an alert until acknowledged.
    @State private var partialReleaseNotice: String?
    /// The inbox book currently being edited in the BookEdit sheet (metadata + admin collections),
    /// so an admin can review and assign collections before releasing. `nil` when no sheet is open.
    @Environment(\.presentShellSheet) private var presentShellSheet
    @Environment(\.isShellSheetPresented) private var isShellSheetPresented
    /// The inbox book Match details is open for. `nil` when it is closed.
    @State private var matchTarget: BookMatchTarget?
    /// Select is on: rows toggle instead of opening (`InboxMode`).
    @State private var isSelectRequested = false
    /// The held book whose triage page is pushed onto this stack. `nil` when none is.
    @State private var openedBook: BookDestination?

    private var isRegularWidth: Bool { horizontalSizeClass == .regular }

    /// "Waiting for you to release" while books are held; nothing once the inbox is clear. A regular width draws its own
    /// header with the inbox's subtitle (`padHeader`), so the system's would be the inbox named twice.
    private func waitingSubtitle(_ observer: AdminInboxObserver) -> String {
        guard !isRegularWidth, case .ready(let ready) = observer.phase, ready.hasBooks else { return "" }
        return String(localized: "admin.inbox_entry_subtitle")
    }

    var body: some View {
        WithObserver {
            AdminInboxObserver(viewModel: $0.createAdminInboxViewModel())
        } content: { observer in
            content(observer: observer)
                .background(Color.luSurface)
                .navigationTitle(String(localized: "common.inbox"))
                // The iPad sidebar's Inbox entry carries one line; the board's second, "Waiting for you to release", is here.
                .navigationSubtitle(waitingSubtitle(observer))
                .navigationBarTitleDisplayMode(.large)
                .toolbar { selectToolbarItems(observer: observer) }
                // Selecting replaces Back with Select all, as Done is the way out (HIG, Lists and tables).
                .navigationBarBackButtonHidden(isSelecting(observer))
                .navigationDestination(item: $openedBook) { BookDetailView(bookId: $0.id) }
                // Match details: pushed onto this stack on a compact width, a full-screen split view on a regular one.
                .bookMatchDetails($matchTarget)
                // Editing a book can clear an issue, and the observer outlives the trip, so every return asks
                // again: from a pushed page this view appears, from the edit sheet it does not.
                .onAppear { observer.reloadScanIssues() }
                .onChange(of: isShellSheetPresented) { _, isPresented in
                    if !isPresented { observer.reloadScanIssues() }
                }
        }
    }

    // MARK: - Content routing

    @ViewBuilder
    private func content(observer: AdminInboxObserver) -> some View {
        switch observer.phase {
        case .loading:
            LoadingStateView()
        case .ready(let ready):
            readyBody(observer: observer, ready: ready)
                .alert(
                    String(localized: "common.something_went_wrong"),
                    isPresented: errorPresented(observer: observer, ready: ready),
                    actions: {
                        Button(String(localized: "common.ok"), role: .cancel) { observer.clearError() }
                    },
                    message: {
                        if let message = ready.error { Text(message) }
                    }
                )
                .releaseConfirmation(isPresented: $showingReleaseConfirm, count: ready.selectedCount) {
                    observer.releaseSelected()
                }
                // A partial release leaves rows that look untouched, so it is shown, not just felt: an
                // alert, because books the admin chose to release did not go (HIG, Alerts; Feedback).
                .alert(
                    partialReleaseNotice ?? "",
                    isPresented: partialReleasePresented,
                    actions: { Button(String(localized: "common.ok"), role: .cancel) {} }
                )
                // A full release's visible confirmation is the books leaving the list; the haptic and
                // the announcement carry it to people not looking at the list (HIG, Feedback).
                .haptic(releaseHaptic, trigger: releases)
                .onChange(of: ready.lastReleasedCount) { _, count in
                    guard count != nil, let confirmation = ready.releaseConfirmation else { return }
                    releaseHaptic = ready.releaseHaptic
                    releases += 1
                    // The released books have left; so has their selection. Books that stayed held
                    // are still selected, so the mode stays for Release to retry exactly them.
                    if ready.lastUnreleasedCount == 0 { isSelectRequested = false }
                    partialReleaseNotice = ready.partialReleaseNotice
                    VoiceOverAnnouncement.post(confirmation)
                    observer.clearReleaseResult()
                }
        case .error(let message):
            errorBody(message: message, observer: observer)
        }
    }

    // MARK: - Ready body

    @ViewBuilder
    private func readyBody(observer: AdminInboxObserver, ready: AdminInboxReadyModel) -> some View {
        // Empty means BOTH halves are empty. An inbox holding only scan issues is populated, and
        // showing "Inbox Empty" over a list of problems would be the screen contradicting itself.
        // Mirrors AdminInboxScreen.kt.
        if ready.isEmpty {
            AdminInboxEmptyState()
        } else {
            Group {
                if isRegularWidth {
                    ScrollView {
                        padLayout(observer: observer, ready: ready)
                    }
                } else {
                    phoneList(observer: observer, ready: ready)
                }
            }
            .refreshable { observer.reload() }
            // The tray is a bar over the scroll view, whose edge effect the system draws (HIG, Toolbars).
            .safeAreaBar(edge: .bottom) {
                if ready.hasSelection && !isRegularWidth {
                    releaseBar(ready: ready)
                }
            }
        }
    }

    // MARK: - Phone layout (compact width)

    /// A system `List`: each held book is its own lazily built row (the hand-drawn group built them
    /// all at once — 2026-09-29 iOS audit, performance), with the list's separators and a tinted row
    /// background for the selected ones.
    private func phoneList(observer: AdminInboxObserver, ready: AdminInboxReadyModel) -> some View {
        List {
            ScanIssueListSection(issues: ready.scanIssues) { observer.dismissScanIssue(issueId: $0) }
            if ready.hasBooks {
                Section {
                    ForEach(ready.books) { book in
                        let isSelected = ready.selectedBookIds.contains(book.id)
                        InboxBookRow(
                            book: book,
                            isSelected: isSelected,
                            isSelecting: mode(ready) == .selecting,
                            onTap: { tap(book, in: ready, observer: observer) },
                            onEdit: { presentShellSheet(.bookEdit(bookId: book.id)) },
                            onFindMetadata: { matchTarget = BookMatchTarget(bookId: book.id) }
                        )
                        .listRowBackground(InboxBookRow.background(isSelected: isSelected))
                    }
                } header: {
                    subtitleRow(ready: ready)
                        .textCase(nil)
                }
            }
        }
        .listStyle(.insetGrouped)
    }

    // MARK: - iPad layout (regular width)

    @ViewBuilder
    private func padLayout(observer: AdminInboxObserver, ready: AdminInboxReadyModel) -> some View {
        VStack(spacing: 0) {
            padHeader(observer: observer, ready: ready)
                .padding(.horizontal, Spacing.xxl)
                .padding(.bottom, Spacing.m)
            ScanIssueSection(issues: ready.scanIssues) { observer.dismissScanIssue(issueId: $0) }
                .padding(.horizontal, Spacing.xxl)
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: 320), spacing: 16)],
                spacing: 16
            ) {
                ForEach(ready.books) { book in
                    let isSelected = ready.selectedBookIds.contains(book.id)
                    // A cell in a collection draws its own surface: a grid has no rows to do it.
                    InboxBookRow(
                        book: book,
                        isSelected: isSelected,
                        isSelecting: mode(ready) == .selecting,
                        onTap: { tap(book, in: ready, observer: observer) },
                        onEdit: { presentShellSheet(.bookEdit(bookId: book.id)) },
                        onFindMetadata: { matchTarget = BookMatchTarget(bookId: book.id) }
                    )
                    .padding(.horizontal, Spacing.m)
                    .padding(.vertical, Spacing.s)
                    .background(InboxBookRow.background(isSelected: isSelected))
                    .clipShape(RoundedRectangle(cornerRadius: Radius.m, style: .continuous))
                }
            }
            .padding(.horizontal, Spacing.xxl)
            .padding(.bottom, Spacing.xxl)
        }
        .padding(.top, Spacing.xs)
    }

    // MARK: - Subviews

    @ViewBuilder
    private func subtitleRow(ready: AdminInboxReadyModel) -> some View {
        let text = ReleaseToEveryone.subtitle(bookCount: ready.bookCount, selectedCount: ready.selectedCount)
        Text(text)
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func padHeader(observer: AdminInboxObserver, ready: AdminInboxReadyModel) -> some View {
        HStack(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 4) {
                Text(String(localized: "common.administration").uppercased())
                    .font(.caption.weight(.semibold))
                    .kerning(0.5)
                    .foregroundStyle(Color.luTint)
                Text(String(localized: "common.inbox"))
                    .font(.largeTitle.bold())
                    .accessibilityAddTraits(.isHeader)
                if ready.hasBooks {
                    subtitleRow(ready: ready)
                        .font(.subheadline)
                }
            }
            Spacer()
            if ready.hasBooks {
                padHeaderActions(observer: observer, ready: ready)
            }
        }
    }

    /// Selection and release act on held books, so they are absent when the inbox holds only
    /// scan issues — there is nothing there to select.
    @ViewBuilder
    private func padHeaderActions(observer: AdminInboxObserver, ready: AdminInboxReadyModel) -> some View {
        HStack(spacing: 10) {
            Button {
                if ready.allSelected { observer.clearSelection() } else { observer.selectAll() }
            } label: {
                Text(ready.allSelected
                     ? String(localized: "admin.inbox_deselect_all")
                     : String(localized: "admin.inbox_select_all"))
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, Spacing.l)
                    .padding(.vertical, Spacing.s)
                    .background(Color.luFill, in: Capsule())
                    .overlay(Capsule().stroke(Color.luSeparator, lineWidth: 0.5))
            }
            .buttonStyle(.plain)
            if ready.hasSelection {
                Button {
                    showingReleaseConfirm = true
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "checkmark")
                            .font(.subheadline.weight(.bold))
                        Text(String(format: String(localized: "admin.inbox_release_count"), ready.selectedCount))
                            .font(.subheadline.weight(.semibold))
                    }
                    .foregroundStyle(Color.luOnTint)
                    .padding(.horizontal, Spacing.l)
                    .padding(.vertical, Spacing.s)
                    .background(Color.luTint, in: Capsule())
                }
                .buttonStyle(.plain)
            }
        }
    }

    // MARK: - Release action bar (compact / phone)

    private func releaseBar(ready: AdminInboxReadyModel) -> some View {
        Button {
            showingReleaseConfirm = true
        } label: {
            ActionLabel(
                title: String(format: String(localized: "admin.inbox_release_count"), ready.selectedCount),
                systemImage: "checkmark",
                isBusy: ready.isReleasing
            )
        }
        .prominentAction()
        .disabled(ready.isReleasing)
        .padding(.horizontal, Spacing.l)
        .padding(.top, Spacing.s)
        .padding(.bottom, Spacing.xs)
    }

    // MARK: - Error body

    @ViewBuilder
    private func errorBody(message: String, observer: AdminInboxObserver) -> some View {
        VStack(spacing: 16) {
            Spacer()
            Image(systemName: "exclamationmark.triangle")
                .scaledFont(size: 48, weight: .light, relativeTo: .largeTitle)
                .foregroundStyle(.tertiary)
            Text(message)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 40)
            Button(String(localized: "common.retry")) {
                observer.reload()
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.luTint)
            Spacer()
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: - Toolbar

    /// Browsing: Select. Selecting: Select all (or Deselect all) leading, Done trailing — Done leaves
    /// the mode and drops the selection.
    @ToolbarContentBuilder
    private func selectToolbarItems(observer: AdminInboxObserver) -> some ToolbarContent {
        if case .ready(let ready) = observer.phase, ready.hasBooks {
            if mode(ready) == .selecting {
                ToolbarItem(placement: .topBarLeading) {
                    Button(ready.allSelected
                           ? String(localized: "admin.inbox_deselect_all")
                           : String(localized: "admin.inbox_select_all")) {
                        if ready.allSelected { observer.clearSelection() } else { observer.selectAll() }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(String(localized: "common.done")) {
                        isSelectRequested = false
                        observer.clearSelection()
                    }
                    .fontWeight(.semibold)
                }
            } else {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(String(localized: "common.select")) { isSelectRequested = true }
                }
            }
        }
    }

    // MARK: - Helpers

    private func isSelecting(_ observer: AdminInboxObserver) -> Bool {
        guard case .ready(let ready) = observer.phase else { return false }
        return mode(ready) == .selecting
    }

    private func mode(_ ready: AdminInboxReadyModel) -> InboxMode {
        InboxMode.resolve(selectRequested: isSelectRequested, hasSelection: ready.hasSelection)
    }

    private func tap(_ book: InboxBookRowModel, in ready: AdminInboxReadyModel, observer: AdminInboxObserver) {
        switch mode(ready).rowTap {
        case .openDetail: openedBook = BookDestination(id: book.id)
        case .toggleSelection: observer.toggleBookSelection(bookId: book.id)
        }
    }

    private func errorPresented(observer: AdminInboxObserver, ready: AdminInboxReadyModel) -> Binding<Bool> {
        Binding(
            get: { ready.error != nil },
            set: { presenting in if !presenting { observer.clearError() } }
        )
    }

    private var partialReleasePresented: Binding<Bool> {
        Binding(
            get: { partialReleaseNotice != nil },
            set: { presenting in if !presenting { partialReleaseNotice = nil } }
        )
    }
}

// MARK: - Book row

private struct InboxBookRow: View {
    let book: InboxBookRowModel
    let isSelected: Bool
    let isSelecting: Bool
    let onTap: () -> Void
    let onEdit: () -> Void
    let onFindMetadata: () -> Void

    var body: some View {
        // Two independent hit targets: the main content opens the book's triage page (or, selecting,
        // toggles it), the trailing ellipsis menu hosts the per-book actions (edit, find metadata). A
        // single row-spanning Button can't host a nested control, so the two sit side by side. A
        // long-press context menu mirrors the same actions for discoverability.
        HStack(spacing: 8) {
            Button(action: onTap) {
                HStack(spacing: 13) {
                    if isSelecting {
                        selectionIndicator
                    }
                    BookCoverImage(
                        bookId: book.id,
                        coverPath: book.coverPath,
                        coverHash: book.coverHash,
                        accessibilityLabel: nil
                    )
                    .frame(width: 52, height: 52)
                    .clipShape(RoundedRectangle(cornerRadius: Radius.m, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(book.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        if let author = book.author {
                            Text(author)
                                .font(.footnote)
                                .foregroundStyle(Color.secondary)
                                .lineLimit(1)
                        }
                        Text(book.formattedDuration)
                            .font(.caption)
                            .foregroundStyle(Color.luLabel3)
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(book.title)
            .accessibilityAddTraits(isSelected ? .isSelected : [])

            actionsMenu
        }
        .animation(.easeInOut(duration: 0.15), value: isSelected)
        .contextMenu { rowActions }
    }

    /// The row's surface: the grouped surface, washed with the accent while selected.
    static func background(isSelected: Bool) -> some View {
        Color.luSurface2.overlay(isSelected ? Color.luTint.opacity(0.08) : Color.clear)
    }

    /// Visible per-row actions: review/edit (metadata fields + collections) or Match details —
    /// both before releasing. A `Menu` so the two share one discoverable, HIG-standard affordance; the
    /// long-press context menu mirrors it via the same `rowActions`.
    private var actionsMenu: some View {
        Menu {
            rowActions
        } label: {
            Image(systemName: "ellipsis.circle")
                .font(.body)
                .foregroundStyle(Color.luTint)
                .frame(width: 44, height: 44)   // HIG minimum tap target
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(String(localized: "common.more_actions"))
    }

    @ViewBuilder
    private var rowActions: some View {
        Button(String(localized: "admin.inbox_review_edit"), systemImage: "square.and.pencil", action: onEdit)
        // Same label + icon as Book Detail's "Match details" — one canonical affordance for the
        // shared Match details flow across both entry points.
        Button(String(localized: "match.menu_item"), systemImage: "sparkles", action: onFindMetadata)
    }

    private var selectionIndicator: some View {
        ZStack {
            if isSelected {
                Circle()
                    .fill(Color.luTint)
                    .frame(width: 26, height: 26)
                Image(systemName: "checkmark")
                    .font(.system(size: 12, weight: .bold)) // decorative fixed size
                    .foregroundStyle(Color.luOnTint)
            } else {
                Circle()
                    .stroke(Color.luSeparator, lineWidth: 2)
                    .frame(width: 26, height: 26)
            }
        }
        .animation(.easeInOut(duration: 0.15), value: isSelected)
    }
}

// MARK: - Preview

#Preview {
    NavigationStack {
        AdminInboxView()
            .environment(CurrentUserObserver())
    }
}
