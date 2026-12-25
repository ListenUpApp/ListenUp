package com.calypsan.listenup.client.features.profile

import androidx.compose.material3.FilledTonalButton
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.presentation.profiles.PinOffer
import listenup.composeapp.generated.resources.profiles_pin_change
import listenup.composeapp.generated.resources.profiles_pin_add
import listenup.composeapp.generated.resources.profiles_pin_about_set
import listenup.composeapp.generated.resources.profiles_pin_about
import listenup.composeapp.generated.resources.profiles_pin_section
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.input.TextObfuscationMode
import com.calypsan.listenup.client.design.components.AdjustPhotoButton
import com.calypsan.listenup.client.design.components.limitedTo
import com.calypsan.listenup.client.design.components.ForwardEdits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.client.design.components.UserAvatarImage
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.image.FrameConfirm
import com.calypsan.listenup.client.design.image.FrameEditorDialog
import com.calypsan.listenup.client.design.image.FrameEditorSource
import com.calypsan.listenup.client.design.image.scallopFramePreviews
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.presentation.imageframe.FrameShape
import listenup.composeapp.generated.resources.edit_frame_preview_profile_label
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.imePadding
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.util.rememberUnsavedWorkGuard
import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.calypsan.listenup.client.design.image.FramedAlignment
import com.calypsan.listenup.client.design.image.FramedCrop
import com.calypsan.listenup.client.design.image.withoutCrossfadeWhenFramed
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.calypsan.listenup.client.design.components.SaveAction
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.components.ScallopBadge
import com.calypsan.listenup.client.design.components.passwordVisibilityDescription
import com.calypsan.listenup.client.design.components.cookieScallopShape
import com.calypsan.listenup.client.design.components.rememberUserAvatarImage
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.presentation.profile.AvatarChange
import com.calypsan.listenup.client.presentation.profile.EditProfileEvent
import com.calypsan.listenup.client.presentation.profile.EditProfileUiState
import com.calypsan.listenup.client.presentation.profile.EditProfileViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.profile_avatar
import listenup.composeapp.generated.resources.profile_avatar_description
import listenup.composeapp.generated.resources.profile_change_password
import listenup.composeapp.generated.resources.profile_current_password
import listenup.composeapp.generated.resources.profile_edit_profile_title
import listenup.composeapp.generated.resources.profile_name
import listenup.composeapp.generated.resources.profile_name_description
import listenup.composeapp.generated.resources.profile_new_password
import listenup.composeapp.generated.resources.profile_password_description
import listenup.composeapp.generated.resources.profile_remove_photo
import listenup.composeapp.generated.resources.profile_tagline
import listenup.composeapp.generated.resources.profile_tagline_char_count
import listenup.composeapp.generated.resources.profile_tagline_description
import listenup.composeapp.generated.resources.profile_upload_photo
import listenup.composeapp.generated.resources.auth_confirm_password
import listenup.composeapp.generated.resources.auth_first_name
import listenup.composeapp.generated.resources.auth_last_name
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics

private val CARD_CONTENT_PADDING = 20.dp
private val SECTION_GAP = 16.dp
private val AVATAR_SCALLOP_SIZE = 92.dp
private val DESKTOP_MAX_WIDTH = 1040.dp

/**
 * Edit Profile screen — one-save, all inputs via [ListenUpTextField], responsive
 * (compact = single column, medium/expanded = 2-col grid), commonMain.
 *
 * The Android photo picker is wired by the caller via [onPickImage] so this
 * composable stays platform-free.
 *
 * @param onBack Navigate back.
 * @param onPickImage Launch the platform image picker (Android: Photo Picker).
 * @param pickResult What the picker handed back, waiting to be framed: it opens the Adjust photo editor,
 *   and nothing is staged until Done.
 * @param onPickConsumed Called once [pickResult] has been framed, cancelled or replaced.
 * @param viewModel The shared [EditProfileViewModel].
 */
@Composable
fun EditProfileScreen(
    onBack: () -> Unit,
    onPickImage: () -> Unit,
    modifier: Modifier = Modifier,
    pickResult: AvatarPick? = null,
    onPickConsumed: () -> Unit = {},
    viewModel: EditProfileViewModel = koinViewModel(),
    pinOffer: PinOffer = PinOffer.None,
    onSetPin: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                // Redirect straight back to the profile screen on save — the refreshed profile is
                // the confirmation. (Previously awaited a snackbar first, whose suspend delayed the
                // navigation by the snackbar's full duration, and which wasn't visible post-nav anyway.)
                is EditProfileEvent.SaveSucceeded -> {
                    onBack()
                }

                is EditProfileEvent.SaveFailed -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    val isExpanded =
        currentWindowAdaptiveInfoV2().windowSizeClass.isWidthAtLeastBreakpoint(
            WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
        )

    val ready = state as? EditProfileUiState.Ready
    val requestLeave = rememberUnsavedWorkGuard(dirty = ready?.isDirty == true, onLeave = onBack)

    ListenUpScaffold(
        modifier = modifier,
        topBar = {
            ListenUpTopAppBar(
                title = stringResource(Res.string.profile_edit_profile_title),
                onBack = requestLeave,
                actions = {
                    if (ready != null) {
                        SaveAction(
                            onClick = viewModel::save,
                            enabled = ready.isDirty,
                            isBusy = ready.isSaving,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { paddingValues ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
        ) {
            when (val current = state) {
                is EditProfileUiState.Loading -> {
                    ListenUpLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                }

                is EditProfileUiState.Error -> {
                    Text(
                        text = current.message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                is EditProfileUiState.Ready -> {
                    EditProfileContent(
                        ready = current,
                        isExpanded = isExpanded,
                        onPickImage = onPickImage,
                        viewModel = viewModel,
                        pinOffer = pinOffer,
                        onSetPin = onSetPin,
                    )
                    if (pickResult is AvatarPick.Picked && !current.photoFraming.isAvailable) {
                        // A server that can't keep a frame shows every photo centered: the pick is staged as it is.
                        LaunchedEffect(pickResult) {
                            viewModel.stageAvatarUpload(pickResult.jpeg, AVATAR_CONTENT_TYPE, frame = null)
                            onPickConsumed()
                        }
                    } else if (pickResult != null) {
                        PickedAvatarFrameEditor(
                            pick = pickResult,
                            onPickConsumed = onPickConsumed,
                            onPickImage = onPickImage,
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
    }
}

// ── Content ────────────────────────────────────────────────────────────────────

@Composable
private fun EditProfileContent(
    ready: EditProfileUiState.Ready,
    isExpanded: Boolean,
    onPickImage: () -> Unit,
    viewModel: EditProfileViewModel,
    pinOffer: PinOffer,
    onSetPin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = DESKTOP_MAX_WIDTH)
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(SECTION_GAP),
        ) {
            if (isExpanded) {
                ExpandedLayout(ready = ready, onPickImage = onPickImage, viewModel = viewModel)
            } else {
                CompactLayout(ready = ready, onPickImage = onPickImage, viewModel = viewModel)
            }
            PinCard(pinOffer, onSetPin)
        }
    }
}

// ── Compact (mobile) layout — single column ───────────────────────────────────

@Composable
private fun CompactLayout(
    ready: EditProfileUiState.Ready,
    onPickImage: () -> Unit,
    viewModel: EditProfileViewModel,
) {
    AvatarCard(
        ready = ready,
        onPickImage = onPickImage,
        viewModel = viewModel,
    )
    TaglineCard(ready = ready, viewModel = viewModel)
    NameCard(ready = ready, viewModel = viewModel)
    PasswordCard(ready = ready, viewModel = viewModel)
}

// ── Expanded (medium/large) layout — 2-col grid ───────────────────────────────

@Composable
private fun ExpandedLayout(
    ready: EditProfileUiState.Ready,
    onPickImage: () -> Unit,
    viewModel: EditProfileViewModel,
) {
    // Avatar — full width
    AvatarCard(
        ready = ready,
        onPickImage = onPickImage,
        viewModel = viewModel,
        modifier = Modifier.fillMaxWidth(),
    )
    // Tagline + Name — side by side
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SECTION_GAP),
    ) {
        TaglineCard(
            ready = ready,
            viewModel = viewModel,
            modifier = Modifier.weight(1f),
        )
        NameCard(
            ready = ready,
            viewModel = viewModel,
            modifier = Modifier.weight(1f),
        )
    }
    // Password — full width
    PasswordCard(
        ready = ready,
        viewModel = viewModel,
        modifier = Modifier.fillMaxWidth(),
    )
}

// ── PIN section ──────────────────────────────────────────────────────────────

@Composable
private fun PinCard(
    offer: PinOffer,
    onSetPin: () -> Unit,
) {
    if (offer == PinOffer.None) return
    val hasPin = offer == PinOffer.Change
    val haptics = LocalHaptics.current
    ProfileSectionCard(
        title = stringResource(Res.string.profiles_pin_section),
        subtitle = stringResource(if (hasPin) Res.string.profiles_pin_about_set else Res.string.profiles_pin_about),
    ) {
        FilledTonalButton(
            onClick = {
                haptics.press()
                onSetPin()
            },
        ) { Text(stringResource(if (hasPin) Res.string.profiles_pin_change else Res.string.profiles_pin_add)) }
    }
}

// ── Section card shell ─────────────────────────────────────────────────────────

/**
 * The mockup's PSection: a surface-low rounded card with a bold [title], optional [subtitle],
 * and arbitrary [content] below a top gap.
 */
@Composable
private fun ProfileSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(CARD_CONTENT_PADDING)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            content()
        }
    }
}

// ── Avatar section ─────────────────────────────────────────────────────────────

@Composable
private fun AvatarCard(
    ready: EditProfileUiState.Ready,
    onPickImage: () -> Unit,
    viewModel: EditProfileViewModel,
    modifier: Modifier = Modifier,
) {
    // The persisted photo, which Adjust photo opens when nothing new is staged; null until it is on disk.
    val avatarImage = rememberUserAvatarImage(ready.user.id.value)
    var adjusting by remember { mutableStateOf(false) }
    if (adjusting) {
        ExistingAvatarFrameEditor(
            avatarChange = ready.avatarChange,
            avatarImage = avatarImage,
            onDone = { frame ->
                adjusting = false
                viewModel.stageAvatarReframe(frame)
            },
            onCancel = { adjusting = false },
            onChooseAnother = {
                adjusting = false
                onPickImage()
            },
        )
    }
    ProfileSectionCard(
        title = stringResource(Res.string.profile_avatar),
        subtitle = stringResource(Res.string.profile_avatar_description),
        modifier = modifier,
    ) {
        AvatarEditRow(
            user = ready.user,
            hasImageAvatar = ready.hasImageAvatar,
            avatarChange = ready.avatarChange,
            isSaving = ready.isSaving,
            onPickImage = onPickImage,
            onAdjustPhoto = avatarImage?.let { { adjusting = true } },
            photoFraming = ready.photoFraming,
            onRevert = viewModel::stageAvatarRevert,
        )
    }
}

@Composable
private fun AvatarEditRow(
    user: User,
    hasImageAvatar: Boolean,
    avatarChange: AvatarChange,
    isSaving: Boolean,
    onPickImage: () -> Unit,
    onAdjustPhoto: (() -> Unit)?,
    photoFraming: FeatureAvailability,
    onRevert: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        AvatarPreview(
            user = user,
            avatarChange = avatarChange,
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPickImage,
                enabled = !isSaving,
            ) {
                Icon(
                    imageVector = ListenUpIcons.CameraAltFilled,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(stringResource(Res.string.profile_upload_photo))
            }

            // Adjust photo when there is a photo to frame: a staged pick, or the persisted image avatar
            // (once it is on disk) that is not about to be removed.
            val showAdjust =
                avatarChange is AvatarChange.Upload ||
                    (hasImageAvatar && avatarChange !is AvatarChange.RevertToAuto && onAdjustPhoto != null)
            if (showAdjust && onAdjustPhoto != null) {
                AdjustPhotoButton(onClick = onAdjustPhoto, availability = photoFraming, enabled = !isSaving)
            }

            // Show Remove only when there's a real image avatar or one staged for upload
            val showRemove =
                hasImageAvatar || avatarChange is AvatarChange.Upload
            if (showRemove) {
                TextButton(
                    onClick = onRevert,
                    enabled = !isSaving,
                ) {
                    Icon(
                        imageVector = ListenUpIcons.DeleteFilled,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(stringResource(Res.string.profile_remove_photo))
                }
            }
        }
    }
}

@Composable
private fun AvatarPreview(
    user: User,
    avatarChange: AvatarChange,
) {
    val size = AVATAR_SCALLOP_SIZE
    val context = LocalPlatformContext.current

    when (avatarChange) {
        // Staged upload → preview the picked bytes directly (not yet saved to disk or server).
        is AvatarChange.Upload -> {
            AsyncImage(
                model =
                    ImageRequest
                        .Builder(context)
                        .data(avatarChange.bytes)
                        .memoryCacheKey("staged-${avatarChange.bytes.size}-${avatarChange.bytes.contentHashCode()}")
                        .withoutCrossfadeWhenFramed(avatarChange.frame)
                        .build(),
                contentDescription = null,
                modifier = Modifier.size(size).clip(cookieScallopShape()),
                contentScale = FramedCrop(avatarChange.frame),
                alignment = FramedAlignment(avatarChange.frame),
            )
        }

        // Staged revert → always show initials, ignoring any persisted photo.
        AvatarChange.RevertToAuto -> {
            InitialsScallop(user = user, size = size)
        }

        // No staged change, or a staged re-frame of the persisted photo → resolve the persisted avatar
        // the same reactive way as every other avatar (a synced change or a completed download flips it
        // to the photo in real time), framed by the staged frame when there is one.
        AvatarChange.None, is AvatarChange.Reframe -> {
            val avatarImage = rememberUserAvatarImage(user.id.value)
            if (avatarImage != null) {
                val frame = (avatarChange as? AvatarChange.Reframe)?.frame ?: avatarImage.frame
                AsyncImage(
                    model =
                        ImageRequest
                            .Builder(context)
                            .data(avatarImage.localPath)
                            .memoryCacheKey(avatarImage.cacheKey)
                            .diskCacheKey(avatarImage.cacheKey)
                            .withoutCrossfadeWhenFramed(frame)
                            .build(),
                    contentDescription = null,
                    modifier = Modifier.size(size).clip(cookieScallopShape()),
                    contentScale = FramedCrop(frame),
                    alignment = FramedAlignment(frame),
                )
            } else {
                InitialsScallop(user = user, size = size)
            }
        }
    }
}

/** Initials scallop — outer ring (brand tint) + inner tonal fill with the user's initials. */
@Composable
private fun InitialsScallop(
    user: User,
    size: Dp,
) {
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        ScallopBadge(
            size = size,
            containerColor = MaterialTheme.colorScheme.primary,
        ) {}
        ScallopBadge(
            size = size - 8.dp,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Text(
                text = user.initials,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

// ── Tagline section ────────────────────────────────────────────────────────────

@Composable
private fun TaglineCard(
    ready: EditProfileUiState.Ready,
    viewModel: EditProfileViewModel,
    modifier: Modifier = Modifier,
) {
    val tagline = rememberTextFieldState(ready.tagline)
    tagline.ForwardEdits(viewModel::setTagline)
    ProfileSectionCard(
        title = stringResource(Res.string.profile_tagline),
        subtitle = stringResource(Res.string.profile_tagline_description),
        modifier = modifier,
    ) {
        ListenUpTextField(
            state = tagline,
            inputTransformation = limitedTo(EditProfileViewModel.MAX_TAGLINE_LENGTH),
            label = stringResource(Res.string.profile_tagline),
            enabled = !ready.isSaving,
            supportingText =
                stringResource(
                    Res.string.profile_tagline_char_count,
                    tagline.text.length,
                    EditProfileViewModel.MAX_TAGLINE_LENGTH,
                ),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
    }
}

// ── Name section ───────────────────────────────────────────────────────────────

@Composable
private fun NameCard(
    ready: EditProfileUiState.Ready,
    viewModel: EditProfileViewModel,
    modifier: Modifier = Modifier,
) {
    val firstName = rememberTextFieldState(ready.firstName)
    val lastName = rememberTextFieldState(ready.lastName)
    firstName.ForwardEdits(viewModel::setFirstName)
    lastName.ForwardEdits(viewModel::setLastName)
    ProfileSectionCard(
        title = stringResource(Res.string.profile_name),
        subtitle = stringResource(Res.string.profile_name_description),
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ListenUpTextField(
                state = firstName,
                label = stringResource(Res.string.auth_first_name),
                enabled = !ready.isSaving,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
            ListenUpTextField(
                state = lastName,
                label = stringResource(Res.string.auth_last_name),
                enabled = !ready.isSaving,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
        }
    }
}

// ── Password section ───────────────────────────────────────────────────────────

@Composable
private fun PasswordCard(
    ready: EditProfileUiState.Ready,
    viewModel: EditProfileViewModel,
    modifier: Modifier = Modifier,
) {
    // Never saved: a secret must not reach the saved-instance Bundle.
    val currentPassword = remember { TextFieldState(ready.currentPassword) }
    val newPassword = remember { TextFieldState(ready.newPassword) }
    val confirmPassword = remember { TextFieldState(ready.confirmPassword) }
    currentPassword.ForwardEdits(viewModel::setCurrentPassword)
    newPassword.ForwardEdits(viewModel::setNewPassword)
    confirmPassword.ForwardEdits(viewModel::setConfirmPassword)
    ProfileSectionCard(
        title = stringResource(Res.string.profile_change_password),
        subtitle = stringResource(Res.string.profile_password_description),
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PasswordInputField(
                state = currentPassword,
                label = stringResource(Res.string.profile_current_password),
                enabled = !ready.isSaving,
            )
            PasswordInputField(
                state = newPassword,
                label = stringResource(Res.string.profile_new_password),
                enabled = !ready.isSaving,
            )
            PasswordInputField(
                state = confirmPassword,
                label = stringResource(Res.string.auth_confirm_password),
                enabled = !ready.isSaving,
            )
        }
    }
}

@Composable
private fun PasswordInputField(
    state: TextFieldState,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    var visible by rememberSaveable { mutableStateOf(false) }

    ListenUpTextField(
        state = state,
        label = label,
        modifier = modifier,
        enabled = enabled,
        obfuscation = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = if (visible) ListenUpIcons.VisibilityOffFilled else ListenUpIcons.VisibilityFilled,
        onTrailingClick = { visible = !visible },
        trailingIconContentDescription = passwordVisibilityDescription(visible),
    )
}

/** What the platform picker handed back for the avatar, waiting to be framed. */
sealed interface AvatarPick {
    /** A picked photo, already normalised to JPEG. */
    data class Picked(
        val jpeg: ByteArray,
    ) : AvatarPick {
        override fun equals(other: Any?): Boolean = other is Picked && jpeg.contentEquals(other.jpeg)

        override fun hashCode(): Int = jpeg.contentHashCode()
    }

    /** The picked file could not be read as a photo. */
    data object Undecodable : AvatarPick
}

/**
 * A fresh pick goes straight into the editor (board `android-edit-profile`, panel 2 to 3). Done stages
 * the photo with its frame (Q2); Cancel drops the pick and leaves the current photo alone. A pick that
 * cannot be read says so and offers the picker again, rather than being silently dropped.
 */
@Composable
private fun PickedAvatarFrameEditor(
    pick: AvatarPick,
    onPickConsumed: () -> Unit,
    onPickImage: () -> Unit,
    viewModel: EditProfileViewModel,
) {
    FrameEditorDialog(
        source =
            when (pick) {
                is AvatarPick.Picked -> FrameEditorSource.Bytes(pick.jpeg)
                AvatarPick.Undecodable -> FrameEditorSource.Undecodable
            },
        initialFrame = null,
        shape = FrameShape.Circle,
        confirm = FrameConfirm.Done,
        previews = scallopFramePreviews(),
        previewLabel = Res.string.edit_frame_preview_profile_label,
        onConfirm = { frame ->
            if (pick is AvatarPick.Picked) viewModel.stageAvatarUpload(pick.jpeg, AVATAR_CONTENT_TYPE, frame)
            onPickConsumed()
        },
        onCancel = onPickConsumed,
        onChooseAnother = {
            onPickConsumed()
            onPickImage()
        },
    )
}

/**
 * Adjust photo on the avatar you have: a staged pick when there is one, else the persisted photo.
 * Done stages the new frame; the form's Save commits it.
 */
@Composable
private fun ExistingAvatarFrameEditor(
    avatarChange: AvatarChange,
    avatarImage: UserAvatarImage?,
    onDone: (ImageFrame) -> Unit,
    onCancel: () -> Unit,
    onChooseAnother: () -> Unit,
) {
    val upload = avatarChange as? AvatarChange.Upload
    FrameEditorDialog(
        source =
            when {
                upload != null -> FrameEditorSource.Bytes(upload.bytes)
                avatarImage != null -> FrameEditorSource.Model(avatarImage.localPath)
                else -> FrameEditorSource.Resolving
            },
        initialFrame = upload?.frame ?: (avatarChange as? AvatarChange.Reframe)?.frame ?: avatarImage?.frame,
        shape = FrameShape.Circle,
        confirm = FrameConfirm.Done,
        previews = scallopFramePreviews(),
        previewLabel = Res.string.edit_frame_preview_profile_label,
        onConfirm = onDone,
        onCancel = onCancel,
        onChooseAnother = onChooseAnother,
    )
}

private const val AVATAR_CONTENT_TYPE = "image/jpeg"
