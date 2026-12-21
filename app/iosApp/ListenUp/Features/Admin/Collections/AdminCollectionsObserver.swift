import Foundation
import Shared

/// Observes `AdminCollectionsViewModel` — flattens the sealed `AdminCollectionsUiState`
/// into a SwiftUI-native `AdminCollectionsPhase` and surfaces collection rows as pre-mapped
/// Swift models.
///
/// Actions (`createCollection`, `deleteCollection`, `clearCreateSuccess`)
/// forward directly to the Kotlin VM. The observer never owns business logic.
@Observable
final class AdminCollectionsObserver {
    // MARK: - State

    private(set) var phase: AdminCollectionsPhase = .loading

    // MARK: - Dependencies

    private let viewModel: AdminCollectionsViewModel
    private let bridge = FlowBridge()

    // MARK: - Init

    init(viewModel: AdminCollectionsViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
    }

    // MARK: - Actions

    func createCollection(name: String) { viewModel.createCollection(name: name) }
    func deleteCollection(collectionId: String) { viewModel.deleteCollection(collectionId: collectionId) }
    /// Re-runs the load after it failed; the ViewModel ignores it in any other state.
    func retry() { viewModel.retry() }
    func clearCreateSuccess() { viewModel.clearCreateSuccess() }

    // MARK: - State mapping

    private func apply(_ state: AdminCollectionsUiState) {
        switch state.sealedType() {
        case .loading:
            phase = .loading
        case .ready(let readyType):
            let ready = readyType.value
            phase = .ready(AdminCollectionsReadyModel(from: ready))
            // Already on screen: the shared error bus reaches `GlobalErrorObserver`'s alert.
            if ready.error != nil { viewModel.clearError() }
        case .error(let errType):
            let err = errType.value
            phase = .error(err.message)
        }
    }
}

// MARK: - Phase

/// Flattened collections list state for a SwiftUI `switch`.
enum AdminCollectionsPhase {
    case loading
    case ready(AdminCollectionsReadyModel)
    case error(String)
}

// MARK: - Ready model

struct AdminCollectionsReadyModel {
    let collections: [CollectionRowModel]
    let isCreating: Bool
    let createSuccess: Bool
    let deletingCollectionId: String?

    init(from ready: AdminCollectionsUiStateReady) {
        self.collections = Array(ready.collections).map(CollectionRowModel.init(from:))
        self.isCreating = ready.isCreating
        self.createSuccess = ready.createSuccess
        self.deletingCollectionId = ready.deletingCollectionId
    }
}

// MARK: - Row model

struct CollectionRowModel: Identifiable {
    let id: String
    let name: String
    let bookCount: Int
    /// The server owns this collection — the library's inbox, or its all-books collection. It
    /// refuses to rename or delete one, so the UI must not offer to.
    let isSystem: Bool

    init(from collection: Collection) {
        self.id = collection.id
        self.name = collection.name
        self.bookCount = Int(collection.bookCount)
        self.isSystem = collection.isSystem
    }
}
