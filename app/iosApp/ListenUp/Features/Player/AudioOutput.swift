import AVFoundation

/// Where audio is going, for a playback failure's log line: a book that plays through the speaker can fail over
/// Bluetooth (#1839). The kind of output only; a device's name is its owner's business.
nonisolated enum AudioOutput {
    static var current: String {
        let session = AVAudioSession.sharedInstance()
        return describe(ports: session.currentRoute.outputs.map(\.portType), sampleRate: session.sampleRate)
    }

    /// `"BluetoothA2DPOutput at 44100 Hz"`.
    static func describe(ports: [AVAudioSession.Port], sampleRate: Double) -> String {
        let names = ports.isEmpty ? "no output" : ports.map(\.rawValue).joined(separator: " + ")
        return "\(names) at \(Int(sampleRate)) Hz"
    }
}
