import Foundation
import Shared
import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// Renders Search in Settings to PNGs, to lay beside its boards. Off unless LU_SNAPSHOT_DIR is set (xcodebuild passes
/// TEST_RUNNER_LU_SNAPSHOT_DIR through), so it never runs in CI. Test target only: no app launch, no audio.
@Suite("Settings search review snapshots", .serialized,
       .enabled(if: ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"] != nil))
struct SettingsSearchSnapshotExportTests {
    private struct Look {
        var name = ""
        var size = CGSize(width: 393, height: 852)
        var text = DynamicTypeSize.large
        var appearance = UIUserInterfaceStyle.light

        static let phone = Look()
        static let dark = Look(name: "-dark", appearance: .dark)
        static let largest = Look(name: "-ax5", text: .accessibility5)
        static let pad = Look(name: "-ipad", size: CGSize(width: 1_194, height: 834))
    }

    private func export(
        _ name: String, look: Look, after wait: Duration = .milliseconds(1_200), showing content: some View,
        then act: (HostedView) -> Void = { _ in }
    ) async throws {
        let dir = URL(fileURLWithPath: try #require(ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"]))
        let hosted = await HostedView(
            content, size: look.size, dynamicTypeSize: look.text, appearance: look.appearance
        )
        defer { hosted.close() }
        act(hosted)
        try await Task.sleep(for: wait)
        let image = UIGraphicsImageRenderer(bounds: hosted.window.bounds).image { _ in
            hosted.window.drawHierarchy(in: hosted.window.bounds, afterScreenUpdates: true)
        }
        try #require(image.pngData()).write(to: dir.appendingPathComponent("\(name)\(look.name).png"))
    }

    private func settings(_ search: SettingsSearchObserver, look: Look) -> some View {
        let isPad = look.size.width > 700
        let observer = SettingsFixture.settingsObserver()
        // Pushed, as a phone opens it.
        return NavigationStack(path: .constant(isPad ? [] : ["settings"])) {
            SearchableSettings(observer: observer, search: search)
                .navigationDestination(for: String.self) { _ in
                    SearchableSettings(observer: observer, search: search)
                }
        }
        .environment(CurrentUserObserver())
        .environment(\.horizontalSizeClass, isPad ? .regular : .compact)
        .environment(\.verticalSizeClass, .regular)
    }

    private func observer() -> SettingsSearchObserver {
        SettingsSearchObserver(viewModel: Dependencies.shared.createSettingsSearchViewModel())
    }

    @Test func searching() async throws {
        let queries = [
            ("1-idle", ""), ("2-typing-sle", "sle"), ("3-dark-mode", "dark mode"), ("4-nothing", "podcast"),
            ("5-subpage", "sign out"), ("4-waiting", "disconnect")
        ]
        for look in [Look.phone, .dark, .largest, .pad] {
            for (name, query) in queries {
                let search = observer()
                try await export(name, look: look, showing: settings(search, look: look)) { _ in search.query = query }
            }
        }
    }

    /// The page as it is about a second after a result was chosen, while its row is lit.
    @Test func landing() async throws {
        for look in [Look.phone, .dark, .largest, .pad] {
            for (name, setting) in [("6-landing-bedtime", SettingId.bedtime), ("6-landing-sign-out", .signOut)] {
                try await export(name, look: look, after: .milliseconds(900), showing: NavigationStack {
                    SettingsFixture.settings(SettingsFixture.settingsObserver())
                        .landsOnSetting(SettingArrival(setting))
                        .readableListWidth(720)
                        .navigationTitle(String(localized: "common.settings"))
                })
            }
            try await export("6-landing-devices", look: look, after: .milliseconds(900), showing: NavigationStack {
                SettingsFixture.devices(others: 2)
                    .landsOnSetting(SettingArrival(.signOutOtherDevices))
                    .navigationTitle(String(localized: "settings.devices"))
            })
            try await export("7-landing-ratings", look: look, after: .milliseconds(900), showing: NavigationStack {
                SettingsFixture.administration()
                    .landsOnSetting(SettingArrival(.ratingSources))
                    .navigationTitle(String(localized: "common.administration"))
            })
        }
    }
}
