import Foundation
import Shared

/// Observes `AdminCollectionDetailViewModel` — flattens the sealed
/// `AdminCollectionDetailUiState` into a SwiftUI-native `AdminCollectionDetailPhase`
/// with pre-mapped Swift row models.
///
/// Actions (`updateName`, `saveName`, `removeBook`, `shareWithUser`, `revokeShare`,
/// `showAddMemberSheet`, `hideAddMemberSheet`, `loadUsersForSharing`, `clearError`,
/// `clearSaveSuccess`) forward directly to the Kotlin VM.
@Observable
final class AdminCollectionDetailObserver {
    // MARK: - State

    private(set) var phase: AdminCollectionDetailPhase = .loading
    /// The people to share with couldn't be loaded. Remembered here, because the state's error is cleared on arrival.
    private(set) var hasUserLoadFailed = false

    // MARK: - Dependencies

    private let viewModel: AdminCollectionDetailViewModel
    private let bridge = FlowBridge()

    // MARK: - Init

    init(viewModel: AdminCollectionDetailViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
    }

    // MARK: - Actions

    func updateName(_ name: String) { viewModel.updateName(name: name) }
    func saveName() { viewModel.saveName() }
    func removeBook(bookId: String) { viewModel.removeBook(bookId: bookId) }
    func shareWithUser(userId: String) { viewModel.shareWithUser(userId: userId) }
    func revokeShare(userId: String) { viewModel.revokeShare(userId: userId) }
    /// Opens the sheet, which loads the people too.
    func showAddMemberSheet() { viewModel.showAddMemberSheet() }
    func hideAddMemberSheet() { viewModel.hideAddMemberSheet() }
    func loadUsersForSharing() { viewModel.loadUsersForSharing() }
    func openAddBooks() { viewModel.openAddBooks() }
    func closeAddBooks() { viewModel.closeAddBooks() }
    func onBookQueryChange(_ query: String) { viewModel.onBookQueryChange(query: query) }
    func addBookFromSearch(bookId: String) { viewModel.addBookFromSearch(bookId: bookId) }
    func clearError() { viewModel.clearError() }
    /// Re-runs the load after it failed; the ViewModel ignores it in any other state.
    func retry() { viewModel.retry() }
    func clearSaveSuccess() { viewModel.clearSaveSuccess() }

    // MARK: - State mapping

    func apply(_ state: AdminCollectionDetailUiState) {
        switch state.sealedType() {
        case .loading:
            phase = .loading
        case .ready(let readyType):
            let ready = readyType.value
            var model = AdminCollectionDetailReadyModel(from: ready)
            if model.isLoadingUsers { hasUserLoadFailed = false }
            // While the sheet is open only loading its people can fail. Already on screen: the shared error bus
            // reaches `GlobalErrorObserver`'s alert.
            if model.showAddMemberSheet, model.error != nil {
                hasUserLoadFailed = true
                model.error = nil
                viewModel.clearError()
            }
            phase = .ready(model)
        case .error(let errType):
            let err = errType.value
            phase = .error(err.message)
        }
    }
}

// MARK: - Phase

/// Flattened collection detail state for a SwiftUI `switch`.
enum AdminCollectionDetailPhase {
    case loading
    case ready(AdminCollectionDetailReadyModel)
    case error(String)
}

// MARK: - Ready model

struct AdminCollectionDetailReadyModel {
    let collectionId: String
    let collectionName: String
    /// The server owns this collection. It refuses to rename it or change what is in it,
    /// so neither is offered — see `AdminCollectionDetailView`.
    let isSystem: Bool
    let editedName: String
    let isDirty: Bool
    let isSaving: Bool
    let saveSuccess: Bool
    let books: [CollectionBookRowModel]
    let removingBookId: String?
    let shares: [CollectionShareRowModel]
    let showAddMemberSheet: Bool
    let isSharing: Bool
    let removingShareUserId: String?
    let isLoadingUsers: Bool
    let availableUsers: [AvailableUserModel]
    let showAddBooks: Bool
    let bookQuery: String
    let bookResults: [BookSearchResultModel]
    let isSearchingBooks: Bool
    let bookSearchFailed: Bool
    var error: String?

    init(from ready: AdminCollectionDetailUiStateReady) {
        self.collectionId = ready.collection.id
        self.collectionName = ready.collection.name
        self.isSystem = ready.collection.isSystem
        self.editedName = ready.editedName
        self.isDirty = ready.isDirty
        self.isSaving = ready.isSaving
        self.saveSuccess = ready.saveSuccess
        self.books = Array(ready.books).map(CollectionBookRowModel.init(from:))
        self.removingBookId = ready.removingBookId
        self.shares = Array(ready.shares).map(CollectionShareRowModel.init(from:))
        self.showAddMemberSheet = ready.showAddMemberSheet
        self.isSharing = ready.isSharing
        self.removingShareUserId = ready.removingShareUserId
        self.isLoadingUsers = ready.isLoadingUsers
        self.availableUsers = Array(ready.availableUsers).map(AvailableUserModel.init(from:))
        self.showAddBooks = ready.showAddBooks
        self.bookQuery = ready.bookQuery
        self.bookResults = Array(ready.bookResults).map(BookSearchResultModel.init(from:))
        self.isSearchingBooks = ready.isSearchingBooks
        self.bookSearchFailed = ready.bookSearchFailed
        self.error = ready.error
    }
}

// MARK: - Row models

struct CollectionBookRowModel: Identifiable {
    let id: String
    let title: String
    let author: String?
    let coverPath: String?
    let coverHash: String?

    init(from book: CollectionBookItem) {
        self.id = book.id
        self.title = book.title
        self.author = book.author
        self.coverPath = book.coverPath
        self.coverHash = book.coverHash
    }
}

/// A book search hit shown in the add-books sheet. Native mapping of the shared `SearchHit`, off
/// the ForEach diff path (see iOS charter: never feed bridged Kotlin objects into a `ForEach`).
struct BookSearchResultModel: Identifiable {
    let id: String
    let title: String
    let author: String?

    init(from hit: SearchHit) {
        self.id = hit.id
        self.title = hit.name
        self.author = hit.author
    }
}

struct CollectionShareRowModel: Identifiable {
    let id: String
    let userId: String
    let displayName: String
    let permission: String

    init(from share: CollectionShareItem) {
        self.id = share.id
        self.userId = share.userId
        // Resolved in the shared VM from the public_profiles mirror; falls back to the id until synced.
        self.displayName = share.displayName
        self.permission = share.permission
    }
}

struct AvailableUserModel: Identifiable {
    let id: String
    let displayName: String
    let email: String
    let isRoot: Bool

    init(from user: AdminUserInfo) {
        self.id = user.id
        self.displayName = user.displayableName
        self.email = user.email
        self.isRoot = user.isRoot
    }
}
