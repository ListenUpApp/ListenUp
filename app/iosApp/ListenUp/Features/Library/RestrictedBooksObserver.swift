import SwiftUI
import Shared

/// Observes `RestrictedBooksViewModel`: the books an admin should see locked on every cover card.
/// Empty for anyone who is not an admin, so no card needs a role check. Published once, through the
/// environment, from `MainTabView`.
@Observable
final class RestrictedBooksObserver {
    private(set) var restrictedBookIds: Set<String> = []

    private let bridge = FlowBridge.endingWithProfile()

    init(viewModel: RestrictedBooksViewModel) {
        bridge.own(viewModel)
        bridge.bind(viewModel.restrictedBookIds) { [weak self] ids in self?.restrictedBookIds = Set(ids) }
    }

    /// Whether `bookId`'s cover wears the lock.
    func isRestricted(_ bookId: String) -> Bool {
        restrictedBookIds.contains(bookId)
    }
}

extension EnvironmentValues {
    /// The shell's restricted-book set; nil until `MainTabView` appears (and so, no locks).
    @Entry var restrictedBooks: RestrictedBooksObserver?
}
