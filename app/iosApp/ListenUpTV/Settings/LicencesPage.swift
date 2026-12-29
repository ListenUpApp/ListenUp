import SwiftUI

/// The open source work in this app.
struct LicencesPage: View {
    var body: some View {
        List {
            Section(String(localized: "settings.open_source_licenses").titleStyled) {
                ForEach(LicenseData.all) { library in
                    NavigationLink { LicencePage(library: library) } label: {
                        HStack {
                            Text("\(library.name) \(library.version)")
                            Spacer()
                            Text(library.spdxId).foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
        .frame(maxWidth: 1200)
    }
}

private struct LicencePage: View {
    let library: IosLicense

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 32) {
                Text(library.name).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                Text(library.url).foregroundStyle(.secondary)
                // Each paragraph takes the focus in turn, which is what scrolls on a television.
                ForEach(Array(paragraphs.enumerated()), id: \.offset) { _, words in Text(words).focusable() }
            }
            .frame(width: 1100, alignment: .leading)
            .padding(.vertical, 100)
            .frame(maxWidth: .infinity)
        }
    }

    private var paragraphs: [String] {
        LicenseData.licenseText(for: library.spdxId).components(separatedBy: "\n\n")
    }
}
