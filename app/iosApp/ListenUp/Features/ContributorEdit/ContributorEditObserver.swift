import ListenupContract
import SwiftUI
import Shared

/// Observes `ContributorEditViewModel`, flattening `ContributorEditUiState` into
/// `@Observable` properties and dispatching edits as `ContributorEditUiEvent`s.
@Observable
final class ContributorEditObserver {
    /// Loading, failed to load, or editing — the sheet switches on this first.
    private(set) var phase: EditScreenPhase = .loading
    private(set) var name: String = ""
    /// The contributor biography — stored as `bio` and read from Kotlin's `descriptionText` alias:
    /// Swift Export never exports a member named `description` (the `NSObject` clash).
    private(set) var bio: String = ""
    private(set) var website: String = ""
    private(set) var birthDate: String = ""
    private(set) var deathDate: String = ""
    private(set) var imagePath: String?
    /// Path to render for the avatar: the staged (picked-but-unsaved) local file when present,
    /// otherwise the contributor's image. Mirrors `BookEditObserver.displayCoverPath`.
    private(set) var displayImagePath: String?
    /// The frame the header shows: the staged one, else the saved photo's (a new pick never wears the old
    /// photo's frame). Nil is the centre crop.
    private(set) var displayFrame: ImageFrameValue?
    /// Whether the server can keep how the photo is framed.
    private(set) var photoFraming = OptionAvailability.available
    /// A picked photo is staged in a local file, not yet saved.
    private(set) var hasStagedImage: Bool = false
    private(set) var hasChanges: Bool = false
    private(set) var isSaving: Bool = false
    private(set) var isUploadingImage: Bool = false
    private(set) var mergeInProgress: Bool = false
    private(set) var error: String?
    private(set) var didFinish: Bool = false
    /// Set alongside `didFinish` when a merge committed: the id of the contributor that survived it.
    /// After a rename-collision merge the contributor this screen was editing has been deleted and
    /// the survivor is elsewhere; after an alias merge the survivor is this contributor itself.
    private(set) var mergedIntoContributorId: String?
    private(set) var aliases: [String] = []
    private(set) var mergeQuery: String = ""
    private(set) var mergeCandidates: [MergeCandidate] = []
    /// May merge and unmerge contributors (Curate library).
    private(set) var canCurateLibrary: Bool = false
    /// Non-nil while Save is held back because the typed name matches an existing contributor
    /// (punctuation/spacing-insensitive). Drives the merge-or-keep-separate alert.
    private(set) var renameCollisionCandidate: MergeCandidate?

    private let viewModel: ContributorEditViewModel
    private let bridge = FlowBridge()

    init(viewModel: ContributorEditViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.navActions) { [weak self] in self?.applyNav($0) }
        bridge.bind(viewModel.mergeCandidates) { [weak self] candidates in
            self?.mergeCandidates = candidates.map(MergeCandidate.init)
        }
    }

    func loadContributor(contributorId: String) { viewModel.loadContributor(contributorId: contributorId) }

    func onNameChanged(_ value: String) { viewModel.onEvent(event: ContributorEditUiEventNameChanged(name: value)) }
    func onBioChanged(_ value: String) {
        viewModel.onEvent(event: ContributorEditUiEventDescriptionChanged(description: value))
    }
    func onWebsiteChanged(_ value: String) {
        viewModel.onEvent(event: ContributorEditUiEventWebsiteChanged(website: value))
    }
    func onBirthDateChanged(_ value: String) {
        viewModel.onEvent(event: ContributorEditUiEventBirthDateChanged(date: value))
    }
    func onDeathDateChanged(_ value: String) {
        viewModel.onEvent(event: ContributorEditUiEventDeathDateChanged(date: value))
    }
    /// Stage a picked photo, framed in Move and Scale, or centred when there is no frame.
    func onImagePicked(_ data: Data, frame: ImageFrameValue?) {
        viewModel.onEvent(event: ContributorEditUiEventUploadImage(
            imageData: data.toKotlinByteArray(),
            filename: "avatar.jpg",
            frame: frame?.kotlin
        ))
    }

    /// Stage a new frame from Adjust Photo, for the staged pick or the saved photo; it is saved with the form.
    func onStageFrame(_ frame: ImageFrameValue) {
        viewModel.onEvent(event: ContributorEditUiEventStageFrame(frame: frame.kotlin))
    }
    func onSave() { viewModel.onEvent(event: ContributorEditUiEventSave.shared) }
    func onCancel() { viewModel.onEvent(event: ContributorEditUiEventCancel.shared) }
    func onDismissError() { viewModel.onEvent(event: ContributorEditUiEventDismissError.shared) }
    func onMergeQueryChange(_ value: String) { viewModel.onMergeQueryChange(query: value) }
    /// Tells the VM the merge picker is open — candidate computation runs only while it is.
    func onMergeDialogOpened() { viewModel.onEvent(event: ContributorEditUiEventMergeDialogOpened.shared) }
    /// Tells the VM the merge picker closed; candidates stop computing and the query clears.
    func onMergeDialogDismissed() { viewModel.onEvent(event: ContributorEditUiEventMergeDialogDismissed.shared) }
    func onMergeInto(_ targetId: String) {
        viewModel.onEvent(event: ContributorEditUiEventMergeInto(targetId: ContributorId(value: targetId)))
    }
    func onUnmergeAlias(_ aliasName: String) {
        viewModel.onEvent(event: ContributorEditUiEventUnmergeAlias(aliasName: aliasName))
    }
    func onConfirmMergeOnRename() { viewModel.onEvent(event: ContributorEditUiEventConfirmMergeOnRename.shared) }
    func onKeepSeparateOnRename() { viewModel.onEvent(event: ContributorEditUiEventKeepSeparateOnRename.shared) }
    func onDismissRenameCollision() { viewModel.onEvent(event: ContributorEditUiEventDismissRenameCollision.shared) }

    private func apply(_ uiState: ContributorEditUiState) {
        phase = Self.phase(of: uiState)
        guard case .editing(let editingType) = uiState.sealedType() else { return }
        let editing = editingType.value
        let state = editing.form
        hasChanges = editing.hasChanges
        isSaving = editing.isSaving
        isUploadingImage = editing.isUploadingImage
        mergeInProgress = editing.mergeInProgress
        // A Save, merge or photo failure: shown over the form, which keeps the edits.
        error = editing.inlineError?.message
        name = state.name
        bio = state.descriptionText
        website = state.website
        birthDate = state.birthDate
        deathDate = state.deathDate
        imagePath = state.imagePath
        displayImagePath = state.displayImagePath
        let stagingPath = state.stagingImagePath
        hasStagedImage = stagingPath != nil
        displayFrame = Self.displayFrame(
            staged: ImageFrameValue(state.pendingImageFrame),
            saved: ImageFrameValue(state.imageFrame),
            hasStagedImage: stagingPath != nil
        )
        photoFraming = OptionAvailability(editing.photoFraming)
        aliases = Array(state.aliases)
        mergeQuery = state.mergeQuery
        canCurateLibrary = state.canCurateLibrary
        renameCollisionCandidate = state.renameCollisionCandidate.map(MergeCandidate.init)
    }

    /// The sheet's phase for `state`. Pure, so it is unit-tested without a live ViewModel.
    static func phase(of state: ContributorEditUiState) -> EditScreenPhase {
        switch state.sealedType() {
        case .loading: return .loading
        case .loadFailed(let failedType): return .failed(failedType.value.error)
        case .editing: return .editing
        }
    }

    /// The staged frame wins; with none, a staged new photo shows its centre crop and the saved photo its saved
    /// frame. Pure, so it is unit-tested without live Kotlin state.
    static func displayFrame(
        staged: ImageFrameValue?,
        saved: ImageFrameValue?,
        hasStagedImage: Bool
    ) -> ImageFrameValue? {
        staged ?? (hasStagedImage ? nil : saved)
    }

    private func applyNav(_ action: ContributorEditNavAction) {
        switch action.sealedType() {
        case .navigateBack, .saveSuccess: didFinish = true
        case .navigateToMerged(let mergedType):
            let merged = mergedType.value
            // A merge can soft-delete the contributor being edited (the rename-collision path), so
            // dismissing would return to a detail page for something that no longer exists. Surface
            // the survivor so the presenting detail view can re-target itself in place.
            mergedIntoContributorId = merged.contributorId.value
            didFinish = true
        }
    }
}
