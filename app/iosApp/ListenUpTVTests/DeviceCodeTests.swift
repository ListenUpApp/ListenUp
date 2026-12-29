import CoreImage
import Foundation
import ListenupContract
@preconcurrency import Shared
import Testing
@testable import ListenUpTV

@Suite("The sign-in code")
struct DeviceCodeTests {
    private static let link = "https://link.listenup.audio/o?t=device&code=K7QF2M9X&n=Home"

    @Test func aCodeIsShownWithItsLink() {
        let state = DeviceCodeUiStateShowing(code: "K7QF-2M9X", link: Self.link, isOffline: false)
        #expect(DeviceCodePage(state) == .code("K7QF-2M9X", link: Self.link))
    }

    /// Nobody can approve a code the server can't be asked about, so it is taken away.
    @Test func aCodeIsTakenAwayOnceTheConnectionIsLost() {
        let state = DeviceCodeUiStateShowing(code: "K7QF-2M9X", link: Self.link, isOffline: true)
        #expect(DeviceCodePage(state) == .unreachable)
    }

    @Test func beingSignedInGreetsTheirFirstName() {
        let state = DeviceCodeUiStateSignedIn(userId: "u1", name: "Ines Moreau")
        #expect(DeviceCodePage(state) == .signedIn(firstName: "Ines"))
    }

    @Test func voiceOverReadsTheCodeLetterByLetter() {
        #expect(CodeView.spoken("K7QF-2M9X") == "K, 7, Q, F. 2, M, 9, X")
    }

    @Test func aPhoneReadsTheLinkFromThePicture() throws {
        #expect(try Self.read(QRPicture.make(of: Self.link)) == [Self.link])
    }

    @Test func aPhoneReadsTheSetupGuideFromThePicture() throws {
        #expect(try Self.read(QRPicture.make(of: SetupGuide.link)) == [SetupGuide.link])
    }

    @Test func theSetupSentenceSetsItsAddressApart() throws {
        let sentence = SetupGuideText.elsewhere
        let address = try #require(sentence.range(of: "listenup.audio/setup"))
        #expect(sentence[address].inlinePresentationIntent == .stronglyEmphasized)
    }

    /// What a phone's camera makes of a code.
    private static func read(_ code: CGImage?) throws -> [String] {
        let picture = try #require(code)
        // One pixel a square is too small for the reader, and it needs the quiet edge the page draws around the picture.
        let enlarged = CIImage(cgImage: picture).samplingNearest().transformed(by: .init(scaleX: 10, y: 10))
        let edge = CIImage(color: .white).cropped(to: enlarged.extent.insetBy(dx: -60, dy: -60))
        let page = enlarged.composited(over: edge)
        let reader = try #require(CIDetector(ofType: CIDetectorTypeQRCode, context: nil))
        return reader.features(in: page).compactMap { ($0 as? CIQRCodeFeature)?.messageString }
    }
}
