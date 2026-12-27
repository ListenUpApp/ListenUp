import SwiftUI
@preconcurrency import Shared

/// Which server to use: those found on the network, or one typed in.
struct SelectServerView: View {
    @State private var viewModel = ServerSelectViewModelWrapper(
        viewModel: KoinHelper.shared.getServerSelectViewModel()
    )
    @State private var isTyping = false
    @FocusState private var focus: Row?

    private enum Row: Hashable {
        case server(String)
        case typed
    }

    var body: some View {
        NavigationStack {
            HStack(alignment: .top, spacing: 100) {
                introduction.frame(width: 560, alignment: .leading)
                servers
            }
            .frame(maxHeight: .infinity, alignment: .top)
            .padding(.top, 120)
            .defaultFocus($focus, .typed)
            .navigationDestination(isPresented: $isTyping) { ServerAddressView() }
        }
        .onAppear {
            viewModel.onManualEntryRequested = { isTyping = true }
            viewModel.startDiscovery()
        }
        // The first one found takes the focus, unless somebody has already moved it.
        .onChange(of: viewModel.servers.first?.id) { old, first in
            if old == nil, let first, focus == .typed { focus = .server(first) }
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
            Text(String(localized: "connect.select_server_subtitle"))
                .foregroundStyle(.secondary)
        }
    }

    private var servers: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(String(localized: "connect.on_your_network").titleStyled)
                .font(.callout)
                .foregroundStyle(.secondary)
            if viewModel.servers.isEmpty {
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
            if let error = viewModel.error {
                Text(error).foregroundStyle(.red)
            }
        }
        .frame(maxWidth: .infinity)
        .focusSection()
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
            Button(action: connect) {
                if viewModel.isLoading { ProgressView() } else { Text(String(localized: "connect.connect")) }
            }
            .disabled(!viewModel.isConnectEnabled)
            if let error = viewModel.error {
                Text(error).foregroundStyle(.red)
            }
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
        }
    }
}

/// Back to choosing a server.
struct ChangeServerButton: View {
    @State private var hasFailed = false

    var body: some View {
        Button(String(localized: "auth.change_server").titleStyled) {
            Task {
                do {
                    try await KoinHelper.shared.getServerConfig().disconnectFromServer()
                } catch {
                    Log.error("Could not leave the server", error: error)
                    hasFailed = true
                }
            }
        }
        .alert(String(localized: "auth.change_server_failed"), isPresented: $hasFailed) {}
    }
}
