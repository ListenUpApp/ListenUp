import SwiftUI
import Shared

/// Series detail screen — clean-coral design.
///
/// Layout (iPhone, scrolling):
/// 1. Hero — `CoverStack` + "SERIES" eyebrow + title + author + narrator
/// 2. `StatStrip` — Books / Finished / Total
/// 3. Full-width Continue CTA
/// 4. Optional expandable description
/// 5. On a series with sub-series (or for an editor): the "Sub-series" section of cards
/// 6. The books (`SeriesBooksSections`), as rows of a system inset-grouped `List`, in the order picked
///    beside their heading
///
/// A child series replaces the "SERIES" eyebrow with its breadcrumb ("Cosmere › Mistborn").
///
/// On iPhone the whole screen is that one `List` — the hero and meta on the plain background above
/// the Books section. When the width allows (`DetailColumns`), hero + meta move into a left rail
/// sized from the width, beside the book `List` on the right.
struct SeriesDetailView: View {
    let destination: SeriesDestination
    var makeObserver: (Dependencies) -> SeriesDetailObserver = {
        SeriesDetailObserver(
            viewModel: $0.createSeriesDetailViewModel(), playerObserver: $0.playerObserver,
            partStarter: PartStarterObserver(viewModel: $0.createPartStarterViewModel())
        )
    }

    @Environment(\.orderLooks) private var orderLooks
    @Environment(\.presentShellSheet) private var presentShellSheet
    @State private var showAuthors: Bool = false
    /// Set when an edit-sheet merge soft-deletes the series we are showing; from then on this screen
    /// shows the survivor instead.
    @State private var mergedIntoSeriesId: String?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// The series actually on screen — the survivor after a merge, otherwise the one we were opened
    /// with. Re-targeting in place is deliberate: pushing the survivor would leave the deleted
    /// series in the back stack for the reader to return to, and popping to the library would lose
    /// their place. `WithObserver(id:)` reloads when this changes.
    private var activeSeriesId: String { mergedIntoSeriesId ?? destination.id }

    /// Up to this many author names render inline as tappable chips; beyond it the hero collapses to
    /// "{first} & N others" that opens the authors sheet. Matches Book Detail's inline limit.
    private let inlineAuthorLimit = 2

    var body: some View {
        WithObserver(id: activeSeriesId) { deps in
            let obs = makeObserver(deps)
            let looks = orderLooks ?? OrderLooks()
            obs.onLookEnded = { [destination] in looks.end(destination) }
            obs.open(seriesId: activeSeriesId, lookingAt: looks.orderId(for: destination))
            return obs
        } content: { observer in
            Group {
                if !observer.isLoading {
                    if let errorMessage = observer.error {
                        errorView(message: errorMessage)
                    } else {
                        content(observer: observer)
                    }
                } else {
                    loadingView
                }
            }
            .background(Color.luSurface)
            .navigationTitle(observer.seriesName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // Edit is the menu's only action, so a reader without Edit metadata gets no menu at all.
                if observer.editAccess.offersEditing {
                    ToolbarItem(placement: .topBarTrailing) {
                        Menu {
                            Button {
                                presentShellSheet(.seriesEdit(seriesId: activeSeriesId))
                            } label: {
                                Label(String(localized: "common.edit"), systemImage: "pencil")
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                                .accessibilityLabel(String(localized: "common.more_actions"))
                        }
                    }
                }
            }
            .sheet(isPresented: $showAuthors) {
                SeriesAuthorsSheet(
                    authors: observer.seriesAuthors,
                    onClose: { showAuthors = false }
                )
            }
            .sheet(
                isPresented: Binding(
                    get: { observer.addSubSeries.isVisible },
                    set: { if !$0 { observer.send(.dismissed) } }
                )
            ) {
                AddSubSeriesSheet(model: observer.addSubSeries, send: observer.send)
            }
            .sheet(
                isPresented: Binding(
                    get: { observer.making.form != nil },
                    set: { if !$0 { observer.dismissNewOrder() } }
                ),
                onDismiss: { observer.newOrderSheetClosed() }
            ) {
                NewReadingOrderSheet(
                    form: observer.making.form ?? NewOrderForm(isCreating: true),
                    seriesName: observer.seriesName,
                    hasSubSeries: observer.isGrouped,
                    onCreate: { observer.createOrder($0) },
                    onType: { observer.clearNewOrderError() },
                    onCancel: { observer.dismissNewOrder() }
                )
            }
            .sheet(
                item: Binding(get: { observer.openedPart }, set: { if $0 == nil { observer.closePart() } })
            ) { part in
                PartSheet(entryId: part.id, starter: observer.partStarter)
            }
            // An open sheet asks for itself.
            .asksBeforeLosingPlace(observer.partStarter, isHere: observer.openedPart == nil)
            .onChange(of: observer.orderToEdit) { _, orderId in
                guard let orderId else { return }
                observer.editorOpened()
                presentShellSheet(.readingOrderEdit(orderId: orderId))
            }
        }
    }

    // MARK: - Content

    @ViewBuilder
    private func content(observer: SeriesDetailObserver) -> some View {
        DetailColumnsReader { columns in
            switch columns {
            case .split(let railWidth): iPadLayout(observer: observer, railWidth: railWidth)
            case .stacked: iPhoneLayout(observer: observer)
            }
        }
    }

    private func iPhoneLayout(observer: SeriesDetailObserver) -> some View {
        List {
            Section {
                VStack(spacing: 0) {
                    heroSection(observer: observer)
                        .padding(.top, Spacing.m)
                    statStripSection(observer: observer)
                        .padding(.vertical, Spacing.l)
                    if let description = observer.seriesDescription, !description.isEmpty {
                        ExpandableText(
                            title: String(localized: "common.about"),
                            text: description,
                            lineLimit: 3
                        )
                        .padding(.horizontal)
                    }
                    continueButton(observer: observer)
                        .padding(.horizontal)
                        .padding(.top, Spacing.l)
                }
                .listRowInsets(EdgeInsets())
                .listRowBackground(Color.clear)
            }
            listSections(observer: observer)
        }
        .listStyle(.insetGrouped)
        .animation(reduceMotion ? nil : .default, value: observer.bookGroups)
        .animation(reduceMotion ? nil : .default, value: observer.order)
    }

    private func iPadLayout(observer: SeriesDetailObserver, railWidth: CGFloat) -> some View {
        HStack(alignment: .top, spacing: DetailColumns.gutter) {
            // Left column — hero + stats + CTA, scrolling on its own when it outgrows the window
            ScrollView {
                VStack(spacing: 0) {
                    heroSection(observer: observer)
                    statStripSection(observer: observer)
                        .padding(.vertical, Spacing.l)
                    if let description = observer.seriesDescription, !description.isEmpty {
                        ExpandableText(
                            title: String(localized: "common.about"),
                            text: description,
                            lineLimit: 3
                        )
                    }
                    continueButton(observer: observer)
                        .padding(.top, Spacing.l)
                }
                .padding(.vertical, Spacing.xl)
            }
            .frame(width: railWidth)
            // Right column — the books list
            List {
                listSections(observer: observer)
            }
            .listStyle(.insetGrouped)
            .animation(reduceMotion ? nil : .default, value: observer.bookGroups)
            .animation(reduceMotion ? nil : .default, value: observer.order)
            .contentMargins(.horizontal, 0, for: .scrollContent)
        }
        .padding(.horizontal, DetailColumns.margin)
    }

    // MARK: - Hero

    private func heroSection(observer: SeriesDetailObserver) -> some View {
        VStack(spacing: 8) {
            CoverStack(covers: observer.books.map(CoverArt.init(book:)), size: 150, peek: 34)
                .accessibilityHidden(true)
            if observer.ancestors.isEmpty {
                Text(String(localized: "series.eyebrow"))
                    .font(.caption.weight(.semibold))
                    .kerning(0.6)
                    .textCase(.uppercase)
                    .foregroundStyle(Color.luTint)
            } else {
                // The breadcrumb takes the eyebrow's place on a child series; each crumb pushes that
                // series, so Back still returns here.
                SeriesPathView(parts: SeriesPathModel.breadcrumb(observer.ancestors))
            }
            Text(observer.seriesName)
                .font(.title.bold())
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
            authorsLine(observer: observer)
            Text(observer.countLine)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .padding(.horizontal)
    }

    /// The series authors, mirroring Book Detail: up to `inlineAuthorLimit` tappable name chips, each
    /// linking to its contributor page; beyond that a tappable "{first} & N others" summary that opens
    /// the full authors sheet. Hidden when the series has no authors.
    @ViewBuilder
    private func authorsLine(observer: SeriesDetailObserver) -> some View {
        let authors = observer.seriesAuthors
        if authors.count > inlineAuthorLimit,
           let summary = collapsedContributorSummary(names: authors.map(\.name), limit: inlineAuthorLimit) {
            Button(action: { showAuthors = true }) {
                Text(summary)
                    .font(.callout)
                    .foregroundStyle(Color.luTint)
            }
            .buttonStyle(.plain)
            .accessibilityHint(Text(String(localized: "book.detail_credits_hint")))
        } else if !authors.isEmpty {
            FlowLayout(spacing: 0, alignment: .center) {
                ForEach(Array(authors.enumerated()), id: \.element.id) { index, author in
                    HStack(spacing: 0) {
                        if index > 0 {
                            Text(", ").foregroundStyle(Color.luTint)
                        }
                        NavigationLink(value: ContributorDestination(id: author.id)) {
                            Text(author.name).foregroundStyle(Color.luTint)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .font(.callout)
        }
    }

    // MARK: - Stat strip

    private func statStripSection(observer: SeriesDetailObserver) -> some View {
        StatStrip(stats: [
            .init(value: "\(observer.bookCount)", label: String(localized: "series.stat_books")),
            .init(value: "\(observer.finishedCount)", label: String(localized: "series.stat_finished")),
            .init(value: observer.totalDuration, label: String(localized: "series.stat_total"))
        ])
    }

    // MARK: - Continue CTA

    private func continueButton(observer: SeriesDetailObserver) -> some View {
        VStack(spacing: Spacing.xs) {
            Button(action: { observer.continueSeries() }) {
                ActionLabel(title: observer.continueButtonTitle, systemImage: "play.fill")
            }
            .prominentAction()
            .disabled(observer.books.isEmpty)
            // Where the book sits: "Mistborn Era 1 · Book 3", "Ultimate Read Order · Book 8".
            if let subtitle = observer.continueSubtitle {
                Text(subtitle)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
        }
    }

    // MARK: - List sections

    /// Sub-series (on a parent, or for an editor who may add the first), then the books.
    @ViewBuilder
    private func listSections(observer: SeriesDetailObserver) -> some View {
        if observer.isGrouped || observer.editAccess.offersEditing {
            subSeriesSection(observer: observer)
        }
        SeriesBooksSections(observer: observer)
    }

    private func subSeriesSection(observer: SeriesDetailObserver) -> some View {
        Section {
            ForEach(observer.childSeries) { card in
                ChildSeriesRow(card: card)
            }
            if observer.editAccess.offersEditing {
                // Editors only; needs the server, so it is disabled — not hidden — offline.
                Button { observer.send(.opened) } label: {
                    Label(String(localized: "series.add_subseries"), systemImage: "plus")
                }
                .disabled(!observer.editAccess.canAddSubSeriesNow)
            }
        } header: {
            SeriesSectionTitle(title: String(localized: "series.subseries"), total: observer.childSeries.count)
        }
    }

    // MARK: - Error

    private func errorView(message: String) -> some View {
        ContentUnavailableView {
            Label(String(localized: "common.error"), systemImage: "exclamationmark.triangle")
        } description: {
            Text(message)
        }
    }

    // MARK: - Loading

    private var loadingView: some View {
        LoadingStateView()
    }
}

#Preview {
    NavigationStack {
        SeriesDetailView(destination: SeriesDestination(id: "preview"))
    }
}
