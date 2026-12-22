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

    @Test func anotherActionsFailureIsNotAboutThePeople() async throws {
        let hosted = await host(Self.state(error: "It couldn't be renamed."))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: Self.everyoneIsAMember) != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Try again") == nil)
    }

    @Test func aFailedLoadOffersTryAgainAndClaimsNothing() async throws {
        var reloads = 0
        let hosted = await host(Self.state(userLoadFailed: true)) { reloads += 1 }
        defer { hosted.close() }
        #expect(hosted.stop(labelled: Self.everyoneIsAMember) == nil)
        #expect(hosted.stop(labelled: "Try again")?.isButton == true, "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Try again"))
        #expect(reloads == 1)
    }

    @Test func nobodyLeftToAddStillSaysSo() async throws {
        let hosted = await host(Self.state())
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

    private func host(
        _ state: AdminCollectionDetailUiStateReady, onReload: @escaping () -> Void = {}
    ) async -> HostedView {
        await HostedView(
            AddMemberSheet(
                ready: AdminCollectionDetailReadyModel(from: state),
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
        isSheetOpen: Bool = true, userLoadFailed: Bool = false, error: String? = nil,
        bookQuery: String = "", bookSearchFailed: Bool = false
    ) -> AdminCollectionDetailUiStateReady {
        AdminCollectionDetailUiStateReady(
            collection: Shared.Collection(
                id: "c1", name: "Favourites", ownerId: "u1", isInbox: false, isSystem: false,
                bookCount: 0, callerPermission: .Write, isOwner: true
            ),
            editedName: "Favourites", isSaving: false, saveSuccess: false, books: [], removingBookId: nil,
            error: error, shares: [], showAddMemberSheet: isSheetOpen, isSharing: false, removingShareUserId: nil,
            isLoadingUsers: false, availableUsers: [], userLoadFailed: userLoadFailed, showAddBooks: false,
            bookQuery: bookQuery, bookResults: [], isSearchingBooks: false, bookSearchFailed: bookSearchFailed
        )
    }
}
