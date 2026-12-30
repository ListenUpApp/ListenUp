import SwiftUI

/// "Continue Listening ›": the next book in each reading order you follow, then every book in progress, in one row.
/// The heading opens the Library's Books filtered to In Progress. The row scrolls on iPhone and is one line of
/// width-driven columns on iPad.
struct ContinueListeningSection: View {
    let upNext: [UpNextItem]
    let items: [ContinueItem]
    let layout: HomeLayout
    let selection: BookSelectionObserver?
    let onOpenInProgress: () -> Void
    let onPlayPart: (UpNextItem) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            heading
                .padding(.horizontal, layout.margin)

            switch layout.rail {
            case .scrolling(let cardWidth):
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: 12) {
                        cards(upNext: upNext[...], items: items[...], width: cardWidth)
                    }
                    .padding(.horizontal, layout.margin)
                }
            case .row(let columns):
                let first = layout.upNextPlaces(upNext: upNext.count, inProgress: items.count)
                HStack(alignment: .top, spacing: HomeLayout.rowGap) {
                    cards(upNext: upNext.prefix(first), items: items.prefix(columns - first), width: nil)
                    ForEach(0..<max(0, columns - first - items.count), id: \.self) { _ in
                        Color.clear.frame(maxWidth: .infinity)
                    }
                }
                .padding(.horizontal, layout.margin)
            }
        }
    }

    private var heading: some View {
        Button(action: onOpenInProgress) {
            HStack(spacing: 4) {
                Text(String(localized: "home.continue_listening_ios"))
                    .font(.title3.weight(.semibold))
                Image(systemName: "chevron.right")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .frame(minHeight: 44)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(.isHeader)
    }

    /// `width` is a rail card's, or nil to fill a column.
    @ViewBuilder
    private func cards(upNext: ArraySlice<UpNextItem>, items: ArraySlice<ContinueItem>, width: CGFloat?) -> some View {
        ForEach(upNext) { item in
            UpNextCardView(item: item, width: width, selection: selection, onPlayPart: onPlayPart)
        }
        ForEach(items) { item in
            ContinueCard(item: item, width: width, showsNarrator: width == nil, selection: selection)
        }
    }
}
