import SwiftUI

/// Shared multi-select chrome for a book carousel card, mirroring the library grid's `bookCell`
/// (`BooksContent`) so Home + Discover behave identically: the cover shows a selection circle while
/// selecting, a tap toggles selection instead of navigating, and a long-press is the secondary entry
/// into selection mode.
///
/// Carousel cards each own a `BookCoverImage` + `NavigationLink`, so rather than re-roll the overlay
/// and tap-switch in every card, a card composes:
///   1. `.bookSelectionCircle(...)` on its cover image, and
///   2. `SelectableBookCard { card }` as its root, which chooses Button(toggle) vs.
///      NavigationLink(navigate)+long-press based on the screen-wide `BookSelectionObserver`.
///
/// `selection` is optional: when `nil` the card renders a plain `NavigationLink` and the chrome is a
/// no-op, so callers that don't participate in multi-select stay unchanged. A host that passes a
/// **non-nil** `selection` must also install `.bookSelectionChrome(selection)` (or otherwise surface a
/// Done exit) — the card can *enter* selection mode but has no way to leave it on its own.
struct SelectableBookCard<Label: View>: View {
    let bookId: String
    let selection: BookSelectionObserver?
    /// An Up Next card's reading order, as the series page to open: its menu offers Show Reading Order.
    var orderSeriesId: String?
    /// What Play in the menu does when the card is for a part of the book; nil plays the book.
    var onPlay: (() -> Void)?
    @ViewBuilder let label: () -> Label

    var body: some View {
        if let selection, selection.isSelecting {
            Button { selection.toggle(bookId) } label: { label() }
                .buttonStyle(.pressScaleCard)
        } else if let selection {
            // Plain value-based NavigationLink (a tap opens the book); a long-press opens the book's
            // context menu, whose last item enters selection. iOS arbitrates the long-press (menu)
            // against the link's tap, so a long-press release never also navigates. Mirrors the
            // library grid's `bookCell` (BooksContent).
            NavigationLink(value: BookDestination(id: bookId)) { label() }
                .buttonStyle(.pressScaleCard)
                .bookContextMenu(
                    bookId: bookId, selection: selection, orderSeriesId: orderSeriesId, onPlay: onPlay
                ) { label() }
        } else {
            NavigationLink(value: BookDestination(id: bookId)) { label() }
                .buttonStyle(.pressScaleCard)
                .bookContextMenu(
                    bookId: bookId, selection: nil, orderSeriesId: orderSeriesId, onPlay: onPlay
                ) { label() }
        }
    }
}

extension View {
    /// Makes a Home card one VoiceOver stop saying `label`. While selecting it says whether the book is selected, and
    /// drops the hint that a tap opens it.
    func bookCardStop(_ label: String, bookId: String, selection: BookSelectionObserver?) -> some View {
        let isSelecting = selection?.isSelecting == true
        let isSelected = isSelecting && selection?.isSelected(bookId) == true
        return accessibilityElement(children: .ignore)
            .accessibilityLabel(label)
            // VoiceOver speaks the trait as "Selected"; there is none for the opposite.
            .accessibilityValue(isSelecting && !isSelected ? String(localized: "common.not_selected") : "")
            .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
            .accessibilityHint(isSelecting ? "" : String(localized: "home.opens_book"))
    }

    /// Overlays the multi-select selection circle (top-leading, matching `BookCoverCard`) when the
    /// screen is selecting. A no-op when `selection` is nil or not in selection mode.
    func bookSelectionCircle(bookId: String, selection: BookSelectionObserver?) -> some View {
        overlay(alignment: .topLeading) {
            if let selection, selection.isSelecting {
                let isSelected = selection.isSelected(bookId)
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.system(size: 22)) // decorative fixed size
                    .symbolRenderingMode(.palette)
                    .foregroundStyle(
                        isSelected ? Color.luOnTint : .white,
                        isSelected ? Color.listenUpOrange : Color.black.opacity(0.35)
                    )
                    .padding(Spacing.xs)
                    .accessibilityLabel(Text(isSelected
                        ? String(localized: "common.selected")
                        : String(localized: "common.not_selected")))
            }
        }
    }
}
