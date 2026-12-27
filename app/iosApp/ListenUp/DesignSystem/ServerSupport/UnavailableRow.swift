import SwiftUI

/// A list row for an option the connected server can't do yet.
///
/// Its tile and its control fade; its name, and the reason under it, don't. The control is a picture of the value the
/// option has. The whole row is one button that explains, for a finger and for VoiceOver alike, so it isn't marked as
/// disabled: VoiceOver would call it dimmed and leave its hint out.
struct UnavailableRow: View {
    enum Tile {
        case settings(systemImage: String, tint: Color)
        case icon(systemImage: String)
    }

    /// The control the row has while the option works, with the value it shows.
    enum Control: Equatable {
        case toggle(isOn: Bool)
        /// A menu's current choice.
        case menu(String)
        /// A date picker's day or time.
        case date(String)
        case text(String)

        /// The value as VoiceOver says it.
        var spoken: String {
            switch self {
            case .toggle(true): String(localized: "server_support.state_on")
            case .toggle(false): String(localized: "server_support.state_off")
            case .menu(let value), .date(let value), .text(let value): value
            }
        }
    }

    let title: String
    let control: Control
    var tile: Tile?
    let availability: OptionAvailability
    let explain: () -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        Button(action: explain) {
            layout
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .speaksReason(title, value: control.spoken, availability: availability)
    }

    /// A switch is narrow, so it sits beside the words. A value is as wide as it is, so it shares a line with the name
    /// only and the reason gets the full width under both. At the accessibility sizes the control goes under the words
    /// and the tile steps aside, as `ToggleRow`'s does.
    @ViewBuilder
    private var layout: some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: Spacing.xs) {
                words
                picture
            }
        } else if case .toggle = control {
            HStack(spacing: Spacing.s) {
                labelled { words }
                Spacer(minLength: 0)
                picture
            }
        } else {
            HStack(spacing: Spacing.s) {
                labelled { wordsUnderValue }
            }
        }
    }

    @ViewBuilder
    private func labelled(@ViewBuilder _ words: () -> some View) -> some View {
        switch tile {
        case .settings(let systemImage, let tint):
            Label {
                words()
            } icon: {
                SettingsIconTile(systemImage: systemImage, tint: tint).opacity(UnavailableStyle.opacity)
            }
        case .icon(let systemImage):
            IconTile(systemImage: systemImage).opacity(UnavailableStyle.opacity)
            words()
        case nil:
            words()
        }
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).foregroundStyle(Color.primary)
            UnavailableReason(availability: availability)
        }
        .multilineTextAlignment(.leading)
    }

    private var wordsUnderValue: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
                Text(title).foregroundStyle(Color.primary).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                picture.multilineTextAlignment(.trailing)
            }
            UnavailableReason(availability: availability).multilineTextAlignment(.leading)
        }
    }

    @ViewBuilder
    private var picture: some View {
        switch control {
        case .toggle(let isOn):
            // A disabled switch fades by itself.
            Toggle(title, isOn: .constant(isOn))
                .labelsHidden()
                .disabled(true)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        case .menu(let value):
            MenuValueLabel(value: value).opacity(UnavailableStyle.opacity)
        case .date(let value):
            Text(value)
                .padding(.horizontal, Spacing.s)
                .padding(.vertical, Spacing.xxs)
                .background(Color.luFill, in: .capsule)
                .opacity(UnavailableStyle.opacity)
        case .text(let value):
            Text(value).foregroundStyle(Color.secondary).opacity(UnavailableStyle.opacity)
        }
    }
}

/// A text button for something the connected server can't do yet: faded, over the reason, and it explains when tapped.
struct UnavailableButton: View {
    let title: String
    let availability: OptionAvailability
    let explain: () -> Void

    var body: some View {
        Button(action: explain) {
            VStack(spacing: 2) {
                Text(title)
                    .font(.subheadline)
                    .foregroundStyle(Color.primary)
                    .opacity(UnavailableStyle.opacity)
                UnavailableReason(availability: availability)
            }
            .multilineTextAlignment(.center)
            .frame(minHeight: TapTarget.minimum)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .speaksReason(title, availability: availability)
    }
}

/// The reason as a menu item, right under the grayed items it belongs to: those can't be tapped, so this one explains
/// for them. HIG, Menus: "Show people when a menu item is unavailable."
struct UnavailableReasonMenuItem: View {
    let availability: OptionAvailability
    let explain: () -> Void

    var body: some View {
        if let reason = availability.reason {
            Button(action: explain) { Label(reason, systemImage: "info.circle") }
        }
    }
}

/// The one line that says why. Its ink is the darker secondary: it has to be read, not only noticed.
struct UnavailableReason: View {
    let availability: OptionAvailability

    var body: some View {
        if let reason = availability.reason {
            Text(reason)
                .font(.footnote)
                .foregroundStyle(Color.luOnWashSecondary)
        }
    }
}

/// A menu's current choice at the end of its row, as the system draws a menu picker's.
struct MenuValueLabel: View {
    let value: String
    /// The tint where the menu works; the secondary ink where the label is only a picture of one.
    var ink: Color = .secondary

    var body: some View {
        HStack(spacing: Spacing.xxs) {
            Text(value)
            Image(systemName: "chevron.up.chevron.down")
                .imageScale(.small)
                .accessibilityHidden(true)
        }
        .foregroundStyle(ink)
    }
}

enum UnavailableStyle {
    /// How far the parts of an unavailable option that are only a picture fade.
    static let opacity = 0.4
}

extension View {
    /// Makes a button for an unavailable option one stop: "Bedtime. Off, Needs ListenUp server 0.9.21 or newer. Button.
    /// Shows what it needs."
    func speaksReason(
        _ name: String, value: String? = nil, availability: OptionAvailability
    ) -> some View {
        accessibilityLabel(name)
            .accessibilityValue([value, availability.reason].compactMap(\.self).joined(separator: ", "))
            .accessibilityHint(String(localized: "server_support.row_hint_ios"))
    }
}

#Preview("UnavailableRow") {
    Form {
        UnavailableRow(
            title: "Bedtime", control: .toggle(isOn: false),
            tile: .settings(systemImage: "moon.fill", tint: .purple),
            availability: .needsNewerServer(needed: "0.9.21", running: "0.9.1", isAdmin: true), explain: {}
        )
        UnavailableRow(
            title: "Store region", control: .menu("United States"), availability: .serverUnknown, explain: {}
        )
    }
}
