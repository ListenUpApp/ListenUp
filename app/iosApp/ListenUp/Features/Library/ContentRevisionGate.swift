/// Remembers the last `LibraryUiState.Loaded.contentRevision` applied, so an observer re-maps the
/// bridged content lists only when the shared ViewModel says they changed. Pure, so it's unit-tested
/// without live Kotlin state.
struct ContentRevisionGate {
    private(set) var applied: Int64?

    /// Records `revision` and returns true when it differs from the last one applied.
    mutating func advance(to revision: Int64) -> Bool {
        guard revision != applied else { return false }
        applied = revision
        return true
    }
}
