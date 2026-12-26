import SwiftUI

/// Centered hero for the redesigned Book Detail screen.
///
/// Renders the cover, the book's series paths (one line per series, every name a link), the title, author line, a
/// tappable "Narrated by …" line, and the stats line ("45 hr 30 min · 2010 · Unabridged", omitting a
/// missing year). Interactive accents use the app's coral action tint.
///
/// Pure/presentational: it takes display values and navigates via value-typed routes
/// (`SeriesDestination`, `ContributorDestination`). The assembly screen wires it to
/// `BookDetailObserver`.
struct BookDetailHero: View {
    /// The book's cover-lookup fields, projected to a
    /// native value at the observer boundary so the hero never re-bridges the Kotlin object.
    let header: BookDetailHeaderModel?
    let title: String
    /// Optional book subtitle, shown under the title when present.
    let subtitle: String?
    /// One line per series — "Cosmere › Mistborn › Mistborn Era 1 #1". None for a standalone book.
    let seriesPaths: [BookSeriesPathItem]
    /// The book's place in each reading order you follow.
    var orderLines: [BookOrderLineItem] = []
    /// The other reading orders that hold the book, and whether their list is open.
    var otherOrders: [OtherOrderItem] = []
    var isOrderListOpen: Binding<Bool> = .constant(false)
    /// Tappable author chips; falls back to `author` text when empty.
    let authors: [CastMember]
    /// Plain authors string for the no-contributors fallback.
    let author: String
    /// Tappable narrator chips; falls back to `narratorsText` when empty.
    let narrators: [CastMember]
    /// Plain narrators string for the VoiceOver summary and the no-contributors fallback.
    let narratorsText: String
    /// An AI voice reads the book: the line says so, with nobody to open.
    var narratedByAi = false
    /// The length in hours and minutes ("45 hr 30 min"), see `durationText(ms:)`.
    let duration: String
    let year: Int?
    let isAbridged: Bool
    /// Opens the Cast & Credits sheet when a category collapses past the inline limit.
    let onOpenCast: () -> Void
    /// Reports where the title's bottom edge sits in the scroll view, so the screen can show the book's title in
    /// the navigation bar once the hero title has scrolled under it (HIG, Toolbars).
    var onTitleMaxY: (CGFloat) -> Void = { _ in }

    /// Paths the reader has unfolded with "…".
    @State private var expandedPaths: Set<String> = []

    private let inlineContributorLimit = 2
    private let coverSize: CGFloat = 220

    var body: some View {
        VStack(spacing: 0) {
            cover

            // Outside the combined summary below, so each crumb stays its own VoiceOver link.
            if !seriesPaths.isEmpty {
                seriesPathLines
                    .padding(.top, Spacing.m)
            }
            BookOrderLines(lines: orderLines, otherOrders: otherOrders, isListOpen: isOrderListOpen)

            summary
        }
        .frame(maxWidth: .infinity)
    }

    private var summary: some View {
        VStack(spacing: 0) {
            Text(title)
                .font(.title.bold())
                .multilineTextAlignment(.center)
                .padding(.top, Spacing.s)
                .onGeometryChange(for: CGFloat.self) { $0.frame(in: .scrollView).maxY } action: { onTitleMaxY($0) }

            if let subtitle, !subtitle.isEmpty {
                Text(subtitle)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.top, Spacing.xxs)
            }

            authorsLine
                .padding(.top, Spacing.xs)

            narratorsLine
                .padding(.top, 2)

            if !duration.isEmpty {
                Text(Self.statsLine(duration: duration, year: year, isAbridged: isAbridged))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .padding(.top, Spacing.xs)
            }
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(accessibilitySummary)
    }

    // MARK: - Cover

    private var cover: some View {
        ZStack {
            // A soft halo of the cover's own colours, contained directly behind the crisp cover.
            CoverGlow(
                bookId: header?.coverBookId,
                coverPath: header?.coverPath,
                coverHash: header?.coverHash,
                size: coverSize
            )

            BookCoverImage(
                bookId: header?.coverBookId,
                coverPath: header?.coverPath,
                coverHash: header?.coverHash
            )
                .frame(width: coverSize, height: coverSize)
                .clipShape(RoundedRectangle(cornerRadius: Radius.xl, style: .continuous))
        }
        .accessibilityHidden(true)
    }

    // MARK: - Series paths

    /// Stacked, one per series; each wraps only at its separators and never truncates a name.
    private var seriesPathLines: some View {
        VStack(spacing: 0) {
            ForEach(seriesPaths) { path in
                SeriesPathView(
                    parts: path.parts(expanded: expandedPaths.contains(path.id)),
                    onExpand: { expandedPaths.insert(path.id) }
                )
            }
        }
    }

    // MARK: - Authors

    @ViewBuilder
    private var authorsLine: some View {
        if authors.count > inlineContributorLimit,
           let summary = collapsedContributorSummary(names: authors.map(\.name), limit: inlineContributorLimit) {
            collapsedLine(prefix: nil, summary: summary)
                .font(.callout)
        } else if !authors.isEmpty {
            contributorChips(prefix: nil, contributors: authors)
                .font(.callout)
        } else if !author.isEmpty {
            Text(author)
                .font(.callout)
                .multilineTextAlignment(.center)
        }
    }

    // MARK: - Narrators

    @ViewBuilder
    private var narratorsLine: some View {
        if narratedByAi {
            Text(String(localized: "book.narrated_by_ai"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        } else if narrators.count > inlineContributorLimit,
           let summary = collapsedContributorSummary(names: narrators.map(\.name), limit: inlineContributorLimit) {
            collapsedLine(prefix: String(localized: "book.detail_narrated_by_prefix"), summary: summary)
                .font(.subheadline)
        } else if !narrators.isEmpty {
            contributorChips(
                prefix: String(localized: "book.detail_narrated_by_prefix"),
                contributors: narrators
            )
            .font(.subheadline)
        } else if !narratorsText.isEmpty {
            Text(String(localized: .bookDetailNarratedByValue(narratorsText)))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
    }

    /// A centered, tappable "{prefix}{first} & N others" line that opens the Cast sheet
    /// when a category has more contributors than the inline limit.
    private func collapsedLine(prefix: String?, summary: String) -> some View {
        var line = AttributedString()
        if let prefix {
            var prefixRun = AttributedString(prefix)
            prefixRun.foregroundColor = .secondary
            line += prefixRun
        }
        var summaryRun = AttributedString(summary)
        summaryRun.foregroundColor = .listenUpOrange
        line += summaryRun
        return Button(action: onOpenCast) {
            Text(line)
        }
        .buttonStyle(.plain)
        .multilineTextAlignment(.center)
        .accessibilityHint(Text(String(localized: "book.detail_credits_hint")))
    }

    /// A centered, wrapping run of tappable contributor names (each links to its detail),
    /// optionally led by a secondary `prefix` (e.g. "Narrated by "). Centering comes from
    /// `FlowLayout(alignment: .center)` — `.multilineTextAlignment` does not affect a custom layout.
    @ViewBuilder
    private func contributorChips(prefix: String?, contributors: [CastMember]) -> some View {
        FlowLayout(spacing: 0, alignment: .center) {
            if let prefix {
                Text(prefix).foregroundStyle(.secondary)
            }
            ForEach(Array(contributors.enumerated()), id: \.element.id) { index, contributor in
                HStack(spacing: 0) {
                    if index > 0 {
                        Text(", ").foregroundStyle(Color.listenUpOrange)
                    }
                    NavigationLink(value: ContributorDestination(id: contributor.id)) {
                        Text(contributor.name).foregroundStyle(Color.listenUpOrange)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    // MARK: - Stats line

    /// "45 hr 30 min · 2010 · Unabridged". The chapter count lives with the chapters.
    static func statsLine(duration: String, year: Int?, isAbridged: Bool) -> String {
        var parts = [duration]
        if let year { parts.append(String(year)) }
        parts.append(isAbridged
            ? String(localized: "book.detail_abridged")
            : String(localized: "book.detail_unabridged"))
        return parts.joined(separator: " · ")
    }

    /// "45 hr 30 min" in the reader's locale; empty for an unknown length.
    static func durationText(ms: Int64) -> String {
        guard ms > 0 else { return "" }
        return Duration.milliseconds(ms).formatted(.units(allowed: [.hours, .minutes], width: .abbreviated))
    }

    // MARK: - Accessibility

    /// "Narrated by Kate Reading" or "Narrated by AI" in the spoken summary; nil when nobody is known to read it.
    static func narratedBy(_ narrators: String, narratedByAi: Bool) -> String? {
        if narratedByAi { return String(localized: "book.narrated_by_ai") }
        return narrators.isEmpty ? nil : String(localized: .bookDetailNarratedByValue(narrators))
    }

    private var accessibilitySummary: String {
        var parts: [String] = [title]
        if let subtitle, !subtitle.isEmpty { parts.append(subtitle) }
        if !author.isEmpty { parts.append(author) }
        if let narratedBy = Self.narratedBy(narratorsText, narratedByAi: narratedByAi) { parts.append(narratedBy) }
        return parts.joined(separator: ", ")
    }
}

// MARK: - Preview

#Preview("Hero") {
    // `header` is nil so no cover loads, and the narrator chips fall back to the plain
    // text path.
    ScrollView {
        VStack(spacing: 40) {
            BookDetailHero(
                header: nil,
                title: "A Game of Thrones",
                subtitle: "A Song of Ice and Fire, Book One",
                seriesPaths: [
                    BookSeriesPathItem(
                        seriesId: "s", seriesName: "A Song of Ice and Fire", sequence: "1", ancestors: []
                    )
                ],
                authors: [],
                author: "George R.R. Martin",
                narrators: [],
                narratorsText: "Roy Dotrice",
                duration: "33 hr 50 min",
                year: 2003,
                isAbridged: false,
                onOpenCast: {}
            )

            BookDetailHero(
                header: nil,
                title: "The Way of Kings",
                subtitle: nil,
                seriesPaths: [],
                authors: [],
                author: "Brandon Sanderson",
                narrators: [],
                narratorsText: "Kate Reading, Michael Kramer",
                duration: "45 hr 30 min",
                year: nil,
                isAbridged: true,
                onOpenCast: {}
            )
        }
        .padding()
    }
}
