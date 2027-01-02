import KotlinStdlib
import ListenupContract
import Shared
import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// Renders every option a server is too old for to PNGs, to lay beside the boards. Off unless LU_SNAPSHOT_DIR is set
/// (xcodebuild passes TEST_RUNNER_LU_SNAPSHOT_DIR through), so it never runs in CI. Test target only: no app launch, no
/// audio.
@Suite("Server support review snapshots", .serialized,
       .enabled(if: ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"] != nil))
struct ServerSupportSnapshotExportTests {
    private struct Look {
        var name = ""
        var size = CGSize(width: 393, height: 852)
        var text = DynamicTypeSize.large
        var appearance = UIUserInterfaceStyle.light

        static let phone = Look()
        static let dark = Look(name: "-dark", appearance: .dark)
        static let largest = Look(name: "-ax5", text: .accessibility5)
        static let landscape = Look(name: "-landscape", size: CGSize(width: 852, height: 393))
        static let largestLandscape = Look(
            name: "-ax5-landscape", size: CGSize(width: 852, height: 393), text: .accessibility5
        )
        static let all = [phone, dark, largest, landscape, largestLandscape]
    }

    /// What a server running 0.9.1 answers for something that came with `version`.
    private static func since(_ version: String) -> FeatureAvailabilityNeedsNewerServer {
        FeatureAvailabilityNeedsNewerServer(neededVersion: version, serverVersion: "0.9.1", isAdmin: true)
    }

    private static let sharedOld = since("0.9.21")
    private static let titles = since("0.9.2")
    private static let framing = since("0.9.9")
    private let oldForMember = OptionAvailability.needsNewerServer(needed: "0.9.21", running: "0.9.1", isAdmin: false)

    private func export(
        _ name: String, look: Look = .phone, showing content: some View,
        then act: (HostedView) async -> Void = { _ in }
    ) async throws {
        let dir = URL(fileURLWithPath: try #require(ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"]))
        let isLandscape = look.size.width > look.size.height
        let hosted = await HostedView(
            content.environment(\.askServerAgain) {}
                .tint(Color.listenUpOrange)
                .environment(\.horizontalSizeClass, .compact)
                .environment(\.verticalSizeClass, isLandscape ? .compact : .regular),
            size: look.size, dynamicTypeSize: look.text, appearance: look.appearance
        )
        defer { hosted.close() }
        // Sheets and menus read the text size from the window, not from the page they open over.
        hosted.window.traitOverrides.preferredContentSizeCategory = UIContentSizeCategory(look.text)
        await hosted.settle()
        await act(hosted)
        try await Task.sleep(for: .milliseconds(1_200))
        // An alert has a window of its own above the screens.
        let windows = (hosted.window.windowScene?.windows ?? []).filter {
            !$0.isHidden && ($0 === hosted.window || $0.windowLevel > hosted.window.windowLevel)
        }.sorted { $0.windowLevel < $1.windowLevel }
        for window in windows { window.overrideUserInterfaceStyle = look.appearance }
        try await Task.sleep(for: .milliseconds(300))
        let image = UIGraphicsImageRenderer(bounds: hosted.window.bounds).image { _ in
            for window in windows { window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
        }
        try #require(image.pngData()).write(to: dir.appendingPathComponent("\(name)\(look.name).png"))
    }

    /// Scrolls the page until the row named `label` is a quarter of the way down, or as near as the page goes. Rows are
    /// measured as they appear, so it looks again after each move.
    private func scroll(_ hosted: HostedView, to label: String) async {
        guard let list = hosted.scrollViews.first(where: { $0.contentSize.height > $0.bounds.height }) else { return }
        for _ in 0..<40 {
            // A working row's value is part of its label: "Default timer, 30 min".
            let row = hosted.stops.first { $0.label == label || $0.label.hasPrefix("\(label), ") }
            let step = row.map { $0.frame.minY - hosted.window.bounds.height / 4 } ?? list.bounds.height * 0.6
            let end = list.contentSize.height - list.bounds.height + list.adjustedContentInset.bottom
            let next = min(max(list.contentOffset.y + step, -list.adjustedContentInset.top), end)
            if row != nil, abs(next - list.contentOffset.y) < 1 { return }
            list.contentOffset.y = next
            await hosted.settle()
        }
        Issue.record("\(label) never came on screen.")
    }

    // MARK: - Settings

    private func settings(
        _ name: String, look: Look = .phone, state: SettingsUiState, at label: String,
        then act: @escaping (HostedView) async -> Void = { _ in }
    ) async throws {
        let observer = SettingsFixture.settingsObserver()
        let page = NavigationStack {
            SettingsFixture.settings(observer).navigationTitle(String(localized: "common.settings"))
                .navigationBarTitleDisplayMode(.inline)
        }
        try await export(name, look: look, showing: page) { hosted in
            // The real ViewModel is still loading its own settings, and may answer after the fixture does.
            for _ in 0..<8 {
                observer.apply(state)
                await hosted.settle()
            }
            await scroll(hosted, to: label)
            await act(hosted)
        }
    }

    private static let london = TimeZoneCatalog.shared.entry(id: "Europe/London")

    private static func settings(
        _ answer: any FeatureAvailability = FeatureAvailabilityAvailable.shared, isBedtimeOn: Bool = false
    ) -> SettingsUiState {
        SettingsFixture.saved(
            isLoading: false, isBedtimeOn: isBedtimeOn, deviceZone: london, bedtime: answer, timeZone: answer,
            timerOff: answer
        )
    }

    private let everythingOld = settings(sharedOld)
    private let timer = String(localized: "settings.default_timer")
    private let zone = String(localized: "settings.time_zone")

    @Test func sleepTimer() async throws {
        for look in Look.all { try await settings("01-sleep-timer", look: look, state: everythingOld, at: timer) }
        try await settings("01-sleep-timer-new", state: Self.settings(), at: timer)
        try await settings("01-sleep-timer-new", look: .largest, state: Self.settings(), at: timer)
        try await settings("01-bedtime-on", state: Self.settings(Self.sharedOld, isBedtimeOn: true), at: timer)
        try await settings("01-bedtime-on-new", state: Self.settings(isBedtimeOn: true), at: timer)
    }

    @Test func timerMenu() async throws {
        for look in [Look.phone, .dark, .largest] {
            try await settings("02-timer-menu", look: look, state: everythingOld, at: timer) { hosted in
                #expect(hosted.activate(labelled: timer), "\(hosted.tree)")
            }
        }
    }

    @Test func explanation() async throws {
        let bedtime = String(localized: "settings.bedtime")
        for look in Look.all {
            try await settings("03-explain-admin", look: look, state: everythingOld, at: timer) { hosted in
                #expect(hosted.activate(labelled: bedtime), "\(hosted.tree)")
            }
        }
        try await export("03-explain-member", showing: Form {
            ExplainedOption(.label(bedtime), oldForMember) { explain in
                UnavailableRow(
                    title: bedtime, control: .toggle(isOn: false),
                    tile: .settings(systemImage: "moon.fill", tint: .purple), availability: oldForMember,
                    explain: { explain?() }
                )
            }
        }) { #expect($0.activate(labelled: bedtime)) }
    }

    @Test func timeZone() async throws {
        for look in Look.all { try await settings("04-time-zone-row", look: look, state: everythingOld, at: zone) }
        try await settings("04-time-zone-row-new", state: Self.settings(), at: zone)
    }

    /// The Time zone screen and the zone list when support went while they were open.
    @Test func timeZoneScreens() async throws {
        for look in [Look.phone, .dark, .largest] {
            let observer = SettingsFixture.settingsObserver()
            let screen = NavigationStack { TimeZoneForm(observer: observer) }
            try await export("05-time-zone-screen", look: look, showing: screen) { hosted in
                for _ in 0..<8 {
                    observer.apply(everythingOld)
                    await hosted.settle()
                }
            }
        }
        for look in [Look.phone, .dark] {
            let observer = SettingsFixture.settingsObserver()
            let list = NavigationStack { TimeZonePickerView(observer: observer) }
            try await export("05-zone-list-explained", look: look, showing: list) { hosted in
                for _ in 0..<8 {
                    observer.apply(everythingOld)
                    await hosted.settle()
                }
                let row = hosted.stops.first { $0.isButton && $0.frame.minY > 250 }?.label ?? ""
                #expect(hosted.activate(labelled: row), "\(hosted.tree)")
            }
        }
    }

    @Test func notConnected() async throws {
        let state = Self.settings(FeatureAvailabilityServerUnknown.shared)
        for look in [Look.phone, .dark, .largest] {
            try await settings("11-not-connected", look: look, state: state, at: timer)
        }
        try await settings("11-not-connected-explained", state: state, at: timer) { hosted in
            #expect(hosted.activate(labelled: timer), "\(hosted.tree)")
        }
    }

    // MARK: - Administration

    @Test func administration() async throws {
        let hold = String(localized: "admin.inbox_setting_title")
        let region = String(localized: "admin.store_region_title")
        for look in Look.all {
            let server = SettingsFixture.server(
                holdNewBooks: OptionAvailability(Self.since("0.9.2")),
                metadataRegion: OptionAvailability(Self.since("0.9.7"))
            )
            let page = NavigationStack { SettingsFixture.administration(server) }
            try await export("06-hold-new-books", look: look, showing: page) { await scroll($0, to: hold) }
            try await export("06-store-region", look: look, showing: page) { await scroll($0, to: region) }
        }
        let working = NavigationStack { SettingsFixture.administration() }
        try await export("06-administration-new", showing: working) { await scroll($0, to: region) }
    }

    // MARK: - Photos

    /// A drawn portrait: nobody's.
    private var portrait: Data {
        let size = CGSize(width: 600, height: 600)
        return UIGraphicsImageRenderer(size: size).jpegData(withCompressionQuality: 0.9) { context in
            UIColor(red: 0.55, green: 0.70, blue: 0.75, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor(red: 0.20, green: 0.27, blue: 0.36, alpha: 1).setFill()
            context.cgContext.fillEllipse(in: CGRect(x: 90, y: 400, width: 420, height: 420))
            UIColor(red: 0.89, green: 0.73, blue: 0.62, alpha: 1).setFill()
            context.cgContext.fillEllipse(in: CGRect(x: 200, y: 150, width: 200, height: 260))
        }
    }

    @Test func editProfile() async throws {
        for look in Look.all {
            let observer = EditProfileObserver(viewModel: Dependencies.shared.createEditProfileViewModel())
            observer.stageAvatarUpload(portrait, frame: nil)
            let page = EditProfileView().sheet(observer)
            try await export("07-edit-profile", look: look, showing: page) { hosted in
                for _ in 0..<6 {
                    observer.apply(profile)
                    await hosted.settle()
                }
            }
        }
    }

    private var profile: EditProfileUiStateReady {
        EditProfileUiStateReady(
            user: User(
                id: UserId(value: "maya"), email: "", displayName: "Maya Reed", firstName: "Maya", lastName: "Reed",
                isAdmin: false,
                permissions: UserPermissions(
                    canEditMetadata: false, canCurateLibrary: false, canContributeStoryWorld: false,
                    canCurateStoryWorld: false, canMakeReadingOrders: false
                ),
                tagline: nil, createdAtMs: 1, updatedAtMs: 2
            ),
            firstName: "Maya", lastName: "Reed", tagline: "", currentPassword: "", newPassword: "",
            confirmPassword: "",
            avatarChange: AvatarChangeUpload(
                bytes: portrait.toKotlinByteArray(), contentType: "image/jpeg", frame: nil
            ),
            hasImageAvatar: true, isDirty: true, isSaving: false, photoFraming: Self.framing
        )
    }

    /// Edit contributor's own photo header, in the sheet it sits in.
    @Test func editContributor() async throws {
        let photo = try #require(UIImage(data: portrait))
        for look in [Look.phone, .dark, .largest] {
            let page = EditSheetScaffold(
                title: String(localized: "contributor.edit_title"), hasChanges: false, canSave: false, isSaving: false,
                onCancel: {}, onSave: {}
            ) {
                Section {
                    ImageEditHeader(
                        shape: .circle, size: 120, isUploading: false, canRemove: false, onPicked: { _ in },
                        onRemove: {},
                        framing: PhotoFraming(
                            availability: OptionAvailability(Self.framing), onFramed: { _, _ in },
                            adjust: .init(initial: nil, photo: { nil }, onAdjusted: { _ in })
                        ),
                        image: { Image(uiImage: photo).resizable().scaledToFill() }
                    )
                    .frame(maxWidth: .infinity)
                    .listRowBackground(Color.clear)
                }
                Section {
                    AppTextField(
                        placeholder: "", text: .constant("Jane Austen"), entry: .words,
                        label: String(localized: "contributor.edit_name")
                    )
                }
            }
            try await export("07-edit-contributor", look: look, showing: page)
        }
    }

    @Test func contributorMenu() async throws {
        for look in [Look.phone, .dark, .largest] {
            let observer = ContributorDetailObserver(viewModel: Dependencies.shared.createContributorDetailViewModel())
            observer.apply(contributor)
            let screen = ContributorDetailView(contributorId: "austen")
            let page = NavigationStack {
                screen.content(observer: observer)
                    .background(Color.luSurface)
                    .navigationTitle("Jane Austen")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .topBarTrailing) { screen.moreMenu(observer) } }
            }
            try await export("08-contributor-menu", look: look, showing: page) { hosted in
                #expect(hosted.activate(labelled: String(localized: "common.more_actions")), "\(hosted.tree)")
            }
        }
    }

    private var contributor: ContributorDetailUiStateReady {
        ContributorDetailUiStateReady(
            contributor: Contributor(
                id: ContributorId(value: "austen"), name: "Jane Austen",
                description: "English novelist, known for Pride and Prejudice and Emma.", imagePath: "austen.jpg",
                website: nil, birthDate: "1775-12-16", deathDate: "1817-07-18", aliases: [], sortName: nil, asin: nil,
                imageFrame: nil
            ),
            roleSections: [], bookProgress: [:], bookCreditedAs: [:], series: [], bookCount: 0,
            totalDuration: ExportedKotlinPackages.kotlin.time.Duration.Companion.shared.ZERO, isDeleting: false,
            deleteError: nil, canEditMetadata: true, canCurateLibrary: true, photoFraming: Self.framing,
            aiVoice: nil
        )
    }

    // MARK: - Chapters

    private func chapters(_ headings: any FeatureAvailability) -> ChapterEditorUiStateEditing {
        let titles = ["Down the Rabbit-Hole", "The Pool of Tears", "A Caucus-Race and a Long Tale",
                      "The Rabbit Sends in a Little Bill", "Advice from a Caterpillar", "Pig and Pepper"]
        return ChapterEditorUiStateEditing(
            bookTitle: "Alice’s Adventures in Wonderland",
            chapters: titles.enumerated().map { index, title in
                Chapter(
                    id: "c\(index)", title: title, duration: 720_000, startTime: Int64(index) * 720_000,
                    partTitle: index == 0 ? "Part One" : nil, bookTitle: nil, partOpening: .automatic
                )
            },
            bookDurationMs: 4_320_000, selectedChapterId: nil, isDirty: false, canUndo: false, isSaving: false,
            changedElsewhere: false, lockedChapterIds: [], drift: nil, fileBoundaries: [], partSuggestion: nil,
            headings: headings, partOpenings: headings
        )
    }

    private func editor(_ headings: any FeatureAvailability) -> some View {
        let observer = ChapterEditorObserver(
            viewModel: Dependencies.shared.createChapterEditorViewModel(bookId: "alice")
        )
        observer.apply(chapters(headings))
        return NavigationStack {
            ChapterEditorView(bookId: "alice").editing(observer, playheadMs: nil)
                .navigationTitle(String(localized: "chapter_editor.title"))
                .navigationBarTitleDisplayMode(.inline)
        }
    }

    @Test func chapterEditor() async throws {
        for look in [Look.phone, .dark, .largest] {
            try await export("09-chapters", look: look, showing: editor(Self.titles))
        }
        for look in [Look.phone, .dark, .largest] {
            try await export("09-chapter-menu", look: look, showing: editor(Self.titles)) { hosted in
                let row = hosted.stops(labelContaining: "The Pool of Tears").first?.label ?? ""
                #expect(hosted.openContextMenu(onStopLabelled: row), "\(hosted.tree)")
            }
        }
        try await export("09-chapter-menu-new", showing: editor(FeatureAvailabilityAvailable.shared)) { hosted in
            let row = hosted.stops(labelContaining: "The Pool of Tears").first?.label ?? ""
            #expect(hosted.openContextMenu(onStopLabelled: row), "\(hosted.tree)")
        }
    }

    /// Save tapped after the server turned out not to keep titles: the sheet is still there, under the explanation.
    @Test func titleSheet() async throws {
        let first = EditableChapterRow(
            id: "c1", number: 1, title: "Down the Rabbit-Hole", startMs: 0, endMs: 720_000, isLocked: false
        )
        for look in [Look.phone, .dark, .largest] {
            let sheet = ChapterMarkerSheet(
                edit: MarkerEdit(chapterId: "c1", tier: .part, name: "Part One", isNew: true), chapters: [first],
                headings: OptionAvailability(Self.titles), onSave: { _, _, _ in }, onRemove: {}
            )
            try await export("09-title-sheet-explained", look: look, showing: sheet) { hosted in
                #expect(hosted.activate(labelled: String(localized: "common.save")), "\(hosted.tree)")
            }
        }
    }

    // MARK: - Mark as finished

    @Test func markAsFinished() async throws {
        let started: Int64 = 1_795_000_000_000
        let start = OptionAvailability(Self.since("0.9.7"))
        let finish = OptionAvailability(Self.since("0.9.4"))
        for look in Look.all {
            try await export("10-finished-never-started", look: look, showing: finished(nil, start, finish))
            try await export("10-finished-started", look: look, showing: finished(started, start, finish))
        }
        try await export("10-finished-start-only", showing: finished(nil, start, .available))
        try await export("10-finished-new", showing: finished(started, .available, .available))
    }

    private func finished(_ startedAt: Int64?, _ start: OptionAvailability, _ finish: OptionAvailability) -> some View {
        Color.luSurface.sheet(isPresented: .constant(true)) {
            MarkFinishedSheet(startedAtMs: startedAt, startDay: start, finishDay: finish) { _, _ in }
        }
    }

    // MARK: - Saved without

    @Test func savedAlerts() async throws {
        let errors: [(String, any AppError)] = [
            ("12-saved-without-titles", TransportErrorChapterTitlesNotKept(correlationId: nil, debugInfo: nil)),
            ("12-saved-without-position", TransportErrorPhotoPositionNotKept(correlationId: nil, debugInfo: nil)),
            ("12-saved-without-image", TransportErrorImageNotUploaded(correlationId: nil, debugInfo: nil)),
            ("12-saved-image-later", TransportErrorImageUploadQueued(correlationId: nil, debugInfo: nil)),
            ("12-server-too-old", TransportErrorServerTooOld(correlationId: nil, debugInfo: nil))
        ]
        for (name, error) in errors {
            for look in [Look.phone, .dark] {
                let center = ErrorAlertCenter()
                let page = NavigationStack {
                    Color.luSurface.navigationTitle("Alice’s Adventures in Wonderland")
                        .navigationBarTitleDisplayMode(.inline)
                }
                .errorAlertHost(center, isFrontWindow: true)
                try await export(name, look: look, showing: page) { _ in
                    center.post(GlobalErrorObserver.alert(for: error))
                }
                center.dismissCurrent()
            }
        }
    }
}

// MARK: - Reading orders

extension ServerSupportSnapshotExportTests {
    private static let oz = SeriesCrumb(id: "oz", name: "Oz")
    private static let ozBooks = [
        libraryBook("oz1", title: "The Wonderful Wizard of Oz"), libraryBook("oz2", title: "The Marvelous Land of Oz"),
        libraryBook("oz3", title: "Ozma of Oz"), libraryBook("oz5", title: "The Road to Oz")
    ]
    private static let ozRows = zip(ozBooks, ["1", "2", "3", "5"]).enumerated().map { index, item in
        SeriesOrderFixture.row(Int32(index + 1), item.0, series: "Oz", sequence: item.1)
    }

    /// Each server's answer, with what its pictures are called.
    private static let servers: [(String, any FeatureAvailability)] = [
        ("old", FeatureAvailabilityNeedsNewerServer(neededVersion: "0.9.21", serverVersion: "0.9.10", isAdmin: false)),
        ("new", FeatureAvailabilityAvailable.shared)
    ]

    private func orderEditor(_ editing: any FeatureAvailability) -> some View {
        let state = ReadingOrderEditorUiStateReady(
            name: "The grand tour", nameError: nil, seriesName: "Oz", hasSubSeries: false, rows: Self.ozRows,
            liftedEntryId: nil, isOnline: true, deletion: nil, editing: editing,
            partsSupport: FeatureAvailabilityAvailable.shared, dividableBooks: []
        )
        return ReadingOrderEditorContent(observer: ReadingOrderEditorFixture.observer(state))
    }

    @Test func readingOrderEditor() async throws {
        for (server, editing) in Self.servers {
            for look in Look.all {
                try await export("13-reading-order-\(server)", look: look, showing: orderEditor(editing)) { hosted in
                    // At the default size the whole order is on screen.
                    if look.text != .large || look.size.width > look.size.height {
                        await scroll(hosted, to: String(localized: "series.order_add_books_button_ios"))
                    }
                }
            }
        }
    }

    @Test func readingOrderRowMenu() async throws {
        for (server, editing) in Self.servers {
            for look in [Look.phone, .dark] {
                let page = orderEditor(editing)
                try await export("13-reading-order-menu-\(server)", look: look, showing: page) { hosted in
                    let row = hosted.stops(labelContaining: "Ozma of Oz").first?.label ?? ""
                    #expect(hosted.openContextMenu(onStopLabelled: row), "\(hosted.tree)")
                }
            }
        }
    }

    @Test func readingOrderExplanation() async throws {
        let addBooks = String(localized: "series.order_add_books_button_ios")
        for look in [Look.phone, .dark, .largest] {
            try await export("13-reading-order-old-explained", look: look, showing: orderEditor(Self.servers[0].1)) {
                #expect($0.activate(labelled: addBooks), "\($0.tree)")
            }
        }
    }

    /// The order menu of a series page, with and without an order that someone made.
    @Test func seriesOrderMenu() async throws {
        let made = SeriesOrderUi(
            selected: SeriesOrderChoiceUiSeries.shared, inheritedFrom: nil,
            groups: [SeriesOrderFixture.group(Self.oz, isOwn: true, [
                SeriesOrderFixture.option("tour", "The grand tour", maker: "Ines", booksHere: 4, total: 4),
                SeriesOrderFixture.option("ozma", "Ozma first", maker: "Tobias", booksHere: 3, total: 4)
            ])],
            list: SeriesOrderListSections.shared, justLooking: nil
        )
        for (server, making) in Self.servers {
            for (name, order) in [("12-series-menu", SeriesOrderUi.builtIn()), ("12-series-menu-orders", made)] {
                let observer = SeriesOrderFixture.observer(SeriesOrderFixture.ready(
                    name: "Oz", books: Self.ozBooks, order: order, canMakeOrders: true, makingOrders: making
                ))
                let page = NavigationStack {
                    List { SeriesBooksSections(observer: observer) }.listStyle(.insetGrouped)
                        .navigationTitle("Oz").navigationBarTitleDisplayMode(.inline)
                }
                for look in [Look.phone, .dark] {
                    try await export("\(name)-\(server)", look: look, showing: page) { hosted in
                        let menu = String(localized: "series.order_switcher_label_ios")
                        #expect(hosted.activate(labelled: menu), "\(hosted.tree)")
                    }
                }
            }
        }
    }
}
