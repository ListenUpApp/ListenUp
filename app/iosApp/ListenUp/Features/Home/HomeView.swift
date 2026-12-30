import SwiftUI
import Shared

/// Home ("Listen Now") — the personalized landing screen.
///
/// Reads two native observers: `HomeViewModelWrapper` (greeting, slot, also in progress, shelves) and
/// `HomeStatsObserver` (the weekly stats card). Both bind their flows in their own initializers.
/// Because Home is a persistent tab root, the observers are lazily constructed in `.onAppear` and
/// kept alive for the screen's lifetime — tearing them down on `.onDisappear` would permanently
/// cancel their flows when the user pushes a detail and pops back (`@State` keeps the same dead
/// instances). This mirrors `LibraryView`/`SeriesDetailView`: observation is live whenever visible.
///
/// Layout follows the measured width (`HomeLayout`), which also decides the sections' order: every book in progress is
/// in Continue Listening, the loaded one first, after the next book in each reading order you follow; there is no Resume hero (Simon, 2026-10-27). A wide window sets the
/// week's stats first, beside the shelves (or beside the slot).
struct HomeView: View {
    /// Selects a shell tab: Browse the Library and the quiet slots' Discover leave Home here.
    var onSelectTab: (ShellTab) -> Void = { _ in }

    /// The Continue Listening header: Library's Books filtered to In Progress.
    @Environment(\.openLibraryInProgress) private var openLibraryInProgress
    /// The stats card's Leaderboard link: Discover's board on Week.
    @Environment(\.openDiscoverLeaderboard) private var openDiscoverLeaderboard
    @Environment(CurrentUserObserver.self) private var userObserver
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.dependencies) private var deps
    @Environment(\.scenePhase) private var scenePhase

    @State private var home: HomeViewModelWrapper?
    @State private var stats: HomeStatsObserver?
    /// One observer shared across Home's book carousels → screen-wide selection (de-dup by id is
    /// automatic via the shared `Set` in the VM).
    @State private var selection: BookSelectionObserver?
    @State private var partStarter: PartStarterObserver?
    /// The scroll view's width; nil until the first layout pass measures it.
    @State private var measuredWidth: CGFloat?

    private var user: User? { userObserver.user }

    private var layout: HomeLayout {
        HomeLayout.forWidth(measuredWidth ?? (horizontalSizeClass == .regular ? 1024 : 390))
    }

    var body: some View {
        Group {
            if let home, let stats, let partStarter {
                content(home: home, stats: stats)
                    .asksBeforeLosingPlace(partStarter, isHere: true)
            } else {
                loadingContent
            }
        }
        .background(Color(.systemBackground))
        // The tab's name as the system large title, with the greeting beneath it (HIG, Toolbars:
        // a title "helps people understand where they are"). Selecting collapses it so the toolbar's
        // "N selected" count has the bar, as Library does.
        .navigationTitle(String(localized: "common.home"))
        .navigationSubtitle(greetingSubtitle)
        .navigationBarTitleDisplayMode(selection?.isSelecting == true ? .inline : .large)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                NotificationBell()
            }
            ToolbarItem(placement: .topBarTrailing) {
                AvatarMenu()
            }
        }
        .bookSelectionChrome(selection)
        // Returning from Settings re-checks a Local Network block and reconnects at once.
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { home?.retryAfterLocalNetworkGrant() }
        }
        .onAppear {
            if home == nil { home = HomeViewModelWrapper() }
            if stats == nil { stats = HomeStatsObserver() }
            if partStarter == nil {
                partStarter = PartStarterObserver(viewModel: deps.createPartStarterViewModel())
            }
            if selection == nil {
                selection = BookSelectionObserver(viewModel: deps.createBookMultiSelectViewModel())
            }
        }
    }

    /// "Good evening, Simon" once Home has loaded ("Welcome, Simon" for a new listener); the greeting alone when Home
    /// failed; nothing while it loads.
    private var greetingSubtitle: String {
        switch home?.phase {
        case .ready(let ready):
            var isWelcome = false
            if case .newListener = ready.slot { isWelcome = true }
            return HomeTitle.subtitle(timeOfDay: ready.timeOfDay, firstName: ready.firstName, isWelcome: isWelcome)
        case .error(_, let timeOfDay):
            return HomeTitle.subtitle(timeOfDay: timeOfDay, firstName: nil)
        case .loading, nil:
            return ""
        }
    }

    // MARK: - Content

    private func content(home: HomeViewModelWrapper, stats: HomeStatsObserver) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                phaseContent(home: home, stats: stats)
            }
            .padding(.vertical, Spacing.xs)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { measuredWidth = $0 }
        // Weak, like every refresh action a tab's root has: UIKit can keep the refresh control, and what its action holds,
        // after the tabs are gone.
        .refreshable { [weak stats, weak home] in
            // The stats card only re-runs a failed observation (nothing to wait for), so only Home's sync is awaited.
            stats?.refresh()
            await home?.refreshNow()
        }
        .onChange(of: home.inlineError) { _, message in
            // An inline banner appearing is not narrated, so say it (HIG, Feedback).
            if let message { VoiceOverAnnouncement.post(message) }
        }
    }

    // MARK: - Phase

    @ViewBuilder
    private func phaseContent(home: HomeViewModelWrapper, stats: HomeStatsObserver) -> some View {
        switch home.phase {
        case .loading:
            loadingContent
        case .ready(let ready):
            readyContent(ready, home: home, stats: stats)
        case .error:
            HomeErrorCard(onRetry: { home.refresh() })
                .padding(.horizontal, layout.margin)
        }
    }

    /// Page loading: the slot and rail skeletons, no strip, no spinner.
    private var loadingContent: some View {
        VStack(alignment: .leading, spacing: 28) {
            HomeSkeletonView()
                .padding(.horizontal, layout.margin)
            HomeSkeletonRail(margin: layout.margin)
        }
    }

    @ViewBuilder
    private func readyContent(_ ready: HomeReady, home: HomeViewModelWrapper, stats: HomeStatsObserver) -> some View {
        let layout = layout
        ForEach(
            ready.blocks(isWide: layout.isWide),
            id: \.self
        ) { block in
            switch block {
            case .offline:
                HomeOfflineNotice(connectivity: ready.connectivity)
                    .padding(.horizontal, layout.margin)
            case .firstSyncStrip:
                FirstSyncStrip(count: ready.arrivalCount)
                    .padding(.horizontal, layout.margin)
            case .finished, .nothingInProgress, .welcome, .firstSync:
                slotContent(ready, home: home)
                    .padding(.horizontal, layout.margin)
            case .slotBesideStats:
                HStack(alignment: .top, spacing: 24) {
                    slotContent(ready, home: home).frame(maxWidth: .infinity)
                    statsCard(stats).frame(width: HomeLayout.statsWidth)
                }
                .padding(.horizontal, layout.margin)
            case .continueListeningFailed:
                ContinueListeningFailedLine(onRetry: { home.refresh() })
                    .padding(.horizontal, layout.margin)
            case .continueListening:
                ContinueListeningSection(
                    upNext: ready.upNext,
                    items: ready.continueListening,
                    layout: layout,
                    selection: selection,
                    onOpenInProgress: openLibraryInProgress,
                    onPlayPart: { play($0.bookId, part: $0.part) }
                )
            case .stats:
                statsCard(stats)
                    .padding(.horizontal, layout.margin)
            case .shelves:
                MyShelvesSection(shelves: ready.shelves, layout: layout, isLoading: ready.showsShelvesLoading)
            case .statsBesideShelves:
                HStack(alignment: .top, spacing: 24) {
                    statsCard(stats).frame(width: HomeLayout.statsWidth)
                    MyShelvesSection(
                        shelves: ready.shelves,
                        layout: layout,
                        inset: false,
                        isLoading: ready.showsShelvesLoading
                    )
                        .frame(maxWidth: .infinity)
                }
                .padding(.horizontal, layout.margin)
            }
        }
    }

    /// Whichever slot applies, drawn: every kind takes the same position. Every play of a book goes
    /// through the play entry Book Detail uses, from the saved position.
    @ViewBuilder
    private func slotContent(_ ready: HomeReady, home: HomeViewModelWrapper) -> some View {
        switch ready.slot {
        case .justFinished(let finished):
            JustFinishedCard(
                slot: finished,
                onPlay: { play($0.id, part: $0.part) },
                onDismiss: { home.dismissFinished(bookId: finished.bookId) },
                onRate: { home.rateFinished(bookId: finished.bookId, halfStars: $0) }
            )
        case .nothingInProgress(let candidate):
            NothingInProgressView(
                candidate: candidate,
                onPlay: { play($0.id, part: $0.part) },
                onBrowse: { onSelectTab(.library) },
                onDiscover: { onSelectTab(.discover) }
            )
        case .newListener(let covers):
            WelcomeView(covers: covers, onBrowse: { onSelectTab(.library) }, onDiscover: { onSelectTab(.discover) })
        case .firstSync:
            HomeSkeletonView()
        case .absent:
            EmptyView()
        }
    }

    /// Plays a book, or the part of it that comes next in an order, from where it was left.
    private func play(_ bookId: String, part: PartToPlay?) {
        if let part {
            partStarter?.play(part.entryId, of: part.bookTitle)
        } else {
            deps.playerObserver.play(bookId: bookId)
        }
    }

    private func statsCard(_ stats: HomeStatsObserver) -> some View {
        HomeStatsCard(
            statsPhase: stats.statsPhase,
            onOpenLeaderboard: openDiscoverLeaderboard,
            onRetry: { stats.refresh() }
        )
    }
}

// MARK: - Preview

// Note: `HomeView` @State-constructs its observers from `Dependencies`, which requires the app's
// Koin graph to be initialized. The preview compiles and lays out chrome; live data needs the
// running app. Preview the sub-components (`ShelfCard`, `HomeStatsCard`) for rich
// data-driven previews.
#Preview {
    NavigationStack {
        HomeView()
    }
    .environment(CurrentUserObserver())
}

#Preview("Dark Mode") {
    NavigationStack {
        HomeView()
    }
    .environment(CurrentUserObserver())
    .preferredColorScheme(.dark)
}
