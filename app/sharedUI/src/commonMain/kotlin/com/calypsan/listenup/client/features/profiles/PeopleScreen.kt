package com.calypsan.listenup.client.features.profiles

import com.calypsan.listenup.client.design.LocalDeviceContext
import listenup.composeapp.generated.resources.profiles_again_text_streaming
import listenup.composeapp.generated.resources.profiles_remove_text_streaming
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.components.ListenUpAlertDialog
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.auth.components.AuthScaffold
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.PeopleNotice
import com.calypsan.listenup.client.presentation.profiles.PeopleQuestion
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.auth_sign_in
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.profiles_again_text
import listenup.composeapp.generated.resources.profiles_again_title
import listenup.composeapp.generated.resources.profiles_list_manage
import listenup.composeapp.generated.resources.profiles_list_manage_done
import listenup.composeapp.generated.resources.profiles_list_new_account
import listenup.composeapp.generated.resources.profiles_list_sign_in_again
import listenup.composeapp.generated.resources.profiles_list_subtitle
import listenup.composeapp.generated.resources.profiles_list_title
import listenup.composeapp.generated.resources.profiles_list_unnamed
import listenup.composeapp.generated.resources.profiles_menu_add
import listenup.composeapp.generated.resources.profiles_not_now
import listenup.composeapp.generated.resources.profiles_notice_cant_add
import listenup.composeapp.generated.resources.profiles_notice_not_added
import listenup.composeapp.generated.resources.profiles_notice_not_opened
import listenup.composeapp.generated.resources.profiles_notice_not_opened_unnamed
import listenup.composeapp.generated.resources.profiles_notice_removed
import listenup.composeapp.generated.resources.profiles_notice_signed_out
import listenup.composeapp.generated.resources.profiles_remove
import listenup.composeapp.generated.resources.profiles_remove_anyway
import listenup.composeapp.generated.resources.profiles_remove_confirm
import listenup.composeapp.generated.resources.profiles_remove_text
import listenup.composeapp.generated.resources.profiles_remove_title
import listenup.composeapp.generated.resources.profiles_remove_unsent_text
import listenup.composeapp.generated.resources.profiles_remove_unsent_title
import org.jetbrains.compose.resources.stringResource

/** From this many people the tiles are smaller, three to a row. */
private const val PEOPLE_BEFORE_SMALL_TILES = 4

/** What the profile list can do. */
internal data class PeopleActions(
    val choose: (id: String) -> Unit,
    val add: (withNewAccount: Boolean) -> Unit,
    val askToRemove: (id: String) -> Unit,
    val yes: () -> Unit,
    val no: () -> Unit,
    val noticeShown: () -> Unit,
)

/**
 * "Who's listening?": everyone on this device, in the order they came, and a way to add one more.
 *
 * @param startId Whose face has a remote's focus first.
 * @param onFocus Someone's face has it now.
 */
@Composable
internal fun PeopleScreen(
    state: DeviceScreen.People,
    device: String,
    actions: PeopleActions,
    startId: String? = state.lastId,
    onFocus: (id: String) -> Unit = {},
) {
    if (LocalDeviceContext.current.isLeanback) {
        RoomPeople(
            state = state,
            device = device,
            actions = actions,
            startId = startId,
            onFocus = onFocus,
        )
        return
    }
    val snackbars = remember { SnackbarHostState() }
    val notice = state.notice?.let { noticeText(it, device) }
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbars.showSnackbar(notice)
            actions.noticeShown()
        }
    }
    var isManaging by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        AuthScaffold(
            title = stringResource(Res.string.profiles_list_title),
            subtitle = stringResource(Res.string.profiles_list_subtitle),
        ) {
            Tiles(state.faces, isManaging, actions)
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (state.offersNewAccount && !isManaging) {
                    QuietButton(stringResource(Res.string.profiles_list_new_account), onClick = { actions.add(true) })
                }
                if (state.faces.isNotEmpty()) {
                    QuietButton(
                        stringResource(
                            if (isManaging) Res.string.profiles_list_manage_done else Res.string.profiles_list_manage,
                        ),
                        onClick = { isManaging = !isManaging },
                    )
                }
            }
        }
        SnackbarHost(
            snackbars,
            Modifier.align(Alignment.BottomCenter).systemBarsPadding().padding(Spacing.lg),
        )
    }
    state.question?.let { Question(it, device, actions) }
}

@Composable
private fun Tiles(
    faces: List<ProfileFace>,
    isManaging: Boolean,
    actions: PeopleActions,
) {
    val isSmall = faces.size >= PEOPLE_BEFORE_SMALL_TILES
    val columns = if (isSmall) 3 else 2
    val avatar = if (isSmall) AvatarSize.Tile else AvatarSize.Large
    // Null is the tile that adds someone: always the last, and away while people are being removed.
    val tiles: List<ProfileFace?> = if (isManaging) faces else faces + null
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        tiles.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                row.forEach { face ->
                    val place = Modifier.weight(1f).fillMaxHeight()
                    if (face == null) {
                        AddTile(avatar, place, onClick = { actions.add(false) })
                    } else {
                        PersonTile(
                            face = face,
                            avatar = avatar,
                            isManaging = isManaging,
                            actions = actions,
                            modifier = place,
                        )
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PersonTile(
    face: ProfileFace,
    avatar: AvatarSize,
    isManaging: Boolean,
    actions: PeopleActions,
    modifier: Modifier,
) {
    val name = face.name.ifBlank { stringResource(Res.string.profiles_list_unnamed) }
    val remove = stringResource(Res.string.profiles_remove, name)
    Tile(
        modifier = modifier,
        clickLabel = if (isManaging) remove else null,
        longClickLabel = remove,
        onClick = { if (isManaging) actions.askToRemove(face.id) else actions.choose(face.id) },
        onLongClick = { actions.askToRemove(face.id) },
    ) {
        Box {
            NamedAvatar(face.userId, face.name, size = avatar)
            when {
                isManaging -> PersonBadge(ListenUpIcons.Close, Modifier.align(Alignment.TopEnd))
                face.needsSignIn -> PersonBadge(ListenUpIcons.ErrorOutline, Modifier.align(Alignment.BottomEnd))
            }
        }
        TileName(name)
        if (face.needsSignIn) {
            Text(
                stringResource(Res.string.profiles_list_sign_in_again),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        face.email?.let { email ->
            Text(
                text = email,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}

@Composable
private fun AddTile(
    avatar: AvatarSize,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Tile(modifier, onClick = onClick) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(avatar.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(ListenUpIcons.PersonAdd, contentDescription = null) }
        }
        TileName(stringResource(Res.string.profiles_menu_add))
    }
}

@Composable
private fun Tile(
    modifier: Modifier,
    onClick: () -> Unit,
    clickLabel: String? = null,
    longClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHaptics.current
    Surface(
        modifier =
            modifier.clip(MaterialTheme.shapes.extraLarge).combinedClickable(
                role = Role.Button,
                onClickLabel = clickLabel,
                onLongClickLabel = longClickLabel,
                onLongClick =
                    onLongClick?.let { act ->
                        {
                            haptics.longPress()
                            act()
                        }
                    },
            ) {
                haptics.press()
                onClick()
            },
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) { content() }
    }
}

@Composable
private fun TileName(name: String) {
    Text(
        text = name,
        style = MaterialTheme.typography.titleSmall,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Says at a glance what is up with somebody's face, or what choosing it does. */
@Composable
internal fun PersonBadge(
    icon: ImageVector,
    modifier: Modifier,
) {
    Surface(
        modifier = modifier.size(28.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.padding(5.dp))
    }
}

/** What a [PeopleQuestion] says. */
internal data class QuestionWords(
    val title: String,
    val text: String,
    val yes: String,
    val no: String,
)

@Composable
internal fun questionWords(
    question: PeopleQuestion,
    device: String,
): QuestionWords {
    val face = question.face
    // Two people here with one first name need the whole of it.
    val name =
        (if (face.email == null) face.firstName else face.name)
            .ifBlank { stringResource(Res.string.profiles_list_unnamed) }
    // Where nothing can be downloaded there are no downloads to speak of.
    val keepsDownloads = LocalDeviceContext.current.supportsDownloads
    return when (question) {
        is PeopleQuestion.SignInAgain -> {
            QuestionWords(
                title = stringResource(Res.string.profiles_again_title, name),
                text =
                    stringResource(
                        if (keepsDownloads) Res.string.profiles_again_text else Res.string.profiles_again_text_streaming,
                        name,
                        device,
                    ),
                yes = stringResource(Res.string.auth_sign_in),
                no = stringResource(Res.string.profiles_not_now),
            )
        }

        is PeopleQuestion.Remove -> {
            if (question.losesChanges) {
                QuestionWords(
                    title = stringResource(Res.string.profiles_remove_unsent_title, name),
                    text = stringResource(Res.string.profiles_remove_unsent_text, name),
                    yes = stringResource(Res.string.profiles_remove_anyway),
                    no = stringResource(Res.string.common_cancel),
                )
            } else {
                QuestionWords(
                    title = stringResource(Res.string.profiles_remove_title, name, device),
                    text =
                        stringResource(
                            if (keepsDownloads) {
                                Res.string.profiles_remove_text
                            } else {
                                Res.string.profiles_remove_text_streaming
                            },
                            device,
                        ),
                    yes = stringResource(Res.string.profiles_remove_confirm),
                    no = stringResource(Res.string.common_cancel),
                )
            }
        }
    }
}

@Composable
private fun Question(
    question: PeopleQuestion,
    device: String,
    actions: PeopleActions,
) {
    val words = questionWords(question, device)
    when (question) {
        is PeopleQuestion.SignInAgain -> {
            ListenUpAlertDialog(
                onDismissRequest = actions.no,
                title = words.title,
                text = words.text,
                confirmText = words.yes,
                onConfirm = actions.yes,
                dismissText = words.no,
                onDismiss = actions.no,
            )
        }

        is PeopleQuestion.Remove -> {
            ListenUpAlertDialog(
                onDismissRequest = actions.no,
                title = words.title,
                confirmText = words.yes,
                onConfirm = actions.yes,
                confirmBusy = question.isRemoving,
                confirmColor = MaterialTheme.colorScheme.error,
                dismissText = words.no,
                dismissEnabled = !question.isRemoving,
                onDismiss = actions.no,
                focusDismissFirst = true,
            ) { Text(words.text) }
        }
    }
}

@Composable
internal fun noticeText(
    notice: PeopleNotice,
    device: String,
): String =
    when (notice) {
        is PeopleNotice.CouldNotOpen -> {
            if (notice.firstName.isBlank()) {
                stringResource(Res.string.profiles_notice_not_opened_unnamed)
            } else {
                stringResource(Res.string.profiles_notice_not_opened, notice.firstName)
            }
        }

        is PeopleNotice.NotAdded -> {
            stringResource(Res.string.profiles_notice_not_added, notice.firstName)
        }

        is PeopleNotice.SignedOut -> {
            stringResource(Res.string.profiles_notice_signed_out, notice.firstName, device)
        }

        is PeopleNotice.Removed -> {
            stringResource(Res.string.profiles_notice_removed, notice.firstName, device)
        }

        PeopleNotice.CantAddNow -> {
            stringResource(Res.string.profiles_notice_cant_add, device)
        }
    }
