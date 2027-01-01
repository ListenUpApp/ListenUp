import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// A window that goes from wide to narrow and back keeps its tab view standing, hosted with the production
/// `SidebarFirstTabBar`.
///
/// The sidebar's tabs are six or more at the top level. UIKit's narrow bar holds five, and on iOS 27 a live tab view
/// that holds more when it turns narrow throws inside UIKit, which takes the whole test run down rather than failing one
/// test. iOS 26 has no sidebar-first placement and doesn't throw.
@MainActor
@Suite("Sidebar-first tab bar", .serialized, .enabled(if: SidebarFirstTabBar.isAvailable))
struct SidebarFirstTabBarTests {
    @Test func narrowingAndWideningTheWindowKeepsTheTabView() async throws {
        let hosted = await HostedView(ShellTabs(), size: CGSize(width: 1032, height: 1376))
        defer { hosted.close() }

        try await turn(hosted, horizontal: .regular, tabs: 6)
        try await turn(hosted, horizontal: .compact, tabs: 4)
        try await turn(hosted, horizontal: .regular, tabs: 6)
        try await turn(hosted, horizontal: .compact, tabs: 4)
    }

    private func turn(_ hosted: HostedView, horizontal: UIUserInterfaceSizeClass, tabs: Int) async throws {
        hosted.window.traitOverrides.horizontalSizeClass = horizontal
        hosted.window.traitOverrides.verticalSizeClass = .regular
        await hosted.settle()
        let bar = try #require(tabBarController(under: hosted.window.rootViewController))
        #expect(bar.tabs.count == tabs)
        #expect(bar.traitCollection.horizontalSizeClass == horizontal)
    }

    private func tabBarController(under root: UIViewController?) -> UITabBarController? {
        guard let root else { return nil }
        if let bar = root as? UITabBarController { return bar }
        return root.children.lazy.compactMap { tabBarController(under: $0) }.first
    }
}

/// The shell's tab set in outline: four tabs at every width, two more beside the sidebar.
private struct ShellTabs: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @State private var selection = ShellTab.home

    private var usesSidebar: Bool {
        MainShellModel.usesSidebar(horizontalSizeClass: horizontalSizeClass, verticalSizeClass: verticalSizeClass)
    }

    var body: some View {
        TabView(selection: $selection) {
            tab(.home)
            tab(.library)
            tab(.discover)
            if usesSidebar {
                tab(.downloads)
                tab(.settings)
            }
            tab(.search)
        }
        .tabViewStyle(.sidebarAdaptable)
        .modifier(SidebarFirstTabBar(usesSidebar: usesSidebar))
    }

    private func tab(_ tab: ShellTab) -> some TabContent<ShellTab> {
        SwiftUI.Tab(tab.title, systemImage: "book", value: tab) { Text(tab.title) }
    }
}
