import SwiftUI

/// The one canonical, surface-less text-field primitive for ListenUp. Every screen —
/// auth, edit forms, search — composes its fields from this. It owns the chrome a field
/// row needs (leading SF Symbol, secure eye-toggle, search clear button, inline error
/// caption, keyboard config) but renders **no background of its own**. By default it is a
/// `List`/`Form` row: the list supplies the insets, the separator and the grouped surface. Inside
/// `AuthFieldGroup` (the auth screens' own inset group) it draws its padding and hairline
/// separator itself — `AppTextFieldChrome.drawn`, which that group sets.
///
/// Three flavours via `Kind`:
/// - `.secure` — password entry with an eye/eye-slash reveal toggle (defaults to a `lock` icon).
/// - `.search` — query entry with a trailing clear button shown only when non-empty
///   (defaults to a `magnifyingglass` icon).
/// - `.text` — plain entry (no default icon).
///
/// Layout adapts to `label`: with a `label` it's the edit-card column (caption above the
/// field); without one it's the inset-row layout (inline field) used by auth and search.
///
/// The keyboard comes entirely from `entry` (see `TextEntry`): a required parameter, so every
/// field declares what it holds and none can fall back to a default that fits nothing.
struct AppTextField: View {
    enum Kind { case text, secure, search }

    let placeholder: String
    @Binding var text: String
    /// What the field holds — decides keyboard type, content hint, capitalization, autocorrection.
    let entry: TextEntry
    var label: String?
    var icon: String?
    var kind: Kind = .text
    var error: String?
    var axis: Axis = .horizontal
    /// Only `AuthFieldGroup`'s drawn chrome reads this: in a list the list draws the separators.
    var isLast: Bool = true
    /// A plain field that can be emptied with one tap — for a form where a typed value arms an
    /// instruction and emptying it disarms. The button carries the field's name for VoiceOver.
    var clearable: Bool = false
    var submitLabel: SubmitLabel?
    var onSubmit: () -> Void = {}

    @State private var isSecure = true
    /// The icon's column, which grows with the icon.
    @ScaledMetric(relativeTo: .body) private var iconWidth: CGFloat = 22
    @Environment(\.appTextFieldChrome) private var chrome
    @Environment(\.displayScale) private var displayScale
    private var hairline: CGFloat { 1 / max(displayScale, 1) }

    /// Search fields default the return key to `.search`; otherwise an explicit value wins,
    /// falling back to `.return`.
    private var effectiveSubmitLabel: SubmitLabel {
        Self.defaultsToSearchSubmitLabel(explicit: submitLabel, kind: kind) ? .search : (submitLabel ?? .return)
    }

    // MARK: - Pure layout helpers (unit-tested)

    /// The leading SF Symbol to render: an explicit `icon` always wins; otherwise the
    /// `Kind` supplies a sensible default (lock for secure, magnifyingglass for search).
    static func leadingIcon(explicit: String?, kind: Kind) -> String? {
        if let explicit { return explicit }
        switch kind {
        case .secure: return "lock"
        case .search: return "magnifyingglass"
        case .text: return nil
        }
    }

    /// The trailing clear button appears for a search field, or a field marked `clearable`, with
    /// text to clear.
    static func showsClearButton(kind: Kind, text: String, clearable: Bool = false) -> Bool {
        (kind == .search || (kind == .text && clearable)) && !text.isEmpty
    }

    /// A stable a11y/UI-test identifier derived from the placeholder.
    static func accessibilityIdentifier(placeholder: String) -> String {
        "\(placeholder.lowercased().replacingOccurrences(of: " ", with: "_"))_field"
    }

    /// Whether the keyboard return key should default to the `.search` label: true only
    /// for a search field with no explicit `submitLabel`. (`SubmitLabel` isn't `Equatable`,
    /// so the decision is exposed as a predicate the view and tests share.)
    static func defaultsToSearchSubmitLabel(explicit: SubmitLabel?, kind: Kind) -> Bool {
        explicit == nil && kind == .search
    }

    // MARK: - Body

    var body: some View {
        switch chrome {
        case .listRow: listRowBody
        case .drawn: drawnBody
        }
    }

    /// A list row: the list owns insets and separators.
    private var listRowBody: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let label { labelView(label) }
            rowView
            if let error { errorCaption(error) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// Inside `AuthFieldGroup`: the field draws its own padding and hairline separator.
    private var drawnBody: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let label {
                VStack(alignment: .leading, spacing: 4) {
                    labelView(label)
                    rowView
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, Spacing.s)
            } else {
                rowView
                    .frame(minHeight: 52)
                    .padding(.horizontal, Spacing.m)
            }

            if !isLast { separator }
            if let error {
                errorCaption(error)
                    .padding(.horizontal, Spacing.m)
                    .padding(.bottom, Spacing.xs)
            }
        }
    }

    // MARK: - Subviews

    private func labelView(_ label: String) -> some View {
        Text(label)
            .font(.caption)
            .foregroundStyle(Color.secondary)
    }

    private var rowView: some View {
        HStack(spacing: 12) {
            if let leading = Self.leadingIcon(explicit: icon, kind: kind) {
                Image(systemName: leading)
                    .font(.body)
                    .foregroundStyle(error != nil ? .red : Color.secondary)
                    .frame(width: iconWidth)
            }
            control
            accessory
        }
    }

    private var control: some View {
        rawControl
            .font(.body)
            .foregroundStyle(.primary)
            .lineLimit(axis == .vertical ? 3 ... 8 : 1 ... 1)
            .keyboardType(entry.keyboardType)
            .textContentType(entry.contentType)
            .textInputAutocapitalization(entry.capitalization.textInput)
            .autocorrectionDisabled(!entry.autocorrects)
            .submitLabel(effectiveSubmitLabel)
            .onSubmit(onSubmit)
            .accessibilityLabel(placeholder)
            .accessibilityIdentifier(Self.accessibilityIdentifier(placeholder: placeholder))
    }

    @ViewBuilder
    private var rawControl: some View {
        switch kind {
        case .secure:
            if isSecure {
                SecureField(placeholder, text: $text)
            } else {
                TextField(placeholder, text: $text)
            }
        case .search, .text:
            TextField(placeholder, text: $text, axis: axis)
        }
    }

    @ViewBuilder
    private var accessory: some View {
        switch kind {
        case .secure:
            Button { isSecure.toggle() } label: {
                // A 44-point target around a small glyph (HIG, Buttons); it sits in a row at least that tall.
                Image(systemName: isSecure ? "eye.slash" : "eye")
                    .foregroundStyle(.secondary)
                    .frame(width: TapTarget.minimum, height: TapTarget.minimum)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(String(localized: isSecure ? "common.show_password" : "common.hide_password"))
        case .search, .text:
            if Self.showsClearButton(kind: kind, text: text, clearable: clearable) {
                Button { text = "" } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(String(localized: .bulkEditClearField(label ?? placeholder)))
            }
        }
    }

    private var separator: some View {
        Rectangle()
            .fill(Color.luSeparator)
            .frame(height: hairline)
            .padding(.leading, Self.leadingIcon(explicit: icon, kind: kind) == nil ? Spacing.m : 46)
    }

    /// The glyph red, the words primary: system red text on white is 3.57:1, under the 4.5:1 text needs
    /// (HIG, Accessibility); the red glyph and VoiceOver's "Error:" still mark it as an error.
    private func errorCaption(_ message: String) -> some View {
        HStack(spacing: 4) {
            Image(systemName: "exclamationmark.circle.fill")
                .foregroundStyle(.red)
            Text(message)
                .foregroundStyle(Color.primary)
        }
        .font(.caption)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(String(localized: .commonErrorA11Y(message)))
        .accessibilityAddTraits(.isStaticText)
    }
}

/// Who draws a field's insets and separator: the hosting `List`/`Form` (the default), or the field
/// itself inside `AuthFieldGroup`.
enum AppTextFieldChrome {
    case listRow
    case drawn
}

extension EnvironmentValues {
    @Entry var appTextFieldChrome: AppTextFieldChrome = .listRow
}

#Preview("AppTextField") {
    @Previewable @State var email = ""
    @Previewable @State var password = "hunter2"
    @Previewable @State var name = "The Stormlight Archive"
    @Previewable @State var desc = ""
    @Previewable @State var query = "dune"

    return Form {
        Section {
            AuthFieldGroup {
                AppTextField(placeholder: "Email", text: $email, entry: .email, icon: "envelope", isLast: false)
                AppTextField(placeholder: "Password", text: $password, entry: .password, kind: .secure)
            }
        }
        Section {
            AppTextField(placeholder: "Name", text: $name, entry: .words, label: "Name")
            AppTextField(
                placeholder: "Add a description",
                text: $desc,
                entry: .sentences,
                label: "Description",
                axis: .vertical
            )
            AppTextField(placeholder: "Search", text: $query, entry: .search, kind: .search)
            AppTextField(
                placeholder: "Email",
                text: $email,
                entry: .email,
                icon: "envelope",
                error: "That doesn't look right."
            )
        }
    }
}
