import CoreImage.CIFilterBuiltins
import SwiftUI

/// A code for a phone to scan, or to type.
struct CodeView: View {
    let observer: DeviceCodeObserver
    /// Whether others already use this television.
    var isJoining = false
    var offersOtherServer = true
    let onPassword: () -> Void

    /// Swaps the picture and the words, so neither wears its shape into the panel.
    @State private var isPictureLeading = true
    private static let swapInterval: Duration = .seconds(60)
    static let pictureSize: CGFloat = 620

    var body: some View {
        if observer.page == .declined {
            MessageView(
                title: String(localized: "device_sign_in.tv_declined_title").titleStyled,
                text: String(localized: "device_sign_in.tv_declined_text")
            ) {
                Button(String(localized: "device_sign_in.tv_new_code").titleStyled) { observer.newCode() }
                passwordButton
                if offersOtherServer { ChangeServerButton() }
            }
        } else {
            HStack(spacing: 100) {
                if isPictureLeading { picture }
                words
                if !isPictureLeading { picture }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .task {
                while !Task.isCancelled {
                    try? await Task.sleep(for: Self.swapInterval)
                    if !Task.isCancelled { isPictureLeading.toggle() }
                }
            }
        }
    }

    private var picture: some View {
        ZStack {
            if case .code(_, let link) = observer.page, let image = QRPicture.make(of: link) {
                QRPlate(picture: image)
            } else {
                RoundedRectangle(cornerRadius: Radius.xxl).fill(Color(white: 0.12))
                ProgressView()
            }
        }
        .frame(width: Self.pictureSize, height: Self.pictureSize)
        .accessibilityHidden(true)
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: 24) {
            Text(title).font(.title2.bold()).accessibilityAddTraits(.isHeader)
            if let name = observer.serverName {
                Text(String(localized: .deviceSignInTvServer(name))).foregroundStyle(.secondary)
            }
            Text(explanation)
            if case .code(let code, _) = observer.page {
                Text(verbatim: code)
                    .font(.title.bold().monospaced())
                    .accessibilityLabel(String(localized: .deviceSignInTvCodeSpoken(Self.spoken(code))))
                Text(verbatim: "\(cantScan) \(String(localized: "device_sign_in.tv_type"))")
                    .foregroundStyle(.secondary)
                    .accessibilityLabel("\(cantScan) \(String(localized: "device_sign_in.tv_type_spoken"))")
            }
            HStack(spacing: 32) {
                passwordButton.disabled(observer.page == .unreachable)
                if offersOtherServer { ChangeServerButton() }
            }
            .padding(.top, Spacing.m)
        }
        .frame(maxWidth: 940, alignment: .leading)
        .focusSection()
    }

    private var passwordButton: some View {
        Button(String(localized: "device_sign_in.tv_password").titleStyled, action: onPassword)
    }

    private var cantScan: String { String(localized: "device_sign_in.tv_cant_scan") }

    private var title: String {
        switch observer.page {
        case .unreachable: String(localized: "device_sign_in.tv_lost_panel").titleStyled
        case .toldToWait: String(localized: "device_sign_in.tv_wait_panel").titleStyled
        default:
            isJoining
                ? String(localized: "device_sign_in.tv_title_add").titleStyled
                : String(localized: "device_sign_in.tv_title").titleStyled
        }
    }

    private var explanation: String {
        switch observer.page {
        case .unreachable: String(localized: "device_sign_in.tv_lost_text")
        case .toldToWait: String(localized: "device_sign_in.tv_wait_text")
        default:
            isJoining ? String(localized: "device_sign_in.tv_scan_add") : String(localized: "device_sign_in.tv_scan")
        }
    }

    /// The code letter by letter, with a stop between its halves.
    static func spoken(_ code: String) -> String {
        code.split(separator: "-").map { $0.map(String.init).joined(separator: ", ") }.joined(separator: ". ")
    }
}

/// A code on the quiet edge a phone needs around it.
struct QRPlate: View {
    let picture: CGImage

    var body: some View {
        Image(decorative: picture, scale: 1)
            .interpolation(.none)
            .resizable()
            .padding(44)
            // Light grey, not white: it may stand here for a while.
            .background(Color(white: 0.8), in: RoundedRectangle(cornerRadius: Radius.xxl))
    }
}

/// Draws a link as a QR code, one pixel for each square.
enum QRPicture {
    static func make(of link: String) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(link.utf8)
        filter.correctionLevel = "M"
        let colours = CIFilter.falseColor()
        colours.inputImage = filter.outputImage
        colours.color0 = .black
        colours.color1 = .clear
        guard let output = colours.outputImage else { return nil }
        return CIContext().createCGImage(output, from: output.extent)
    }
}
