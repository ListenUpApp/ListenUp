import SwiftUI
import Shared

/// Library screen displaying the user's audiobook collection in four sections: Books, Series,
/// Authors and Narrators.
///
/// - In the compact tab bar a segmented `Picker` switches the sections (HIG, Segmented controls:
///   "consider a segmented control to switch between closely related subviews"). It replaces the
///   swipe pager and chip row, which hid the sections behind a gesture and drew their own selection.
///   It is the first row of every section's scroll view (`LibrarySectionPicker`), not a pinned bar.
/// - In the iPad sidebar each section is its own entry, so there is no picker and the title names
///   the section (`LibraryChrome`).
/// - The section's sort lives in the toolbar's Sort menu; its count is the navigation subtitle.
/// - Pull-to-refresh syncs all content.
struct LibraryView: View {
    /// Whether the sidebar is listing its sections (and with them Server › Inbox).
    @Environment(\.sidebarListsSections) private var sidebarListsSections
    @Environment(CurrentUserObserver.self) private var userObserver
    @Environment(\.dependencies) private var deps

    /// The section on screen. Owned by the tab shell (`MainShellModel`), so the in-screen switcher
    /// and the iPad sidebar's per-section entries drive the same value.
    @Binding var selectedTab: LibraryTab
    /// Whether this screen switches its own sections or is one of the sidebar's section entries.
    var chrome = LibraryChrome(tab: .library)
    /// The window's one library projection, shared by every Library tab and sidebar entry; nil until
    /// the shell has built it.
    let observer: LibraryObserver?
    /// The admin inbox entry for the Books section; nil when nothing is held (always nil for a member).
    var inbox: LibraryInboxEntryModel?
    @State private var selection: BookSelectionObserver?

    private var user: User? { userObserver.user }

    /// True while the Books tab is in multi-select mode — drives the inline title, the tab-bar hide,
    /// and the action bar. Only the Books tab is selectable (Series/Authors/Narrators aren't).
    private var isSelecting: Bool { selection?.isSelecting == true && selectedTab == .books }

    var body: some View {
        Group {
            if let observer, let selection {
                sectionContent(observer: observer, selection: selection)
            } else {
                loadingState
            }
        }
        .navigationTitle(chrome.title(section: selectedTab))
        .navigationSubtitle(sectionCount ?? "")
        // While selecting, collapse the large "Library" title so the toolbar's principal item shows
        // the live "N selected" count (Photos idiom); the tab bar hides so the bottom action bar owns
        // the bottom strip instead of colliding with the floating Library/Search tab pills.
        .navigationBarTitleDisplayMode(isSelecting ? .inline : .large)
        .toolbar { libraryToolbar }
        .toolbar(isSelecting ? .hidden : .automatic, for: .tabBar)
        // Here, not on the menu: a filter going on or off swaps the menu's toolbar item.
        .haptic(.selectionTick, trigger: observer?.statusFilter ?? .all)
        .selectionSheets(selection)
        .onAppear {
            if selection == nil {
                selection = BookSelectionObserver(viewModel: deps.createBookMultiSelectViewModel())
            }
            observer?.onScreenVisible()
        }
        // The shell may build the shared observer just after this screen first appears.
        .onChange(of: observer == nil) { _, isMissing in
            if !isMissing { observer?.onScreenVisible() }
        }
        // Leaving the Books tab cancels any in-progress selection so the bottom bar and circles
        // don't linger over the Series/Authors/Narrators tabs (which aren't selectable).
        .onChange(of: selectedTab) { _, newTab in
            if newTab != .books { selection?.exit() }
        }
    }

    // MARK: - Section picker

    /// The section switcher each section shows as its first row; none in the iPad sidebar (where
    /// the sidebar switches) or while selecting books.
    private var sectionPicker: LibrarySectionPicker? {
        guard chrome.showsSectionPicker, !isSelecting else { return nil }
        return LibrarySectionPicker(selection: $selectedTab)
    }

    /// The section's size, e.g. "24 series", shown as the navigation subtitle.
    private var sectionCount: String? {
        guard let observer, !observer.isLoading else { return nil }
        return switch selectedTab {
        case .books:
            LibrarySubtitle.booksOrNil(
                filter: observer.statusFilter,
                counts: observer.statusCounts,
                totalMs: observer.totalDurationMs,
                isArriving: observer.isLibraryArriving
            )
        case .series: String(format: String(localized: "library.series_count"), observer.series.count)
        case .authors: String(format: String(localized: "library.author_count"), observer.authors.count)
        case .narrators: String(format: String(localized: "library.narrator_count"), observer.narrators.count)
        }
    }

    // MARK: - Toolbar

    @ToolbarContentBuilder
    private var libraryToolbar: some ToolbarContent {
        // Sync-outbox indicator — visible only when the outbox is non-empty (syncing / pending /
        // failed). Replaces the bare `isSyncing` signal with the richer SyncIndicatorViewModel surface.
        if !isSelecting {
            ToolbarItem(placement: .topBarTrailing) {
                SyncStatusIndicator()
            }
            if let observer {
                if selectedTab == .books, observer.statusFilter != .all {
                    // On its own glass, outside the shared group. The stack hosts the menu as a view: as a bare
                    // `Menu` it becomes a bar button, which loses the fill and the VoiceOver value.
                    ToolbarItem(placement: .topBarTrailing) {
                        HStack { sortMenu(observer: observer).buttonStyle(.plain) }
                    }
                    .sharedBackgroundVisibility(.hidden)
                } else {
                    ToolbarItem(placement: .topBarTrailing) {
                        sortMenu(observer: observer)
                    }
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                NotificationBell()
            }
        }
        ToolbarItem(placement: .topBarTrailing) {
            NavigationLink(value: UserProfileDestination()) {
                UserAvatarView(user: user, size: 32)
            }
            .buttonStyle(.plain)
            // The avatar alone reads as initials; the link is the way to the profile.
            .accessibilityLabel(String(localized: "common.profile"))
        }
        // Multi-select on the Books tab is entered by long-pressing a cover (see BooksContent),
        // so the toolbar surfaces only a "Done" exit + the action bar once selecting — no idle
        // "Select" button cluttering the nav bar beside the profile avatar.
        if let selection, isSelecting {
            // The Books-tab selection surface reuses the same toolbar as the Home/Discover chrome
            // (BookSelectionToolbar) so the two never drift; the inline-title switch below keeps the
            // principal "N selected" count from sitting under the large "Library" title.
            let onScreen = observer?.books.map(\.id) ?? []
            let readsDeselectAll = BookSelectionObserver.readsDeselectAll(
                onScreen: onScreen,
                selected: selection.selectedBookIds
            )
            BookSelectionToolbar(selection: selection, isAllSelected: readsDeselectAll) {
                // Every book the grid shows, as filtered.
                selection.selectAll(onScreen)
            }
        }
    }

    /// The Sort menu for the section on screen; absent until the section's sort state has loaded.
    @ViewBuilder
    private func sortMenu(observer: LibraryObserver) -> some View {
        switch selectedTab {
        case .books:
            if let sortState = observer.booksSortState {
                LibrarySortMenu(
                    section: .books,
                    sortState: sortState,
                    onCategorySelected: { observer.setBooksSortCategory($0) },
                    onDirectionToggle: { observer.toggleBooksSortDirection() },
                    ignoreTitleArticles: observer.ignoreTitleArticles,
                    onToggleIgnoreArticles: { observer.toggleIgnoreTitleArticles() },
                    statusFilter: observer.statusFilter,
                    statusCounts: observer.statusCounts,
                    onStatusFilterSelected: { observer.setStatusFilter($0) }
                )
            }
        case .series:
            if let sortState = observer.seriesSortState {
                LibrarySortMenu(
                    section: .series,
                    sortState: sortState,
                    onCategorySelected: { observer.setSeriesSortCategory($0) },
                    onDirectionToggle: { observer.toggleSeriesSortDirection() },
                    ignoreTitleArticles: observer.ignoreTitleArticles,
                    onToggleIgnoreArticles: { observer.toggleIgnoreTitleArticles() }
                )
            }
        case .authors:
            if let sortState = observer.authorsSortState {
                LibrarySortMenu(
                    section: .authors,
                    sortState: sortState,
                    onCategorySelected: { observer.setAuthorsSortCategory($0) },
                    onDirectionToggle: { observer.toggleAuthorsSortDirection() },
                    ignoreTitleArticles: observer.ignoreTitleArticles,
                    onToggleIgnoreArticles: { observer.toggleIgnoreTitleArticles() }
                )
            }
        case .narrators:
            if let sortState = observer.narratorsSortState {
                LibrarySortMenu(
                    section: .narrators,
                    sortState: sortState,
                    onCategorySelected: { observer.setNarratorsSortCategory($0) },
                    onDirectionToggle: { observer.toggleNarratorsSortDirection() },
                    ignoreTitleArticles: observer.ignoreTitleArticles,
                    onToggleIgnoreArticles: { observer.toggleIgnoreTitleArticles() }
                )
            }
        }
    }

    // MARK: - Main Content

    @ViewBuilder
    private func sectionContent(observer: LibraryObserver, selection: BookSelectionObserver) -> some View {
        switch selectedTab {
        case .books:
            BooksContent(
                books: observer.books,
                bookStatus: observer.bookStatus,
                downloadBadges: observer.downloadBadges,
                bookMenuPrimary: observer.bookMenuPrimary,
                isLoading: observer.isLoading,
                isEmpty: observer.isEmpty,
                isFilteredEmpty: observer.isFilteredEmpty,
                statusFilter: observer.statusFilter,
                onShowAll: { observer.setStatusFilter(.all) },
                errorMessage: observer.errorMessage,
                bookLetters: observer.bookLetters,
                onRefresh: { observer.refresh() },
                selection: selection,
                picker: sectionPicker,
                // While the sidebar lists Server › Inbox that is the way in; otherwise the grid's entry is.
                inbox: InboxPlacement.showsGridEntry(
                    showsSectionPicker: chrome.showsSectionPicker,
                    showingSections: sidebarListsSections,
                    isSelecting: isSelecting
                ) ? inbox : nil,
                statusStrip: observer.statusStrip,
                isArriving: observer.isLibraryArriving
            )
        case .series:
            SeriesContent(
                sections: observer.seriesSections,
                seriesProgress: observer.seriesProgress,
                letters: observer.seriesLetters,
                isLoading: observer.isLoading,
                isArriving: observer.isLibraryArriving,
                errorMessage: observer.errorMessage,
                onRefresh: { observer.refresh() },
                picker: sectionPicker
            )
        case .authors:
            ContributorListContent(
                sections: observer.authorSections,
                indexLetters: LetterRun.railLetters(observer.authorLetters),
                roleKind: .author,
                isLoading: observer.isLoading,
                isArriving: observer.isLibraryArriving,
                errorMessage: observer.errorMessage,
                onRefresh: { observer.refresh() },
                picker: sectionPicker
            )
        case .narrators:
            ContributorListContent(
                sections: observer.narratorSections,
                indexLetters: LetterRun.railLetters(observer.narratorLetters),
                roleKind: .narrator,
                isLoading: observer.isLoading,
                isArriving: observer.isLibraryArriving,
                errorMessage: observer.errorMessage,
                onRefresh: { observer.refresh() },
                picker: sectionPicker
            )
        }
    }

    // MARK: - Loading State

    private var loadingState: some View {
        ScrollView {
            sectionPicker?.headerRow(horizontalMargin: Spacing.m)
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: 150), spacing: 16)],
                spacing: 20
            ) {
                ForEach(0 ..< 8, id: \.self) { _ in
                    BookCoverShimmer()
                }
            }
            .padding()
        }
        .scrollContentBackground(.hidden)
    }
}

// MARK: - Preview

#Preview("Library View") {
    NavigationStack {
        LibraryView(selectedTab: .constant(.books), observer: nil)
    }
    .environment(CurrentUserObserver())
}

#Preview("Sidebar section entry") {
    NavigationStack {
        LibraryView(
            selectedTab: .constant(.series),
            chrome: LibraryChrome(tab: .librarySection(.series)),
            observer: nil
        )
    }
    .environment(CurrentUserObserver())
}
