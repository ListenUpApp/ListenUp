import SwiftUI

/// A settings row label: a tinted rounded SF-icon tile leading a title (and optional
/// subtitle), matching the mockup's `IconTile` + `SRow` vocabulary in native form.
///
/// Tiles take a per-category *system* colour, as the Settings app does, never the brand coral: the
/// coral is for actions, and a white glyph on the dark coral would sit at 2.85:1 (HIG, Color: "use
/// system colors, which already define variants for all these contexts"; HIG, Branding: "Apply your
/// app's accent color judiciously").
struct SettingsLabel: View {
    let title: String
    var subtitle: String?
    let systemImage: String
    let tint: Color

    var body: some View {
        Label {
            VStack(alignment: .leading, spacing: 1) {
                Text(title).foregroundStyle(.primary)
                if let subtitle {
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        } icon: {
            SettingsIconTile(systemImage: systemImage, tint: tint)
        }
    }
}

/// The tinted tile a settings row, and a search result that leads to one, starts with.
struct SettingsIconTile: View {
    let systemImage: String
    let tint: Color

    var body: some View {
        RoundedRectangle(cornerRadius: Radius.s, style: .continuous)
            .fill(tint)
            .frame(width: 29, height: 29)
            .overlay {
                // Scaled to fit a fixed box, so a wide symbol ("textformat.abc") shrinks
                // into the tile instead of overflowing it.
                Image(systemName: systemImage)
                    .resizable()
                    .scaledToFit()
                    .fontWeight(.semibold)
                    .foregroundStyle(.white)
                    .frame(width: 20, height: 16)
            }
            .accessibilityHidden(true)
    }
}
