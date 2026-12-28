import SwiftUI
import ListenupContract
@preconcurrency import Shared

/// Every place in the app, in Apple's own sidebar. Back opens it, and from there leaves the app.
struct LibraryTabs: View {
    /// Whether the sign-in has lapsed. The library stays; new things wait.
    let isSignedOut: Bool

    @State private var person = PersonObserver()
    @State private var place = Tabs.home

    private enum Tabs: Hashable { case person, home, books }

    var body: some View {
        TabView(selection: $place) {
            Tab(value: Tabs.person) {
                YourPage(person: person.face)
            } label: {
                Label {
                    Text(person.face.firstName.isEmpty ? person.face.shownName : person.face.firstName)
                } icon: {
                    Image(systemName: "person.crop.circle.fill")
                }
            }
            Tab(String(localized: "common.home"), systemImage: "house.fill", value: Tabs.home) {
                HomeView(isSignedOut: isSignedOut)
            }
            TabSection(String(localized: "common.library")) {
                Tab(String(localized: "library.books"), systemImage: "book.closed.fill", value: Tabs.books) {
                    BooksView(isSignedOut: isSignedOut)
                }
            }
        }
        .tabViewStyle(.sidebarAdaptable)
    }
}

/// Whose library is open.
@Observable
final class PersonObserver {
    private(set) var face = ProfileFaceValue(id: "", name: "", firstName: "", userId: "")

    private let bridge = FlowBridge()

    init(users: UserRepository = KoinHelper.shared.getUserRepository()) {
        bridge.bind(users.observeCurrentUser()) { [weak self] user in
            guard let user else { return }
            let name = user.displayName
            self?.face = ProfileFaceValue(
                id: user.idString, name: name, firstName: name.split(separator: " ").first.map(String.init) ?? "",
                userId: user.idString
            )
        }
    }
}

/// The open person's own page: changing to somebody else, and signing out.
private struct YourPage: View {
    let person: ProfileFaceValue

    @State private var asksToSignOut = false

    var body: some View {
        HStack(alignment: .top, spacing: 100) {
            VStack(alignment: .leading, spacing: 32) {
                FaceView(face: person, size: 200)
                Text(person.shownName).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                Spacer()
                Text(String(localized: "tv.settings_elsewhere")).foregroundStyle(.secondary)
            }
            .frame(width: 560, alignment: .leading)
            VStack(spacing: 24) {
                row(String(localized: "profiles.menu_switch")) { IosProfiles.shared.screens.switchProfile() }
                row(String(localized: "tv.sign_out_of")) { asksToSignOut = true }
            }
            .focusSection()
        }
        .padding(.top, 100)
        .frame(maxHeight: .infinity, alignment: .top)
        .alert(String(localized: "tv.sign_out_of").titleStyled, isPresented: $asksToSignOut) {
            Button(String(localized: "common.sign_out").titleStyled, role: .destructive) {
                IosProfiles.shared.screens.signOut()
            }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: {
            Text(
                IosProfiles.shared.screens.isShared
                    ? String(localized: "tv.sign_out_text_shared") : String(localized: "tv.sign_out_text")
            )
        }
    }

    private func row(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title.titleStyled).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// The line over a page when the sign-in has lapsed, with the way back in, and whatever else the page has to say there.
struct SignInAgain<Extra: View>: View {
    let isSignedOut: Bool
    @ViewBuilder let extra: Extra

    @State private var isSigningIn = false
    @State private var welcome = WelcomeHold()

    var body: some View {
        HStack(spacing: 32) {
            Spacer()
            if isSignedOut {
                Text(String(localized: "shell.session_lapsed_title")).foregroundStyle(.secondary)
                Button(String(localized: "auth.sign_in").titleStyled) { isSigningIn = true }
            } else {
                extra
            }
        }
        .focusSection()
        .fullScreenCover(isPresented: $isSigningIn) {
            SignInView(welcome: welcome, isInLibrary: !isSignedOut).background(.black)
        }
        .onChange(of: isSignedOut || welcome.isCodeOnScreen) { _, isStillNeeded in
            if !isStillNeeded { isSigningIn = false }
        }
    }
}
