import SwiftUI
import Testing
import UIKit
@preconcurrency import Shared
@testable import ListenUp

/// SwiftUI's async renderer resolves dynamic colours off the main thread (iOS 27.3, `com.apple.SwiftUI.AsyncRenderer`).
/// A trait provider that inherits the target's default `MainActor` isolation traps there with
/// `dispatch_assert_queue_fail`, which crashed Book Detail on every book (#1806). Each colour is resolved from a
/// detached task: an isolated provider kills the test process on any iOS version.
@Suite("Dynamic colours resolve off the main thread")
struct DynamicColorIsolationTests {
    private static let themes = CoverThemes(
        light: CoverTheme(washArgb: Int32(bitPattern: 0xFFE4_E5EB), trackArgb: Int32(bitPattern: 0xFFEB_D3AE),
                          actionArgb: Int32(bitPattern: 0xFFCC_2F2A), onActionArgb: Int32(bitPattern: 0xFFFF_FFFF)),
        dark: CoverTheme(washArgb: Int32(bitPattern: 0xFF2B_2D33), trackArgb: Int32(bitPattern: 0xFF4A_3A22),
                         actionArgb: Int32(bitPattern: 0xFFFF_6045), onActionArgb: Int32(bitPattern: 0xFF1C_0A04))
    )

    /// Every dynamic colour the app defines, by name.
    private static func dynamicColors() -> [(String, UIColor)] {
        let cover = CoverColors(themes)
        return [
            ("CoverColors.wash", UIColor(cover.wash)),
            ("CoverColors.track", UIColor(cover.track)),
            ("CoverColors.action", UIColor(cover.action)),
            ("CoverTint", CoverTint.clamp(red: 0.8, green: 0.3, blue: 0.2).uiColor),
            ("AvatarPalette", AvatarPalette.uiColor(hueDegrees: 215)),
            ("luStreakFill", UIColor(Color.luStreakFill)),
            ("luStreakInk", UIColor(Color.luStreakInk)),
            ("luLicenseApache", UIColor(Color.luLicenseApache)),
            ("matchStrong", .matchStrong),
            ("matchEditedInk", .matchEditedInk),
            ("matchEditedFill", .matchEditedFill),
            ("PlayerStateCardView.fill", UIColor(PlayerStateCardView.fill))
        ]
    }

    @Test("every dynamic colour resolves from a background thread")
    func resolvesOffMain() async {
        let appearances = UITraitCollection.colorAppearances
        for (name, color) in Self.dynamicColors() {
            let resolvedOffMain = await Task.detached {
                appearances.map { Self.components(color.resolvedColor(with: $0)) }
            }.value
            let resolvedOnMain = appearances.map { Self.components(color.resolvedColor(with: $0)) }
            #expect(resolvedOffMain == resolvedOnMain, "\(name)")
        }
    }

    /// A resolved colour's RGBA, read without any app helper so the background task touches only the provider.
    private nonisolated static func components(_ color: UIColor) -> [CGFloat] {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return [red, green, blue, alpha]
    }
}
