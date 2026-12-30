import SwiftUI
@preconcurrency import Shared

/// Which server to use: those found on the network, or one typed in.
struct SelectServerView: View {
    /// The way back to the others who use this television, if there are any.
    var onBack: (() -> Void)?

    @Environment(\.scenePhase) private var scenePhase
    @State private var viewModel = ServerSelectViewModelWrapper(
        viewModel: KoinHelper.shared.getServerSelectViewModel()
    )
    @State private var isTyping = false
    /// Keeps the page as it is while it looks again, so that Rescan stays under the focus.
    @State private var hasRescanned = false
    @FocusState private var focus: Row?

    private enum Row: Hashable {
        case server(String)
        case typed
        case rescan
    }

    var body: some View {
        NavigationStack {
            HStack(alignment: .top, spacing: 100) {
                introduction.frame(width: 560, alignment: .leading)
                ScrollView { servers }.scrollClipDisabled()
            }
            .frame(maxHeight: .infinity, alignment: .top)
            .padding(.top, 120)
            .defaultFocus($focus, .typed)
            // On this page, not around all of them: from the address, Back leads here.
            .onExitCommand(perform: onBack)
            .navigationDestination(isPresented: $isTyping) { ServerAddressView() }
        }
        .onAppear {
            viewModel.onManualEntryRequested = { isTyping = true }
            viewModel.startDiscovery()
        }
        .onChange(of: scenePhase, initial: true) { _, phase in viewModel.appChanged(isActive: phase == .active) }
        // The first one found takes the focus, unless somebody has already moved it.
        .onChange(of: viewModel.servers.first?.id) { old, first in
            if old == nil, let first, focus == .typed || focus == .rescan { focus = .server(first) }
        }
        .onChange(of: viewModel.foundNothing) { _, foundNothing in
            if foundNothing { VoiceOverAnnouncement.post(String(localized: "connect.no_servers_found")) }
        }
    }

    private var introduction: some View {
        VStack(alignment: .leading, spacing: 20) {
            Image(.brandMark)
                .resizable()
                .scaledToFit()
                .frame(width: 170)
                .accessibilityHidden(true)
            Text(String(localized: "connect.select_server").titleStyled)
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            if viewModel.foundNothing || isLookingAgain {
                SetupGuideCode()
            } else {
                Text(String(localized: "connect.select_server_subtitle"))
                    .foregroundStyle(.secondary)
                Text(SetupGuideText.elsewhere)
                    .foregroundStyle(.secondary)
                    .padding(.top, Spacing.xl)
            }
        }
    }

    private var servers: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(String(localized: "connect.on_your_network").titleStyled)
                .font(.callout)
                .foregroundStyle(.secondary)
            if viewModel.foundNothing || isLookingAgain {
                nothingFound
            } else if viewModel.isDiscovering, viewModel.servers.isEmpty {
                Text(String(localized: "connect.searching")).foregroundStyle(.secondary)
            }
            ForEach(viewModel.servers) { server in
                Button { viewModel.selectServer(server) } label: {
                    HStack {
                        Label(server.name, systemImage: "server.rack")
                        Spacer()
                        if viewModel.selectedServerId == server.id, viewModel.isConnecting {
                            ProgressView()
                        } else {
                            Text(server.host).foregroundStyle(.secondary)
                        }
                    }
                }
                .focused($focus, equals: .server(server.id))
            }
            Button { viewModel.requestManualEntry() } label: {
                Label(String(localized: "connect.add_server_manually").titleStyled, systemImage: "globe")
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .focused($focus, equals: .typed)
            .padding(.top, Spacing.l)
            if offersRescan { rescan }
            if let error = viewModel.error { ProblemText(text: error) }
        }
        .frame(maxWidth: .infinity)
        .focusSection()
    }

    private var nothingFound: some View {
        VStack(alignment: .leading, spacing: Spacing.m) {
            Text(String(localized: isLookingAgain ? "connect.searching" : "connect.no_servers_found"))
                .font(.title3.weight(.semibold))
                .accessibilityAddTraits(.isHeader)
            Text(String(localized: "connect.no_servers_needs"))
            Text(String(localized: "connect.no_servers_joining_tv")).foregroundStyle(.secondary)
            Text(String(localized: "connect.no_servers_running")).foregroundStyle(.secondary)
        }
    }

    private var isLookingAgain: Bool {
        hasRescanned && viewModel.isDiscovering && viewModel.servers.isEmpty
    }

    private var offersRescan: Bool {
        viewModel.servers.isEmpty && (viewModel.foundNothing || hasRescanned)
    }

    /// Never disabled: a button that greys out while it works would drop the focus.
    private var rescan: some View {
        Button {
            guard !viewModel.isDiscovering else { return }
            hasRescanned = true
            viewModel.refresh()
        } label: {
            Label(String(localized: "connect.rescan").titleStyled, systemImage: "arrow.clockwise")
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .focused($focus, equals: .rescan)
    }
}

/// The setup guide for a phone to scan, with its address for anybody who can't.
private struct SetupGuideCode: View {
    private static let pictureSize: CGFloat = 407

    var body: some View {
        Text(String(localized: "connect.setup_guide_scan"))
            .foregroundStyle(.secondary)
        if let picture = QRPicture.make(of: SetupGuide.link) {
            QRPlate(picture: picture)
                .frame(width: Self.pictureSize, height: Self.pictureSize)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(String(localized: .connectSetupGuideQrA11Y(SetupGuide.address)))
                .accessibilityAddTraits(.isImage)
        }
        Text(verbatim: SetupGuide.address).bold()
    }
}

/// What a television says about the setup guide, which it can't open itself.
enum SetupGuideText {
    /// "No server yet? On your phone or computer, open listenup.audio/setup", with the address set apart.
    static var elsewhere: AttributedString {
        var text = AttributedString(String(localized: .connectSetupGuideElsewhere(SetupGuide.address)))
        if let address = text.range(of: SetupGuide.address) {
            text[address].inlinePresentationIntent = .stronglyEmphasized
            text[address].foregroundColor = .primary
        }
        return text
    }
}

/// The one long thing anybody has to type on a television, once.
private struct ServerAddressView: View {
    @State private var viewModel = ServerConnectViewModelWrapper(
        viewModel: KoinHelper.shared.getServerConnectViewModel()
    )

    var body: some View {
        VStack(spacing: 28) {
            Text(String(localized: "connect.server_url"))
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            TextField(String(localized: "connect.server_url_placeholder"), text: $viewModel.serverUrl)
                .keyboardType(.URL)
                .textContentType(.URL)
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
                .onSubmit(connect)
            Text(String(localized: "connect.server_url_hint")).foregroundStyle(.secondary)
            // Not disabled while it tries, which would send the focus elsewhere: `connect` ignores the press.
            Button(action: connect) {
                if viewModel.isLoading { ProgressView() } else { Text(String(localized: "connect.connect")) }
            }
            .disabled(!viewModel.hasAddress)
            .accessibilityLabel(String(localized: "connect.connect"))
            .accessibilityValue(viewModel.isLoading ? String(localized: "common.accessibility_loading") : "")
            if let error = viewModel.error { ProblemText(text: error) }
        }
        .frame(maxWidth: 1080)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func connect() {
        if viewModel.isConnectEnabled { viewModel.onConnectClicked() }
    }
}

/// A server nobody has set up. That takes a keyboard, so it is done elsewhere.
struct ServerNotSetUpView: View {
    /// The way back to the others who use this television, if there are any.
    var onBack: (() -> Void)?

    var body: some View {
        MessageView(title: String(localized: "tv.not_set_up"), text: String(localized: "tv.not_set_up_text")) {
            Button(String(localized: "common.try_again").titleStyled) {
                Task {
                    do {
                        _ = try await KoinHelper.shared.getAuthSession().checkServerStatus()
                    } catch {
                        Log.error("Could not ask the server whether it is set up", error: error)
                    }
                }
            }
            ChangeServerButton()
            if let onBack { Button(String(localized: "profiles.back_to_list").titleStyled, action: onBack) }
        }
        .onExitCommand(perform: onBack)
    }
}

/// Back to choosing a server. It asks first: the way to this one is forgotten, and finding it may take typing.
struct ChangeServerButton: View {
    @State private var asks = false
    @State private var hasFailed = false

    var body: some View {
        Button(String(localized: "auth.change_server").titleStyled) { asks = true }
            .alert(String(localized: "tv.change_server_question").titleStyled, isPresented: $asks) {
                Button(String(localized: "common.cancel"), role: .cancel) {}
                Button(String(localized: "auth.change_server").titleStyled, action: leave)
            } message: {
                Text(String(localized: "tv.change_server_text"))
            }
            .alert(String(localized: "auth.change_server_failed"), isPresented: $hasFailed) {}
    }

    private func leave() {
        Task {
            do {
                try await KoinHelper.shared.getServerConfig().disconnectFromServer()
            } catch {
                Log.error("Could not leave the server", error: error)
                hasFailed = true
            }
        }
    }
}
