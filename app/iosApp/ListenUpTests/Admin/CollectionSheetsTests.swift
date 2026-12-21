import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

/// A collection's Add member and Add books sheets when their request fails: no claim about people or books, a way to
/// try again, and the reason left to the shared alert.
@Suite("Collection sheets", .serialized)
struct CollectionSheetsTests {
    private static let everyoneIsAMember = "All users are already members of this collection"
    private static let failed = state(error: "The server didn't answer.")

    @Test func peopleThatCouldNotBeLoadedAreRemembered() throws {
        let observer = makeObserver()
        observer.apply(Self.state(isLoadingUsers: true))
        #expect(!observer.hasUserLoadFailed)

        observer.apply(Self.failed)
        #expect(observer.hasUserLoadFailed)
        #expect(try ready(observer).error == nil, "the shared alert says why, and nothing repeats it")

        observer.apply(Self.state())
        #expect(observer.hasUserLoadFailed, "clearing the error loads nobody")

        observer.apply(Self.state(isLoadingUsers: true))
        observer.apply(Self.state())
        #expect(!observer.hasUserLoadFailed)
    }

    @Test func anErrorWhileTheSheetIsClosedIsNotAboutThePeople() throws {
        let observer = makeObserver()
        observer.apply(Self.state(isSheetOpen: false, error: "It couldn't be renamed."))
        #expect(!observer.hasUserLoadFailed)
        #expect(try ready(observer).error == "It couldn't be renamed.")
    }

    @Test func aFailedLoadOffersTryAgainAndClaimsNothing() async throws {
        var reloads = 0
        let hosted = await host(Self.failed, hasLoadFailed: true) { reloads += 1 }
        defer { hosted.close() }
        #expect(hosted.stop(labelled: Self.everyoneIsAMember) == nil)
        #expect(hosted.stop(labelled: "Try again")?.isButton == true, "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Try again"))
        #expect(reloads == 1)
    }

    @Test func nobodyLeftToAddStillSaysSo() async throws {
        let hosted = await host(Self.state(), hasLoadFailed: false)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: Self.everyoneIsAMember) != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Try again") == nil)
    }

    @Test func aFailedBookSearchOffersToSearchAgain() async throws {
        var searches: [String] = []
        let failed = Self.state(isSheetOpen: false, bookQuery: "mistborn", bookSearchFailed: true)
        let hosted = await hostBooks(failed) { searches.append($0) }
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Try again"))
        #expect(searches.contains("mistborn"))
    }

    @Test func aSearchNotYetMadeInvitesOne() async throws {
        let hosted = await hostBooks(Self.state(isSheetOpen: false))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Try again") == nil, "\(hosted.tree)")
    }

    // MARK: - Fixtures

    private func makeObserver() -> AdminCollectionDetailObserver {
        AdminCollectionDetailObserver(
            viewModel: Dependencies.shared.createAdminCollectionDetailViewModel(collectionId: "no-such-collection")
        )
    }

    private func ready(_ observer: AdminCollectionDetailObserver) throws -> AdminCollectionDetailReadyModel {
        guard case .ready(let model) = observer.phase else { throw NotReady() }
        return model
    }

    private struct NotReady: Error {}

    private func host(
        _ state: AdminCollectionDetailUiStateReady, hasLoadFailed: Bool, onReload: @escaping () -> Void = {}
    ) async -> HostedView {
        await HostedView(
            AddMemberSheet(
                ready: AdminCollectionDetailReadyModel(from: state),
                hasLoadFailed: hasLoadFailed,
                onReload: onReload,
                onSelect: { _ in },
                onCancel: {}
            ),
            size: CGSize(width: 393, height: 852)
        )
    }

    private func hostBooks(
        _ state: AdminCollectionDetailUiStateReady, onSearch: @escaping (String) -> Void = { _ in }
    ) async -> HostedView {
        await HostedView(
            AddBooksToCollectionSheet(
                ready: AdminCollectionDetailReadyModel(from: state),
                onSearch: onSearch,
                onSelect: { _ in },
                onClose: {}
            ),
            size: CGSize(width: 393, height: 852)
        )
    }

    private static func state(
        isSheetOpen: Bool = true, isLoadingUsers: Bool = false, error: String? = nil,
        bookQuery: String = "", bookSearchFailed: Bool = false
    ) -> AdminCollectionDetailUiStateReady {
        AdminCollectionDetailUiStateReady(
            collection: Shared.Collection(
                id: "c1", name: "Favourites", ownerId: "u1", isInbox: false, isSystem: false,
                bookCount: 0, callerPermission: .Write, isOwner: true
            ),
            editedName: "Favourites", isSaving: false, saveSuccess: false, books: [], removingBookId: nil,
            error: error, shares: [], showAddMemberSheet: isSheetOpen, isSharing: false, removingShareUserId: nil,
            isLoadingUsers: isLoadingUsers, availableUsers: [], showAddBooks: false, bookQuery: bookQuery,
            bookResults: [], isSearchingBooks: false, bookSearchFailed: bookSearchFailed
        )
    }
}
