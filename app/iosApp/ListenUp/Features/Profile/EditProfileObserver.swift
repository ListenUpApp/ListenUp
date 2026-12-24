import SwiftUI
import Shared

/// A Swift-friendly projection of the VM's pending avatar change, carrying the picked
/// image bytes so the view can preview an upload without saving first.
enum StagedAvatar: Equatable {
    /// No pending change — render the user's current avatar.
    case none
    /// Pending revert to the auto-generated initials avatar.
    case reverted
    /// Pending upload of a freshly picked image, framed as the user chose (nil: the centre crop).
    case image(Data, ImageFrameValue?)
    /// The current image avatar, re-framed.
    case reframed(ImageFrameValue)
}

/// Observes `EditProfileViewModel`, flattening `EditProfileUiState` into `@Observable`
/// properties and surfacing the one-shot `EditProfileEvent` stream as `lastError` /
/// `savedToken`.
///
/// The VM now owns the entire form buffer (name, tagline, passwords, avatar change), so
/// this observer is a pure mirror: read props reflect `.Ready`, and every keystroke /
/// avatar action passes straight through to a VM setter. The SwiftUI view keeps no
/// parallel `@State` copy.
@Observable
final class EditProfileObserver {
    private(set) var isLoading: Bool = true
    private(set) var user: User?
    /// Why the profile could not be loaded; while set there is no form to edit or save.
    private(set) var loadError: String?
    private(set) var firstName: String = ""
    private(set) var lastName: String = ""
    private(set) var tagline: String = ""
    private(set) var currentPassword: String = ""
    private(set) var newPassword: String = ""
    private(set) var confirmPassword: String = ""
    private(set) var isDirty: Bool = false
    private(set) var isSaving: Bool = false
    /// Mirrors the observed `public_profiles` avatar type: true when the signed-in user currently
    /// has an uploaded image (so "Remove avatar" is offered). The single avatar source, not `User`.
    private(set) var hasImageAvatar: Bool = false
    private(set) var stagedAvatar: StagedAvatar = .none
    /// Whether the server can keep how the avatar is framed.
    private(set) var photoFraming = OptionAvailability.available
    private(set) var lastError: String?

    /// Monotonic counter bumped on every successful save outcome, so the view can
    /// dismiss once a save lands without polling state flags.
    private(set) var savedToken: Int = 0

    /// Locally retained picked-image bytes, kept so an upload can be previewed without a
    /// round-trip through the (binary) VM state. Cleared whenever the staged change is no
    /// longer an upload.
    private var pickedImage: Data?

    private let viewModel: EditProfileViewModel
    private let bridge = FlowBridge()

    init(viewModel: EditProfileViewModel) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.events) { [weak self] in self?.applyEvent($0) }
    }

    // MARK: - Actions

    func setFirstName(_ value: String) { viewModel.setFirstName(value: value) }
    func setLastName(_ value: String) { viewModel.setLastName(value: value) }
    func setTagline(_ value: String) { viewModel.setTagline(value: value) }
    func setCurrentPassword(_ value: String) { viewModel.setCurrentPassword(value: value) }
    func setNewPassword(_ value: String) { viewModel.setNewPassword(value: value) }
    func setConfirmPassword(_ value: String) { viewModel.setConfirmPassword(value: value) }

    /// Stage a picked photo, framed in Move and Scale, or centred when there is no frame.
    func stageAvatarUpload(_ data: Data, frame: ImageFrameValue?) {
        pickedImage = data
        viewModel.stageAvatarUpload(bytes: data.toKotlinByteArray(), contentType: "image/jpeg", frame: frame?.kotlin)
    }

    /// Re-frame the avatar from Adjust Photo: a staged pick takes the frame, otherwise the current image avatar
    /// is re-framed on Save.
    func stageAvatarReframe(_ frame: ImageFrameValue) {
        viewModel.stageAvatarReframe(frame: frame.kotlin)
    }

    func stageAvatarRevert() {
        pickedImage = nil
        viewModel.stageAvatarRevert()
    }

    func save() { viewModel.save() }

    func dismissError() { lastError = nil }

    // MARK: - State mapping

    func apply(_ state: EditProfileUiState) {
        switch state.sealedType() {
        case .loading:
            isLoading = true
            loadError = nil
        case .ready(let rType):
            let r = rType.value
            isLoading = false
            loadError = nil
            user = r.user
            firstName = r.firstName
            lastName = r.lastName
            tagline = r.tagline
            currentPassword = r.currentPassword
            newPassword = r.newPassword
            confirmPassword = r.confirmPassword
            isDirty = r.isDirty
            isSaving = r.isSaving
            hasImageAvatar = r.hasImageAvatar
            photoFraming = OptionAvailability(r.photoFraming)
            stagedAvatar = Self.stagedAvatar(for: r.avatarChange, pickedImage: pickedImage)
        case .error(let errorType):
            isLoading = false
            user = nil
            loadError = errorType.value.message
        }
    }

    private func applyEvent(_ event: EditProfileEvent) {
        switch event.sealedType() {
        case .saveSucceeded:
            // The VM clears its staged avatar on success; drop our local preview copy too.
            pickedImage = nil
            savedToken += 1
        case .saveFailed(let failureType):
            let failure = failureType.value
            lastError = failure.message
        }
    }

    // MARK: - Pure mapping (unit-tested)

    /// Projects the VM's `AvatarChange` onto the Swift-friendly `StagedAvatar`. An upload
    /// is previewed from the locally retained `pickedImage`; if that's somehow absent we
    /// fall back to `.none` rather than fabricate empty image data.
    static func stagedAvatar(for change: AvatarChange, pickedImage: Data?) -> StagedAvatar {
        switch change.sealedType() {
        case .none:
            return .none
        case .revertToAuto:
            return .reverted
        case .upload(let upload):
            guard let pickedImage else { return .none }
            return .image(pickedImage, ImageFrameValue(upload.value.frame))
        case .reframe(let reframe):
            // A re-frame keeps the stored avatar and shows it with the new frame.
            return ImageFrameValue(reframe.value.frame).map(StagedAvatar.reframed) ?? .none
        }
    }
}
