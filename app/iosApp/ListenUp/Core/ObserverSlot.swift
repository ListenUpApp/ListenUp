/// Holds a lazily created screen-scoped observer (or tuple of observers) across SwiftUI re-renders.
///
/// Stored in `@State` as a lightweight empty box (`nonisolated init()`), then populated once on the first
/// `@MainActor` `body` pass without mutating `@State` or allocating wasted instances on parent redraws.
/// Changing `id` replaces the stored value immediately, releasing the previous observer (and its
/// `FlowBridge` / owned Kotlin ViewModel). Releasing the slot runs `isolated deinit` on `@MainActor`.
final class ObserverSlot<ID: Equatable, Value> {
    private var entry: (id: ID, value: Value)?

    nonisolated init() {}

    func resolve(id: ID, make: () -> Value) -> Value {
        if let entry, entry.id == id {
            return entry.value
        }
        let created = make()
        entry = (id, created)
        return created
    }

    isolated deinit {}
}
