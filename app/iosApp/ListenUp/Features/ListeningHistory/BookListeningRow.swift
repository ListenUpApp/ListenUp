import SwiftUI
import Shared

/// Observes `BookListeningViewModel`: what the listener's time with one book adds up to.
@Observable
final class BookListeningObserver {
    /// Nil for no row: never listened to, or not known yet.
    private(set) var totals: ListenedTotals?

    private let bridge = FlowBridge()

    init(viewModel: BookListeningViewModel) {
        bridge.own(viewModel)
        bridge.bind(viewModel.totals) { [weak self] totals in
            self?.totals = totals.map { ListenedTotals(from: $0) }
        }
    }
}

/// Book Detail's way into the book's own history. Nothing at all for a book never listened to.
struct BookListeningRow: View {
    let bookId: String

    var body: some View {
        WithObserver(id: bookId) {
            BookListeningObserver(viewModel: $0.createBookListeningViewModel(bookId: bookId))
        } content: { observer in
            if let totals = observer.totals {
                BookListeningLink(bookId: bookId, totals: totals)
            }
        }
    }
}

/// "Your Listening", "14 sittings · 7h 55m".
struct BookListeningLink: View {
    let bookId: String
    let totals: ListenedTotals

    var body: some View {
        NavigationLink(value: ListeningHistoryDestination(bookId: bookId)) {
            HStack(spacing: Spacing.s) {
                Image(systemName: "clock.arrow.circlepath")
                    .foregroundStyle(Color.luTintInk)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 1) {
                    Text(String(localized: "history.your_listening_ios"))
                    Text(HistoryText.totals(totals))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.tertiary)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, Spacing.s)
            .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, alignment: .leading)
            .background(Color.luFill, in: RoundedRectangle(cornerRadius: Radius.l))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
