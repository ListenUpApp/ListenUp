package com.calypsan.listenup.client.features.contributoredit.components

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.calypsan.listenup.client.design.components.AdjustPhotoButton
import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import androidx.compose.material3.LocalContentColor
import com.calypsan.listenup.client.design.components.CoverScrim
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.calypsan.listenup.api.dto.image.ImageFrame
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ContributorCoverImage
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicatorSmall
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.components.ListenUpTextFieldVariant

import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.DisplayFontFamily
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_back
import listenup.composeapp.generated.resources.edit_adjust_photo
import listenup.composeapp.generated.resources.common_name
import listenup.composeapp.generated.resources.contributor_change_photo
import listenup.composeapp.generated.resources.contributor_contributor_photo
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions

/**
 * Identity header with large avatar and name field side by side.
 *
 * @param frame How the shown photo sits in its circle; null is the centre crop.
 * @param onAdjustPhoto Opens the Adjust photo editor; null when there is no photo to adjust, which hides the button.
 * @param photoFraming Whether the server can keep how the photo is framed.
 * @param actions Top-bar actions (the screen's Save), trailing the back button in the top row.
 */
@Suppress("LongMethod")
@Composable
fun ContributorIdentityHeader(
    contributorId: String,
    imagePath: String?,
    stagingImagePath: String?,
    frame: ImageFrame?,
    name: String,
    colorScheme: ContributorColorScheme,
    isUploadingImage: Boolean,
    onNameChange: (String) -> Unit,
    onAvatarClick: () -> Unit,
    onAdjustPhoto: (() -> Unit)?,
    photoFraming: FeatureAvailability,
    onBackClick: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val surfaceColor = MaterialTheme.colorScheme.surface

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(Spacing.lg),
    ) {
        // Floating back button, with the screen's actions at the row's end
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBackClick,
                modifier =
                    Modifier
                        .size(48.dp)
                        .background(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = CircleShape,
                        ),
            ) {
                Icon(
                    imageVector = ListenUpIcons.ArrowBackFilled,
                    contentDescription = stringResource(Res.string.common_back),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            actions()
        }

        Spacer(modifier = Modifier.height(Spacing.xl))

        // Avatar + Name row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Large editable avatar (120dp) - tappable for upload - with Adjust photo under it
            EditableAvatar(
                contributorId = contributorId,
                imagePath = imagePath,
                stagingImagePath = stagingImagePath,
                frame = frame,
                name = name,
                colorScheme = colorScheme,
                isUploadingImage = isUploadingImage,
                onAvatarClick = onAvatarClick,
                onAdjustPhoto = onAdjustPhoto.takeIf { photoFraming.isAvailable },
            )

            // Name field — large editorial hero variant of the canonical text field.
            val nameState = rememberForwardingTextFieldState(name, onEdited = onNameChange)
            ListenUpTextField(
                state = nameState,
                placeholder = stringResource(Res.string.common_name),
                variant = ListenUpTextFieldVariant.Hero,
                heroContainerColor = surfaceColor,
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
        }
        // With its reason the button is wider than the photo, so it goes under the row and leaves the name its room.
        if (onAdjustPhoto != null && !photoFraming.isAvailable) {
            Spacer(modifier = Modifier.height(Spacing.md))
            AdjustPhotoButton(onClick = onAdjustPhoto, availability = photoFraming, enabled = !isUploadingImage)
        }
    }
}

/** The 120 dp photo (tap to pick another) with its initials fallback, and Adjust photo under it. */
@Composable
private fun EditableAvatar(
    contributorId: String,
    imagePath: String?,
    stagingImagePath: String?,
    frame: ImageFrame?,
    name: String,
    colorScheme: ContributorColorScheme,
    isUploadingImage: Boolean,
    onAvatarClick: () -> Unit,
    onAdjustPhoto: (() -> Unit)?,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ElevatedCard(
            onClick = onAvatarClick,
            shape = CircleShape,
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 12.dp),
            colors =
                CardDefaults.elevatedCardColors(
                    containerColor = colorScheme.primary,
                ),
            modifier = Modifier.size(120.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                var imageLoaded by remember(contributorId) { mutableStateOf(false) }

                if (!imageLoaded) {
                    Text(
                        text =
                            name
                                .trim()
                                .split("\\s+".toRegex())
                                .let { parts ->
                                    when {
                                        parts.size >= 2 -> "${parts[0].first()}${parts[1].first()}"
                                        name.length >= 2 -> name.take(2)
                                        else -> name.take(1)
                                    }
                                }.uppercase(),
                        style =
                            MaterialTheme.typography.displaySmall.copy(
                                fontFamily = DisplayFontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                        color = colorScheme.onPrimary,
                    )
                }

                ContributorCoverImage(
                    contributorId = contributorId,
                    imagePath = imagePath,
                    stagingImagePath = stagingImagePath,
                    contentDescription = stringResource(Res.string.contributor_contributor_photo),
                    frame = frame,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                    onState = { state ->
                        if (state is coil3.compose.AsyncImagePainter.State.Success) {
                            imageLoaded = true
                        }
                    },
                )

                // Loading overlay during upload
                if (isUploadingImage) {
                    CoverScrim(modifier = Modifier.fillMaxSize()) {
                        ListenUpLoadingIndicatorSmall(color = LocalContentColor.current)
                    }
                } else {
                    // Edit indicator
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .size(32.dp)
                                .background(
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                                    shape = CircleShape,
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = ListenUpIcons.CameraAltFilled,
                            contentDescription = stringResource(Res.string.contributor_change_photo),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
        if (onAdjustPhoto != null) {
            AdjustPhotoButton(
                onClick = onAdjustPhoto,
                availability = FeatureAvailability.Available,
                enabled = !isUploadingImage,
            )
        }
    }
}
