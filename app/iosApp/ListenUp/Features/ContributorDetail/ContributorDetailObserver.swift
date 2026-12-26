import ListenupContract
import SwiftUI
import Shared

/// Observes `ContributorDetailViewModel` — flattens the sealed
/// `ContributorDetailUiState` into flat `@Observable` properties, plus a
/// `navActions` secondary flow. Thin over `FlowBridge`.
@Observable
final class ContributorDetailObserver {
    // MARK: - Flattened state

    private(set) var isLoading: Bool = true
    private(set) var error: String?
    /// Terminal: the contributor has no live local row (merged away or genuinely missing).
    private(set) var notFound: Bool = false
    private(set) var roleSections: [RoleSectionRow] = []
    private(set) var bookProgress: [String: ListeningProgress] = [:]
    private(set) var isDeleting: Bool = false
    /// Why the last delete was refused, shown until dismissed; nil when there is nothing to say.
    private(set) var deleteRefusal: String?
    /// May edit this contributor and match its metadata (Edit metadata).
    private(set) var canEditMetadata: Bool = false
    /// May delete this contributor (Curate library).
    private(set) var canCurateLibrary: Bool = false
    /// Whether the server can keep how the photo is framed.
    private(set) var photoFraming = OptionAvailability.available
    /// How many books this AI voice narrates, when they may be marked as narrated by AI; nil for a person.
    private(set) var aiVoiceBooks: Int?
    private(set) var isMarkingAiVoice = false
    private(set) var series: [SeriesRow] = []
    private(set) var totalDuration: String = ""
    private(set) var bookCount: Int = 0
    private(set) var roles: [RoleChip.Kind] = []

    /// Whether the delete-confirmation dialog should show. Wrapper-held input
    /// state — the ViewModel has no "confirming" state; `confirmDelete()` deletes
    /// immediately, so the confirmation step lives here.
    private(set) var showDeleteConfirmation: Bool = false

    // MARK: - Projected from `Contributor`

    // Native value projections set once in `apply`, never re-bridged in `body`. The view
    // reads `aliases` twice per render — as computed accessors over the raw Kotlin
    // `Contributor` each read re-bridged the full alias list across the K/N boundary.
    private(set) var name: String = ""
    private(set) var bio: String?
    private(set) var imagePath: String?
    /// How the photo sits in the hero circle; nil is the centre crop.
    private(set) var imageFrame: ImageFrameValue?
    private(set) var aliases: [String] = []
    private(set) var birthDate: String?
    private(set) var deathDate: String?
    private(set) var website: String?

    private let viewModel: ContributorDetailViewModel
    private let bridge = FlowBridge()
    /// Fired once the ViewModel signals, via `navActions`, that the contributor is gone.
    private var onDeletedCallback: (() -> Void)?

    init(viewModel: ContributorDetailViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.navActions) { [weak self] in self?.applyNavAction($0) }
    }

    // MARK: - Actions

    func loadContributor(contributorId: String) {
        viewModel.loadContributor(contributorId: contributorId)
    }

    /// Show the delete-confirmation dialog.
    func onDeleteContributor() {
        showDeleteConfirmation = true
    }

    /// Dismiss the delete-confirmation dialog without deleting.
    func onDismissDelete() {
        showDeleteConfirmation = false
    }

    /// Adjust Photo is offered to those who may edit the contributor, when there is a photo to adjust.
    var canAdjustPhoto: Bool { Self.canAdjustPhoto(canEditMetadata: canEditMetadata, imagePath: imagePath) }

    /// Pure, so the menu decision is unit-tested without live Kotlin state.
    static func canAdjustPhoto(canEditMetadata: Bool, imagePath: String?) -> Bool {
        canEditMetadata && imagePath?.isEmpty == false
    }

    /// Saves a new frame from the menu's Move and Scale, at once and offline-first. Fire-and-forget: a failure
    /// reaches the global error alert.
    func adjustPhoto(_ frame: ImageFrameValue) {
        viewModel.adjustPhoto(frame: frame.kotlin)
    }

    /// Confirm deletion. `onDeleted` fires once the ViewModel signals completion
    /// via its `navActions` flow.
    func onConfirmDelete(_ onDeleted: @escaping () -> Void) {
        onDeletedCallback = onDeleted
        showDeleteConfirmation = false
        viewModel.confirmDelete()
    }

    /// Marks every book of this AI voice as narrated by AI. `onGone` fires if that leaves the contributor with no
    /// books and it is removed. A failure reaches the global error alert.
    func markAiVoiceBooks(_ onGone: @escaping () -> Void) {
        onDeletedCallback = onGone
        viewModel.markAiVoiceBooks()
    }

    /// The refusal was read: the ViewModel clears it, and the next state hides the alert.
    func dismissDeleteRefusal() {
        viewModel.dismissDeleteError()
    }

    // MARK: - State mapping

    func apply(_ state: ContributorDetailUiState) {
        switch state.sealedType() {
        case .idle, .loading:
            isLoading = true
            error = nil
            notFound = false
        case .notFound:
            isLoading = false
            error = nil
            notFound = true
        case .ready(let rType):
            let r = rType.value
            isLoading = false
            error = nil
            notFound = false
            let contributor = r.contributor
            name = contributor.name
            bio = contributor.descriptionText
            imagePath = contributor.imagePath
            imageFrame = ImageFrameValue(contributor.imageFrame)
            aliases = Array(contributor.aliases)
            birthDate = contributor.birthDate
            deathDate = contributor.deathDate
            website = contributor.website
            roleSections = r.roleSections.map { RoleSectionRow($0) }
            bookProgress = ListeningProgress.byBookId(r.bookProgress)
            isDeleting = r.isDeleting
            deleteRefusal = r.deleteError
            canEditMetadata = r.canEditMetadata
            canCurateLibrary = r.canCurateLibrary
            photoFraming = OptionAvailability(r.photoFraming)
            aiVoiceBooks = r.aiVoice.map { Int($0.books) }
            isMarkingAiVoice = r.aiVoice?.isMarking ?? false
            series = r.series.map { SeriesRow($0) }
            totalDuration = r.formatTotalDuration()
            bookCount = Int(r.bookCount)
            roles = r.roleSections.map { roleKind(for: $0.role) }
        case .error(let errType):
            let err = errType.value
            isLoading = false
            error = err.message
            notFound = false
        }
    }

    private func applyNavAction(_ action: ContributorDetailNavAction) {
        switch action.sealedType() {
        case .deleted:
            onDeletedCallback?()
        }
    }

    /// Maps a role string to its chip kind. Author/narrator get specific chips;
    /// anything else uses the title-cased role as the label.
    private func roleKind(for role: String) -> RoleChip.Kind {
        switch role.lowercased() {
        case "author": .author
        case "narrator": .narrator
        default: .other(role.prefix(1).uppercased() + role.dropFirst().lowercased())
        }
    }
}
