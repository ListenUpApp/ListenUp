import Foundation
import Shared
import Testing
@testable import ListenUp

/// What an option says when the connected server can't do it, and that the shared answer reaches Swift whole.
@Suite("Options a server is too old for")
struct OptionAvailabilityTests {
    private func old(needed: String? = "0.9.21", isAdmin: Bool = true) -> OptionAvailability {
        .needsNewerServer(needed: needed, running: "0.9.1", isAdmin: isAdmin)
    }

    @Test func theSharedAnswerBecomesANativeOne() {
        let needs = FeatureAvailabilityNeedsNewerServer(neededVersion: "0.9.21", serverVersion: "0.9.1", isAdmin: true)
        #expect(OptionAvailability(FeatureAvailabilityAvailable.shared) == .available)
        #expect(OptionAvailability(needs) == old())
        #expect(OptionAvailability(FeatureAvailabilityServerUnknown.shared) == .serverUnknown)
    }

    @Test func onlyAWorkingOptionHasNoReason() {
        #expect(OptionAvailability.available.reason == nil)
        #expect(old().reason == "Needs ListenUp server 0.9.21 or newer")
        #expect(old(needed: nil).reason == "Needs a newer ListenUp server")
        #expect(OptionAvailability.serverUnknown.reason == "Connect to your server to change this")
    }

    @Test func anAdminIsToldToUpdateTheServer() throws {
        let words = try #require(ServerSupportExplanation(.label("Bedtime"), old()))
        #expect(words.title == "Bedtime needs a newer server")
        #expect(words.paragraphs == [
            "This server runs ListenUp 0.9.1. Bedtime needs 0.9.21 or newer.",
            "Update ListenUp on the server to use Bedtime."
        ])
    }

    @Test func aMemberIsToldWhomToAsk() throws {
        let words = try #require(ServerSupportExplanation(.label("Bedtime"), old(needed: nil, isAdmin: false)))
        #expect(words.paragraphs == [
            "This server runs ListenUp 0.9.1. Bedtime needs a newer version.",
            "Ask the person who runs your server to update it."
        ])
    }

    /// Plural, so the sentences are their own: "Part and book titles needs" is what a shared one would say.
    @Test func partAndBookTitlesHaveTheirOwnSentences() throws {
        let words = try #require(ServerSupportExplanation(.partAndBookTitles, old()))
        #expect(words.title == "Part and book titles need a newer server")
        #expect(words.paragraphs == [
            "This server runs ListenUp 0.9.1. Part and book titles need 0.9.21 or newer.",
            "Update ListenUp on the server to use them."
        ])
    }

    @Test func signingInADeviceIsSomethingToDo() throws {
        let words = try #require(ServerSupportExplanation(.signingInDevices, old()))
        #expect(words.title == "Signing in a device needs a newer server")
        #expect(words.paragraphs == [
            "This server runs ListenUp 0.9.1. Signing in a device needs 0.9.21 or newer.",
            "Update ListenUp on the server to sign in devices."
        ])
    }

    @Test func markingABookAsNarratedByAiIsSomethingToDo() throws {
        let words = try #require(ServerSupportExplanation(.markingAiNarration, old()))
        #expect(words.title == "Marking a book as narrated by AI needs a newer server")
        #expect(words.paragraphs.last == "Update ListenUp on the server to mark books as narrated by AI.")
    }

    @Test func addingToAnOrderIsSomethingToDoToo() throws {
        let old = OptionAvailability.needsNewerServer(needed: "0.9.22", running: "0.9.21", isAdmin: true)
        let part = try #require(ServerSupportExplanation(.addingPartOfBook, old))
        #expect(part.title == "Adding part of a book needs a newer server")
        #expect(part.paragraphs.last == "Update ListenUp on the server to add parts of books.")
        let outside = try #require(ServerSupportExplanation(.addingOutsideBooks, old))
        #expect(outside.title == "Adding books from outside the series needs a newer server")
        #expect(outside.paragraphs.last
            == "Update ListenUp on the server to add books from outside the series.")
    }

    @Test func mergingByHandIsSomethingToDo() throws {
        let old = OptionAvailability.needsNewerServer(needed: nil, running: "0.9.21", isAdmin: true)
        let words = try #require(ServerSupportExplanation(.mergingByHand, old))
        #expect(words.title == "Merging by hand needs a newer server")
        #expect(words.paragraphs == [
            "This server runs ListenUp 0.9.21. Merging by hand needs a newer version.",
            "Update ListenUp on the server to use merging by hand."
        ])
    }

    /// "Add Books needs a newer server" would read as a command gone wrong.
    @Test func theWaysToEditAReadingOrderShareAName() throws {
        let words = try #require(ServerSupportExplanation(.readingOrderEditing, old()))
        #expect(words.title == "Reading order editing needs a newer server")
        #expect(words.paragraphs == [
            "This server runs ListenUp 0.9.1. Reading order editing needs 0.9.21 or newer.",
            "Update ListenUp on the server to use Reading order editing."
        ])
    }

    @Test func aServerNeverReachedIsNotCalledOld() throws {
        let words = try #require(ServerSupportExplanation(.label("Bedtime"), .serverUnknown))
        #expect(words.title == "Connect to your server")
        #expect(words.paragraphs.count == 1)
    }

    @Test func aWorkingOptionHasNothingToExplain() {
        #expect(ServerSupportExplanation(.label("Bedtime"), .available) == nil)
    }

    // MARK: - Photos

    private func framing(_ availability: OptionAvailability) -> PhotoFraming {
        PhotoFraming(availability: availability, onFramed: { _, _ in }, adjust: nil)
    }

    @Test func aPickSkipsMoveAndScaleWhereNoFrameIsKept() {
        let photo = Data([1, 2, 3])
        #expect(framing(.available).step(afterPicking: photo) == .frame)
        #expect(framing(old()).step(afterPicking: photo) == .handUp(photo))
        #expect(framing(.serverUnknown).step(afterPicking: photo) == .handUp(photo))
    }

    /// Move and Scale is what says "Couldn't open this photo"; without it the pick would vanish without a word.
    @Test func aPhotoThatCannotBeOpenedStillSaysSo() {
        #expect(framing(old()).step(afterPicking: nil) == .frame)
    }

    // MARK: - Chapters

    private let chapter = EditableChapterRow(
        id: "c1", number: 1, title: "Down the Rabbit-Hole", startMs: 0, endMs: 60_000, isLocked: false
    )

    @Test func theSwipeForAPartStaysAwayUntilTheServerKeepsParts() {
        #expect(chapter.swipeTiers(.available) == [.part])
        #expect(chapter.swipeTiers(old()).isEmpty)
        #expect(chapter.swipeTiers(.serverUnknown).isEmpty)
    }

    @Test func voiceOversActionForAPartCarriesTheReason() {
        #expect(MarkerTier.part.startActionName(.available) == MarkerTier.part.startLabel)
        #expect(
            MarkerTier.part.startActionName(old())
                == "\(MarkerTier.part.startLabel), Needs ListenUp server 0.9.21 or newer"
        )
    }
}

/// The days Mark as Finished saves on a server that keeps both, one or neither.
@Suite("Finish days a server may not keep")
struct FinishDaysTests {
    private static let old = OptionAvailability.needsNewerServer(needed: "0.9.21", running: "0.9.1", isAdmin: false)

    private let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar
    }()
    private let day: Int64 = 86_400_000
    /// Noon on a day.
    private var now: Int64 { 20_000 * day + day / 2 }

    private func date(daysAgo: Int64) -> Date {
        Date(timeIntervalSince1970: Double((20_000 - daysAgo) * day) / 1000)
    }

    private func days(startedAtMs: Int64?) -> FinishDays {
        var days = FinishDays(startedAtMs: startedAtMs, now: now, calendar: calendar)
        days.pickedStart = date(daysAgo: 3)
        days.pickedFinish = date(daysAgo: 2)
        return days
    }

    @Test func aServerThatKeepsBothGetsBothPicks() {
        let days = days(startedAtMs: nil)
        #expect(days.started(.available) == date(daysAgo: 3))
        #expect(days.finished(.available) == date(daysAgo: 2))
    }

    @Test func aStartTheServerCannotTakeStaysTheOneItHas() {
        #expect(days(startedAtMs: now - 9 * day).started(Self.old) == date(daysAgo: 9))
        #expect(days(startedAtMs: nil).started(Self.old) == nil)
    }

    @Test func aFinishTheServerCannotTakeIsToday() {
        #expect(days(startedAtMs: nil).finished(Self.old) == date(daysAgo: 0))
    }

    /// The hidden start defaults to today, so counting it would refuse every earlier finish.
    @Test func noStartDayNeverBlocksAnEarlierFinish() {
        var days = days(startedAtMs: nil)
        days.pickedStart = date(daysAgo: 0)
        #expect(days.problem(start: .available, finish: .available) != nil)
        #expect(days.problem(start: Self.old, finish: .available) == nil)
    }

    @Test func aRecordedStartStillHoldsTheFinish() {
        #expect(days(startedAtMs: now - day).problem(start: Self.old, finish: .available) != nil)
    }

    @Test func anEarlierFinishWithNoStartDayIsSentAsPicked() {
        let sent = BookDetailObserver.markCompleteTimestamps(
            started: nil, finished: date(daysAgo: 2), startedAtMs: nil, now: now, calendar: calendar
        )
        #expect(sent.start == nil)
        #expect(sent.finish == 19_998 * day)
    }
}
