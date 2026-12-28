/// What stands in a face without a picture.
enum Initials {
    /// Up to two uppercased initials from a display name; "?" when blank.
    static func of(_ name: String) -> String {
        let letters = name.split(separator: " ").prefix(2).compactMap(\.first).map(String.init).joined().uppercased()
        return letters.isEmpty ? "?" : letters
    }
}
