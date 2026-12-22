import SwiftUI

/// The app's few named non-brand colours. Raw colour literals live in `DesignSystem/` only (a
/// SwiftLint guard enforces it); screens name a token instead.
///
/// The podium fills are Color Sets, pinned with their ink by `LeaderRankColorTests`. The text colours
/// are a designer's source colour run through the cover-tint clamp (`CoverTint`), which keeps its hue
/// and solves its shade per appearance to 4.5:1 as text on every system surface — so a licence chip
/// reads in light, dark and Increase Contrast alike (HIG,
/// Color: "Make sure all your app's colors work well in light, dark, and increased contrast
/// contexts").
extension Color {
    /// Leaderboard podium discs: gold, silver and bronze fills — the `Podium*` Color Sets, the board's
    /// `#FFE08A` / `#E5E5EA` / `#F3C9A0` in light and a deeper shade of each in dark — always under
    /// `luPodiumInk` (`#241A00`), which reads at 4.5:1 on all three in every appearance.
    static let luPodiumGold = Color(ColorResource.podiumGold)
    static let luPodiumSilver = Color(ColorResource.podiumSilver)
    static let luPodiumBronze = Color(ColorResource.podiumBronze)
    static let luPodiumInk = Color(ColorResource.podiumInk)

    /// Licence families on the Licences screen: Apache-2.0 blue (#2A6FDB), MIT green (#1F8A5B).
    static let luLicenseApache = Color.legible(red: 0.165, green: 0.435, blue: 0.859)
    static let luLicenseMIT = Color.legible(red: 0.122, green: 0.541, blue: 0.357)

    /// Green words that say something is on, "Following on The Stormlight Archive" (board #1E6B34): the system green is
    /// too light to read as text on a light background.
    static let luSuccessInk = Color.legible(red: 0.118, green: 0.420, blue: 0.204)

    /// The streak chip's gold (spec §2.6, board #FFE08A on #241A00); a deep gold with pale ink in dark mode. The pair
    /// is a fill and its ink, so it is set by hand rather than clamped as text on a system surface.
    static let luStreakFill = Color(UIColor.dynamic { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.36, green: 0.29, blue: 0.0, alpha: 1)
            : UIColor(red: 1.0, green: 0.878, blue: 0.541, alpha: 1)
    })
    static let luStreakInk = Color(UIColor.dynamic { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 1.0, green: 0.878, blue: 0.541, alpha: 1)
            : UIColor(red: 0.141, green: 0.102, blue: 0.0, alpha: 1)
    })

    private static func legible(red: Double, green: Double, blue: Double) -> Color {
        CoverTint.clamp(red: red, green: green, blue: blue).color
    }
}

/// Parses a facet's accent-hue hex string (e.g. `"#2E5AA0"`, from the shared palette hash) into a
/// `Color`. Thin wrapper over `Color(hex:)` so callers read the domain intent at the call site; it
/// lives here because hex parsing is a design-system concern.
func hueColor(_ hex: String) -> Color {
    Color(hex: hex)
}
