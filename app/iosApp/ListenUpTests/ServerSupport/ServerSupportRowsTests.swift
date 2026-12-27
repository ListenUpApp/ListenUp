import Shared
import SwiftUI
import Testing
@testable import ListenUp

/// Every row that needs something of the server, on one that can't do it: VoiceOver hears the value and the reason, and
/// a tap explains instead of changing anything.
@Suite("Rows a server is too old for", .serialized)
struct ServerSupportRowsTests {
    private static let reason = "Needs ListenUp server 0.9.21 or newer"
    private static let old = OptionAvailability.needsNewerServer(needed: "0.9.21", running: "0.9.1", isAdmin: true)
    private static let sharedOld = FeatureAvailabilityNeedsNewerServer(
        neededVersion: "0.9.21", serverVersion: "0.9.1", isAdmin: true
    )

    /// Counts the times the server was asked again, which is once for each explanation that opened.
    private final class Asked { var count = 0 }

    private let asked = Asked()

    private func hosted(
        _ view: some View, dynamicTypeSize: DynamicTypeSize = .large, height: CGFloat = 852
    ) async -> HostedView {
        await HostedView(
            view.environment(\.askServerAgain) { [asked] in asked.count += 1 },
            size: CGSize(width: 393, height: height), dynamicTypeSize: dynamicTypeSize
        )
    }

    /// The row says `value` and why, and explains when tapped.
    private func expectExplains(
        _ hosted: HostedView, _ label: String, value: String?, sourceLocation: SourceLocation = #_sourceLocation
    ) async throws {
        let stop = try #require(hosted.stop(labelled: label), "\(hosted.tree)", sourceLocation: sourceLocation)
        let expected = [value, Self.reason].compactMap(\.self).joined(separator: ", ")
        #expect(stop.value == expected, sourceLocation: sourceLocation)
        #expect(stop.isButton, sourceLocation: sourceLocation)
        // Dimmed would drop the hint, and the tap with it.
        #expect(!stop.traits.contains(.notEnabled), sourceLocation: sourceLocation)
        let before = asked.count
        #expect(hosted.activate(labelled: label), sourceLocation: sourceLocation)
        await hosted.settle()
        #expect(asked.count == before + 1, sourceLocation: sourceLocation)
    }

    // MARK: - The primitives

    @Test func aGrayedRowIsOneStopAtEverySize() async {
        for size in [DynamicTypeSize.large, .accessibility5] {
            let hosted = await hosted(Form {
                UnavailableRow(
                    title: "Bedtime", control: .toggle(isOn: true),
                    tile: .settings(systemImage: "moon.fill", tint: .purple), availability: Self.old, explain: {}
                )
            }, dynamicTypeSize: size)
            defer { hosted.close() }
            #expect(hosted.stops.map(\.label) == ["Bedtime"], "\(hosted.tree)")
            #expect(hosted.stops.first?.value == "On, \(Self.reason)")
            #expect(hosted.stops.first?.hint == "Shows what it needs.")
        }
    }

    /// The reason has the row's full width: however wide the value beside the name is, the row grows no taller.
    @Test(arguments: [
        UnavailableRow.Control.text("Automatic · London"), .menu("United States"), .date("14 March 2026")
    ])
    func aWideValueLeavesTheReasonItsLine(_ wide: UnavailableRow.Control) async throws {
        let narrow: UnavailableRow.Control = switch wide {
        case .text: .text("A")
        case .menu: .menu("A")
        case .date: .date("A")
        case .toggle(let isOn): .toggle(isOn: isOn)
        }
        var heights: [CGFloat] = []
        for control in [narrow, wide] {
            let hosted = await hosted(Form {
                UnavailableRow(
                    title: "Time zone", control: control, tile: .settings(systemImage: "globe", tint: .teal),
                    availability: Self.old, explain: {}
                )
            })
            defer { hosted.close() }
            heights.append(try #require(hosted.stop(labelled: "Time zone"), "\(hosted.tree)").frame.height)
        }
        #expect(abs(heights[1] - heights[0]) < 1, "\(heights)")
    }

    @Test func theExplanationReadsWholeAndCanBeClosed() async throws {
        let words = try #require(ServerSupportExplanation(.label("Bedtime"), Self.old))
        for size in [DynamicTypeSize.large, .accessibility5] {
            let hosted = await HostedView(ServerSupportSheet(explanation: words), dynamicTypeSize: size)
            defer { hosted.close() }
            #expect(hosted.stop(labelled: words.title)?.isHeader == true, "\(hosted.tree)")
            for paragraph in words.paragraphs {
                #expect(hosted.stop(labelled: paragraph) != nil, "\(hosted.tree)")
            }
            #expect(hosted.stop(labelled: String(localized: "common.close"))?.isButton == true, "\(hosted.tree)")
        }
    }

    @Test func aWorkingOptionIsHandedNoExplanation() async {
        let hosted = await hosted(ExplainedOption(.label("Bedtime"), .available) { explain in
            Text(explain == nil ? "Works" : "Explains")
        })
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Works") != nil, "\(hosted.tree)")
    }

    // MARK: - Settings

    /// Settings with `state` on it. The real ViewModel is still loading its own, and may answer after `state` does.
    private func settings(_ state: SettingsUiState, until isReady: (HostedView) -> Bool) async -> HostedView {
        let observer = SettingsFixture.settingsObserver()
        let hosted = await hosted(NavigationStack { SettingsFixture.settings(observer) }, height: 6_000)
        for _ in 0..<20 {
            observer.apply(state)
            await hosted.settle()
            if isReady(hosted) { break }
        }
        return hosted
    }

    @Test func bedtimeRowsKeepTheirValuesAndExplain() async throws {
        let title = String(localized: "settings.bedtime")
        let hosted = await settings(SettingsFixture.saved(isLoading: false, bedtime: Self.sharedOld)) {
            $0.stop(labelled: title)?.value == "On, \(Self.reason)"
        }
        defer { hosted.close() }
        for label in ["settings.bedtime_starts", "settings.bedtime_ends", "settings.bedtime_sleep_after"] {
            let stop = hosted.stop(labelled: String(localized: String.LocalizationValue(label)))
            #expect(stop?.value.hasSuffix(Self.reason) == true, "\(label): \(hosted.tree)")
        }
        try await expectExplains(hosted, title, value: "On")
    }

    @Test func theTimeZoneRowExplainsInsteadOfOpening() async throws {
        let title = String(localized: "settings.time_zone")
        let hosted = await settings(SettingsFixture.saved(isLoading: false, timeZone: Self.sharedOld)) {
            $0.stop(labelled: title)?.value.hasSuffix(Self.reason) == true
        }
        defer { hosted.close() }
        #expect(hosted.activate(labelled: title))
        await hosted.settle()
        #expect(asked.count == 1)
    }

    /// Only Off needs a newer server, so the row still opens its lengths and shows no reason itself.
    @Test func theDefaultTimerStaysUsableWithoutOff() async {
        let title = String(localized: "settings.default_timer")
        let hosted = await settings(SettingsFixture.saved(isLoading: false, timerOff: Self.sharedOld)) {
            $0.stop(labelled: title)?.value.contains("30") == true
        }
        defer { hosted.close() }
        #expect(hosted.stop(labelled: title)?.value.contains(Self.reason) == false, "\(hosted.tree)")
    }

    // MARK: - Administration

    @Test func holdingNewBooksExplains() async throws {
        let hosted = await hosted(Form { HoldNewBooksRow(isOn: .constant(false), availability: Self.old) })
        defer { hosted.close() }
        try await expectExplains(hosted, String(localized: "admin.inbox_setting_title"), value: "Off")
    }

    @Test func theStoreRegionShowsItsStoreAndExplains() async throws {
        let us = try #require(MetadataRegionOption.all.first { $0.region == "us" })
        let hosted = await hosted(Form { StoreRegionRow(region: .constant("us"), availability: Self.old) })
        defer { hosted.close() }
        try await expectExplains(hosted, String(localized: "admin.store_region_title"), value: us.displayName)
    }

    @Test func theAdministrationModelCarriesBothAnswers() {
        let model = AdminSettingsReadyModel.from(AdminSettingsUiStateReady(
            serverName: "Home", remoteUrl: "", holdNewBooksForReview: false, pushNotificationsEnabled: true,
            ratingSources: [], hardcoverSource: nil, hardcoverTokenSave: HardcoverTokenSaveIdle.shared,
            isDirty: false, isSaving: false, error: nil, metadataRegion: "us", areSourcesSettled: true,
            holdNewBooksAvailability: Self.sharedOld,
            metadataRegionAvailability: FeatureAvailabilityServerUnknown.shared
        ))
        #expect(model.holdNewBooksAvailability == Self.old)
        #expect(model.metadataRegionAvailability == .serverUnknown)
    }

    // MARK: - Photos

    @Test func adjustPhotoExplains() async throws {
        let adjust = PhotoFraming.Adjust(initial: nil, photo: { nil }, onAdjusted: { _ in })
        let hosted = await hosted(ImageEditHeader(
            shape: .circle, size: 120, isUploading: false, canRemove: true, onPicked: { _ in }, onRemove: {},
            framing: PhotoFraming(availability: Self.old, onFramed: { _, _ in }, adjust: adjust),
            image: { Color.gray }
        ))
        defer { hosted.close() }
        try await expectExplains(hosted, String(localized: "edit.adjust_photo_ios"), value: nil)
    }

    // MARK: - Mark as finished

    @Test func aStartDayTheServerCannotKeepIsNotSetAndExplains() async throws {
        let hosted = await hosted(
            MarkFinishedSheet(startedAtMs: nil, startDay: Self.old, finishDay: .available) { _, _ in }
        )
        defer { hosted.close() }
        try await expectExplains(
            hosted, String(localized: "book.detail_started"), value: String(localized: "edit.not_set")
        )
    }

    // MARK: - Reading orders

    @Test func addingBooksToAnOrderExplains() async throws {
        let observer = ReadingOrderEditorFixture.observer(ReadingOrderEditorFixture.ready(editing: Self.sharedOld))
        let hosted = await hosted(ReadingOrderEditorContent(observer: observer))
        defer { hosted.close() }
        try await expectExplains(hosted, String(localized: "series.order_add_books_button_ios"), value: nil)
        #expect(!observer.isAddingBooks)
    }

    // MARK: - Chapters

    private let chapter = EditableChapterRow(
        id: "c1", number: 1, title: "Down the Rabbit-Hole", startMs: 0, endMs: 60_000, isLocked: false
    )

    @Test func editingAPartTitleExplains() async throws {
        let marker = EditorMarker(chapterId: "c1", tier: .part, title: "Part One")
        let hosted = await hosted(ExplainedOption(.partAndBookTitles, Self.old) { explain in
            List {
                Section {
                    Text("Row")
                } header: {
                    ChapterMarkerHeader(marker: marker, headings: Self.old, onEdit: {}, onExplain: { explain?() })
                }
            }
        })
        defer { hosted.close() }
        let edit = String(format: String(localized: "chapter_editor.marker_edit_named"), marker.title)
        try await expectExplains(hosted, edit, value: nil)
    }

    private func editPart(_ choice: TrackBelowChoice, _ partOpenings: OptionAvailability) async -> HostedView {
        var opener = chapter
        opener.partTitle = "Part One"
        opener.trackBelow = TrackBelowState(choice: choice, isMerged: false)
        return await hosted(
            ChapterMarkerSheet(
                edit: MarkerEdit(chapterId: "c1", tier: .part, name: "Part One", isNew: false), chapters: [opener],
                headings: .available, partOpenings: partOpenings, onSave: { _, _, _ in }, onRemove: {}
            ),
            dynamicTypeSize: .accessibility5, height: 1_600
        )
    }

    /// At the largest text the value goes under the name, so the row is as tall as the lines in it.
    @Test func theTrackBelowIsWholeAtTheLargestText() async throws {
        let hosted = await editPart(.separate, .available)
        defer { hosted.close() }
        let row = try #require(
            hosted.stop(labelled: String(localized: "chapter_editor.track_below_ios")), "\(hosted.tree)")
        #expect(row.value == TrackBelowChoice.separate.label, "\(row)")
        #expect(row.frame.height >= 3 * TapTarget.minimum, "\(row)")
    }

    @Test func theTrackBelowExplainsAtTheLargestText() async throws {
        let hosted = await editPart(.automatic, Self.old)
        defer { hosted.close() }
        try await expectExplains(
            hosted, String(localized: "chapter_editor.track_below_ios"), value: TrackBelowChoice.automatic.label
        )
    }

    /// Support can go while the sheet is open. Closing it then would lose the typed name without a word.
    @Test func savingATitleTheServerCannotKeepExplainsAndSavesNothing() async {
        var saves = 0
        let hosted = await hosted(ChapterMarkerSheet(
            edit: MarkerEdit(chapterId: "c1", tier: .part, name: "Part One", isNew: true), chapters: [chapter],
            headings: Self.old, onSave: { _, _, _ in saves += 1 }, onRemove: {}
        ))
        defer { hosted.close() }
        #expect(hosted.activate(labelled: String(localized: "common.save")), "\(hosted.tree)")
        await hosted.settle()
        #expect(saves == 0)
        #expect(asked.count == 1)
    }
}
