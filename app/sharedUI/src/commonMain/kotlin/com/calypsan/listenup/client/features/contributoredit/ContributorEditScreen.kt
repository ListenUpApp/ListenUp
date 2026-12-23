package com.calypsan.listenup.client.features.contributoredit

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import androidx.compose.material3.LocalContentColor
import com.calypsan.listenup.client.design.components.CoverScrim
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.ListenUpDatePicker
import com.calypsan.listenup.client.design.components.SaveAction
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.ListenUpTextArea
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.util.rememberUnsavedWorkGuard
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.imagepicker.ImagePickerResult
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.features.contributoredit.components.AliasesSection
import com.calypsan.listenup.client.features.contributoredit.components.ContributorBackdrop
import com.calypsan.listenup.client.features.contributoredit.components.ContributorColorScheme
import com.calypsan.listenup.client.features.contributoredit.components.ContributorIdentityHeader
import com.calypsan.listenup.client.features.contributoredit.components.ContributorMergeDialog
import com.calypsan.listenup.client.features.contributoredit.components.ContributorStudioCard
import com.calypsan.listenup.client.features.contributoredit.components.RenameCollisionDialog
import com.calypsan.listenup.client.features.contributoredit.components.rememberContributorColorScheme
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditNavAction
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditUiEvent
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditForm
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditUiState
import com.calypsan.listenup.client.features.edit.EditInlineError
import com.calypsan.listenup.client.features.edit.EditLoadFailed
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditViewModel
import com.calypsan.listenup.client.presentation.contributoredit.MAX_MERGE_CANDIDATES
import com.calypsan.listenup.client.util.rememberImagePicker
import com.calypsan.listenup.client.design.components.rememberContributorImageRequest
import com.calypsan.listenup.client.design.image.FrameConfirm
import com.calypsan.listenup.client.design.image.FrameEditorDialog
import com.calypsan.listenup.client.design.image.FrameEditorSource
import com.calypsan.listenup.client.design.image.scallopFramePreviews
import com.calypsan.listenup.client.presentation.imageframe.FrameShape
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.contributor_biography
import listenup.composeapp.generated.resources.contributor_birth_date
import listenup.composeapp.generated.resources.contributor_dates
import listenup.composeapp.generated.resources.contributor_death_date
import listenup.composeapp.generated.resources.contributor_enter_a_biography
import listenup.composeapp.generated.resources.contributor_links
import listenup.composeapp.generated.resources.contributor_merging
import listenup.composeapp.generated.resources.contributor_select_birth_date
import listenup.composeapp.generated.resources.contributor_select_death_date
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import listenup.composeapp.generated.resources.contributor_edit_website_placeholder
import listenup.composeapp.generated.resources.contributor_edit_website
import listenup.composeapp.generated.resources.contributor_edit_bio

/**
 * Artist Studio - immersive contributor editing experience.
 *
 * Design Philosophy: "The person is the brand."
 * Uses dynamic color gradients derived from contributor ID to create
 * a personalized editing studio that feels like managing an artist's profile.
 *
 * Layout Hierarchy:
 * 1. Dynamic Gradient Backdrop - Rich colors from avatar palette
 * 2. Identity Header - Large avatar + Name field side by side
 * 3. Content Cards - Biography, Links, Dates, Aliases
 * 4. Save - a top-bar action beside Back, disabled until something changes
 *
 * Responsive Design:
 * - Mobile: Single column card layout
 * - Tablet: Two-column layout with Biography spanning full width
 */
@Composable
fun ContributorEditScreen(
    contributorId: String,
    onBackClick: () -> Unit,
    onSaveSuccess: () -> Unit = {},
    /**
     * A merge committed; the surviving contributor's id. Separate from [onSaveSuccess] because a
     * rename-collision merge deletes this contributor — the host must land on the survivor rather
     * than pop back onto a deleted detail page (an alias merge survives in place and just reloads).
     */
    onMergedInto: (String) -> Unit,
    viewModel: ContributorEditViewModel = koinViewModel(),
) {
    LaunchedEffect(contributorId) { viewModel.loadContributor(contributorId) }

    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val editing = uiState as? ContributorEditUiState.Editing
    val mergeCandidates by viewModel.mergeCandidates.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.navActions.collect { navAction ->
            when (navAction) {
                is ContributorEditNavAction.NavigateBack -> onBackClick()
                is ContributorEditNavAction.SaveSuccess -> onSaveSuccess()
                is ContributorEditNavAction.NavigateToMerged -> onMergedInto(navAction.contributorId.value)
            }
        }
    }

    val requestLeave =
        rememberUnsavedWorkGuard(
            dirty = editing?.hasChanges == true,
            onLeave = onBackClick,
            // Discard leaves through the ViewModel so it can clean up what the draft staged.
            onDiscard = { viewModel.onEvent(ContributorEditUiEvent.Cancel) },
        )

    // Generate color palette from contributor ID
    val colorScheme = rememberContributorColorScheme(contributorId)
    val surfaceColor = MaterialTheme.colorScheme.surface

    ListenUpScaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(left = 0, top = 0, right = 0, bottom = 0),
    ) { paddingValues ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(surfaceColor),
        ) {
            // Immersive gradient backdrop
            ContributorBackdrop(
                colorScheme = colorScheme,
                surfaceColor = surfaceColor,
            )

            // Content
            when (val current = uiState) {
                ContributorEditUiState.Loading -> {
                    ListenUpLoadingIndicator(
                        modifier =
                            Modifier
                                .align(Alignment.Center)
                                .padding(paddingValues),
                    )
                }

                is ContributorEditUiState.LoadFailed -> {
                    EditLoadFailed(
                        error = current.error,
                        onBack = onBackClick,
                        onRetry = null,
                        modifier =
                            Modifier
                                .align(Alignment.Center)
                                .padding(paddingValues),
                    )
                }

                is ContributorEditUiState.Editing -> {
                    ArtistStudioContent(
                        studio = current,
                        colorScheme = colorScheme,
                        onEvent = viewModel::onEvent,
                        onSave = { viewModel.onEvent(ContributorEditUiEvent.Save) },
                        // The VM refuses a merge while anything is in flight and owns the dialog flag,
                        // so candidate computation can start and stop with it.
                        onMergeClick = {
                            if (!current.mergeInProgress) {
                                viewModel.onEvent(ContributorEditUiEvent.MergeDialogOpened)
                            }
                        },
                        onBackClick = requestLeave,
                        // consumeWindowInsets so the inner Column's imePadding() doesn't double-count the
                        // Scaffold's already-reserved bottom inset — otherwise a surface-colored band
                        // appears between the field and the keyboard.
                        modifier =
                            Modifier
                                .padding(bottom = paddingValues.calculateBottomPadding())
                                .consumeWindowInsets(PaddingValues(bottom = paddingValues.calculateBottomPadding())),
                    )
                }
            }

            if (editing?.mergeInProgress == true) {
                MergeProgressOverlay()
            }
        }
    }

    val state = editing?.form ?: return

    if (state.mergeDialogVisible) {
        ContributorMergeDialog(
            candidates = mergeCandidates,
            // The VM caps the list, so a full page is the signal that more exist behind a search.
            truncated = mergeCandidates.size >= MAX_MERGE_CANDIDATES,
            query = state.mergeQuery,
            onQueryChange = viewModel::onMergeQueryChange,
            // MergeInto closes the dialog VM-side; dismissal also clears the query.
            onConfirm = { targetId -> viewModel.onEvent(ContributorEditUiEvent.MergeInto(targetId)) },
            onDismiss = { viewModel.onEvent(ContributorEditUiEvent.MergeDialogDismissed) },
        )
    }

    state.renameCollisionCandidate?.let { candidate ->
        RenameCollisionDialog(
            newName = state.name,
            existingName = candidate.displayName,
            onMerge = { viewModel.onEvent(ContributorEditUiEvent.ConfirmMergeOnRename) },
            onKeepSeparate = { viewModel.onEvent(ContributorEditUiEvent.KeepSeparateOnRename) },
            onDismiss = { viewModel.onEvent(ContributorEditUiEvent.DismissRenameCollision) },
            canMerge = state.canCurateLibrary,
        )
    }
}

// =============================================================================
// SAVE ACTION
// =============================================================================

@Composable
private fun ContributorSaveAction(
    state: ContributorEditUiState.Editing,
    onSave: () -> Unit,
) {
    // A merge is a save-class blocking operation (the RPC can take tens of seconds), so Save
    // reflects it the same way it reflects a save: spinner shown, action disabled.
    SaveAction(
        onClick = onSave,
        enabled = state.hasChanges,
        isBusy = state.isSaving || state.mergeInProgress,
        busyLabel = if (state.mergeInProgress) stringResource(Res.string.contributor_merging) else null,
    )
}

/**
 * Blocking merge overlay — mirrors the detail screen's isDeleting scrim. The merge RPC can
 * take tens of seconds; without this the screen looked idle while it ran.
 */
@Composable
private fun MergeProgressOverlay() {
    CoverScrim(modifier = Modifier.fillMaxSize()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ListenUpLoadingIndicator(color = LocalContentColor.current)
            Text(
                text = stringResource(Res.string.contributor_merging),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

// =============================================================================
// DIALOGS
// =============================================================================

// =============================================================================
// ARTIST STUDIO CONTENT
// =============================================================================

@Composable
internal fun ArtistStudioContent(
    studio: ContributorEditUiState.Editing,
    colorScheme: ContributorColorScheme,
    onEvent: (ContributorEditUiEvent) -> Unit,
    onSave: () -> Unit,
    onMergeClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = studio.form
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val isMediumOrLarger = windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)

    // What the open Adjust photo editor is framing; null when it is closed.
    var editing by remember { mutableStateOf<ContributorFrameEdit?>(null) }
    val imagePicker =
        rememberImagePicker { result ->
            when (result) {
                // A pick goes straight into the editor; nothing is staged until Done. A server that can't keep a
                // frame shows every photo centered, so there the pick is staged as it is.
                is ImagePickerResult.Success -> {
                    if (studio.photoFraming.isAvailable) {
                        editing = ContributorFrameEdit.NewPick(result.data, result.filename)
                    } else {
                        onEvent(ContributorEditUiEvent.UploadImage(result.data, result.filename, frame = null))
                    }
                }

                // A pick that cannot be read says so, and offers another, instead of doing nothing.
                is ImagePickerResult.Error -> {
                    editing = ContributorFrameEdit.Undecodable
                }

                ImagePickerResult.Cancelled -> { /* User cancelled */ }
            }
        }
    editing?.let { current ->
        ContributorPhotoEditor(
            editing = current,
            state = state,
            onEvent = onEvent,
            onChooseAnother = {
                editing = null
                imagePicker.launch()
            },
            onDismiss = { editing = null },
        )
    }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                // Inset the scroll range by the keyboard so the focused field (e.g. the last one)
                // scrolls above the IME instead of hiding behind it. Matches EditProfileScreen.
                .imePadding()
                .verticalScroll(rememberScrollState()),
    ) {
        // Identity Header with avatar and name
        ContributorIdentityHeader(
            contributorId = state.contributorId,
            imagePath = state.imagePath,
            stagingImagePath = state.stagingImagePath,
            // A new pick with no frame yet is unframed, never the old photo's frame.
            frame = state.pendingImageFrame ?: state.imageFrame.takeIf { state.pendingImageData == null },
            name = state.name,
            colorScheme = colorScheme,
            isUploadingImage = studio.isUploadingImage,
            onNameChange = { onEvent(ContributorEditUiEvent.NameChanged(it)) },
            onAvatarClick = { imagePicker.launch() },
            onAdjustPhoto = state.displayImagePath?.let { { editing = ContributorFrameEdit.Existing } },
            photoFraming = studio.photoFraming,
            onBackClick = onBackClick,
            actions = { ContributorSaveAction(state = studio, onSave = onSave) },
        )

        // A Save, merge or photo failure sits above the cards, the edits below it untouched.
        studio.inlineError?.let { error ->
            EditInlineError(
                error = error,
                onDismiss = { onEvent(ContributorEditUiEvent.DismissError) },
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            )
        }

        // Cards section - responsive layout
        if (isMediumOrLarger) {
            TwoColumnCardsLayout(state = state, onEvent = onEvent, onMergeClick = onMergeClick)
        } else {
            SingleColumnCardsLayout(state = state, onEvent = onEvent, onMergeClick = onMergeClick)
        }
    }
}

// =============================================================================
// SINGLE COLUMN LAYOUT (Mobile)
// =============================================================================

@Composable
private fun SingleColumnCardsLayout(
    state: ContributorEditForm,
    onEvent: (ContributorEditUiEvent) -> Unit,
    onMergeClick: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        ContributorStudioCard(title = stringResource(Res.string.contributor_biography)) {
            BiographyCardContent(state = state, onEvent = onEvent)
        }

        ContributorStudioCard(title = stringResource(Res.string.contributor_links)) {
            LinksCardContent(state = state, onEvent = onEvent)
        }

        ContributorStudioCard(title = stringResource(Res.string.contributor_dates)) {
            DatesCardContent(state = state, onEvent = onEvent)
        }

        // Aliases (always visible; shows a hint + merge button when empty)
        AliasesSection(
            aliases = state.aliases,
            onUnmerge = { aliasName ->
                onEvent(ContributorEditUiEvent.UnmergeAlias(aliasName))
            },
            onMergeClick = onMergeClick,
            canCurate = state.canCurateLibrary,
        )
    }
}

// =============================================================================
// TWO COLUMN LAYOUT (Tablet)
// =============================================================================

@Composable
private fun TwoColumnCardsLayout(
    state: ContributorEditForm,
    onEvent: (ContributorEditUiEvent) -> Unit,
    onMergeClick: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Full-width: Biography (primary content)
        ContributorStudioCard(title = stringResource(Res.string.contributor_biography)) {
            BiographyCardContent(state = state, onEvent = onEvent)
        }

        // Two-column grid: Links + Dates
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                ContributorStudioCard(title = stringResource(Res.string.contributor_links)) {
                    LinksCardContent(state = state, onEvent = onEvent)
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                ContributorStudioCard(title = stringResource(Res.string.contributor_dates)) {
                    DatesCardContent(state = state, onEvent = onEvent)
                }
            }
        }

        // Aliases (always visible; shows a hint + merge button when empty)
        AliasesSection(
            aliases = state.aliases,
            onUnmerge = { aliasName ->
                onEvent(ContributorEditUiEvent.UnmergeAlias(aliasName))
            },
            onMergeClick = onMergeClick,
            canCurate = state.canCurateLibrary,
        )
    }
}

// =============================================================================
// CARD CONTENTS
// =============================================================================

@Composable
private fun BiographyCardContent(
    state: ContributorEditForm,
    onEvent: (ContributorEditUiEvent) -> Unit,
) {
    val description =
        rememberForwardingTextFieldState(state.description) { onEvent(ContributorEditUiEvent.DescriptionChanged(it)) }
    ListenUpTextArea(
        state = description,
        label = stringResource(Res.string.contributor_edit_bio),
        placeholder = stringResource(Res.string.contributor_enter_a_biography),
    )
}

@Composable
private fun LinksCardContent(
    state: ContributorEditForm,
    onEvent: (ContributorEditUiEvent) -> Unit,
) {
    val website =
        rememberForwardingTextFieldState(state.website) { onEvent(ContributorEditUiEvent.WebsiteChanged(it)) }
    ListenUpTextField(
        state = website,
        label = stringResource(Res.string.contributor_edit_website),
        placeholder = stringResource(Res.string.contributor_edit_website_placeholder),
        // A URL keyboard alone still autocorrects words and injects spaces; disable text
        // assistance so URLs are typed verbatim.
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                capitalization = KeyboardCapitalization.None,
            ),
    )
}

@Composable
private fun DatesCardContent(
    state: ContributorEditForm,
    onEvent: (ContributorEditUiEvent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListenUpDatePicker(
            value = state.birthDate,
            onValueChange = { onEvent(ContributorEditUiEvent.BirthDateChanged(it)) },
            label = stringResource(Res.string.contributor_birth_date),
            placeholder = stringResource(Res.string.contributor_select_birth_date),
        )

        ListenUpDatePicker(
            value = state.deathDate,
            onValueChange = { onEvent(ContributorEditUiEvent.DeathDateChanged(it)) },
            label = stringResource(Res.string.contributor_death_date),
            placeholder = stringResource(Res.string.contributor_select_death_date),
        )
    }
}

/** What the open Adjust photo editor is framing, and so what Done stages. */
internal sealed interface ContributorFrameEdit {
    /** A photo just picked: Done stages it with its frame. */
    data class NewPick(
        val bytes: ByteArray,
        val filename: String,
    ) : ContributorFrameEdit {
        override fun equals(other: Any?): Boolean =
            other is NewPick && bytes.contentEquals(other.bytes) && filename == other.filename

        override fun hashCode(): Int = 31 * bytes.contentHashCode() + filename.hashCode()
    }

    /** The photo the form shows (a staged pick, else the saved photo): Done re-stages its frame. */
    data object Existing : ContributorFrameEdit

    /** A pick that could not be read: the editor says so and offers another. */
    data object Undecodable : ContributorFrameEdit
}

/**
 * The Adjust photo editor inside Contributor edit. Its confirm is Done and stages (Q2): a new pick is
 * staged with its frame, a staged pick is staged again with the new frame, and the saved photo stages
 * only its frame. The Save in the form's top bar commits.
 */
@Composable
internal fun ContributorPhotoEditor(
    editing: ContributorFrameEdit,
    state: ContributorEditForm,
    onEvent: (ContributorEditUiEvent) -> Unit,
    onChooseAnother: () -> Unit,
    onDismiss: () -> Unit,
) {
    val stagedBytes = state.pendingImageData
    val stagedName = state.pendingImageFilename
    val savedRequest =
        ifOrNull(editing == ContributorFrameEdit.Existing && stagedBytes == null) {
            rememberContributorImageRequest(state.contributorId, state.imagePath)
        }
    val source =
        when (editing) {
            is ContributorFrameEdit.NewPick -> {
                FrameEditorSource.Bytes(editing.bytes)
            }

            ContributorFrameEdit.Undecodable -> {
                FrameEditorSource.Undecodable
            }

            ContributorFrameEdit.Existing -> {
                stagedBytes?.let(FrameEditorSource::Bytes)
                    ?: savedRequest?.let(FrameEditorSource::Model)
                    ?: FrameEditorSource.Resolving
            }
        }
    FrameEditorDialog(
        source = source,
        initialFrame =
            ifOrNull(editing == ContributorFrameEdit.Existing) {
                state.pendingImageFrame ?: state.imageFrame
            },
        shape = FrameShape.Circle,
        confirm = FrameConfirm.Done,
        previews = scallopFramePreviews(),
        onConfirm = { frame ->
            val event =
                when {
                    editing is ContributorFrameEdit.NewPick -> {
                        ContributorEditUiEvent.UploadImage(editing.bytes, editing.filename, frame)
                    }

                    stagedBytes != null && stagedName != null -> {
                        ContributorEditUiEvent.UploadImage(stagedBytes, stagedName, frame)
                    }

                    else -> {
                        ContributorEditUiEvent.StageFrame(frame)
                    }
                }
            onEvent(event)
            onDismiss()
        },
        onCancel = onDismiss,
        onChooseAnother = onChooseAnother,
    )
}
