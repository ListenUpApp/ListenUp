import CoreGraphics
import Shared
import Testing
@testable import ListenUp

/// Home runs the width it is given (iosApp rule 12) and keeps one section order (spec §2.1, §3.4).
@Suite("Home layout")
struct HomeLayoutTests {
    @Test func phonesAndNarrowSplitViewsAreOneColumnWithAScrollingRail() {
        for width: CGFloat in [375, 390, 440, 683] {
            let layout = HomeLayout.forWidth(width)
            #expect(layout.arrangement == .column, "width \(width)")
            #expect(layout.rail == .scrolling(cardWidth: 150), "width \(width)")
        }
    }

    @Test func anIPadWithItsSidebarIsWideWithStatsFirst() {
        // 1180pt iPad, 320pt sidebar: ~860pt of content (board Home-iPad).
        #expect(HomeLayout.forWidth(860).arrangement == .wide(statsWidth: 380))
        #expect(HomeLayout.forWidth(720).arrangement == .wide(statsWidth: 380))
    }

    @Test func theWideRailIsOneRowWhoseColumnsFlowWithTheWidth() {
        #expect(HomeLayout.forWidth(834).rail == .row(columns: 4))
        #expect(HomeLayout.forWidth(1032).rail == .row(columns: 5))
        #expect(HomeLayout.forWidth(1376).rail == .row(columns: 5))
    }

    @Test func marginsWidenOnceThereIsRoom() {
        #expect(HomeLayout.forWidth(390).margin == 20)
        #expect(HomeLayout.forWidth(1032).margin == 32)
    }

    /// Three cards must not push out the book in the player; a rail that scrolls shows them all.
    @Test func upNextLeavesAPlaceForABookInProgressInAFixedRow() {
        let row = HomeLayout(arrangement: .wide(statsWidth: 380), margin: 32, rail: .row(columns: 3))
        #expect(row.upNextPlaces(upNext: 3, inProgress: 1) == 2)
        #expect(row.upNextPlaces(upNext: 3, inProgress: 0) == 3)
        #expect(HomeLayout.forWidth(390).upNextPlaces(upNext: 3, inProgress: 1) == 3)
    }

    // MARK: - Section order: the shared rule, mapped (built from real Kotlin slots, never Swift ones)

    private func order(
        _ slot: HomeSlot,
        inProgressRow: Bool,
        isWide: Bool = false,
        offline: Bool = false,
        failed: Bool = false,
        strip: Bool = false
    ) -> [ListenUp.HomeBlock] {
        ListenUp.HomeBlock.order(
            slot: slot,
            isOffline: offline,
            continueListeningFailed: failed,
            showsStrip: strip,
            hasInProgressRow: inProgressRow,
            isWide: isWide
        )
    }

    @Test func theSharedOrderMapsToTheNativeBlocks() {
        #expect(order(HomeSlotAbsent.shared, inProgressRow: true) == [.continueListening, .stats, .shelves])
        #expect(order(HomeSlotAbsent.shared, inProgressRow: false) == [.stats, .shelves])
        #expect(
            order(HomeSlotAbsent.shared, inProgressRow: true, isWide: true)
                == [.continueListening, .statsBesideShelves]
        )
        #expect(
            order(HomeSlotFirstSync.shared, inProgressRow: false, strip: true)
                == [.firstSyncStrip, .firstSync, .stats, .shelves]
        )
        #expect(
            order(HomeSlotNothingInProgress(candidate: nil), inProgressRow: false)
                == [.nothingInProgress, .stats, .shelves]
        )
        #expect(
            order(HomeSlotNewListener(covers: []), inProgressRow: false)
                == [.welcome, .stats, .shelves]
        )
        #expect(
            order(HomeSlotAbsent.shared, inProgressRow: false, offline: true, failed: true)
                == [.offline, .continueListeningFailed, .stats, .shelves]
        )
    }

    @Test func aWideWindowPutsEverySlotBesideTheStats() {
        for slot in [HomeSlotFirstSync.shared as HomeSlot, HomeSlotNothingInProgress(candidate: nil)] {
            #expect(order(slot, inProgressRow: true, isWide: true).first == .slotBesideStats)
        }
    }
}
