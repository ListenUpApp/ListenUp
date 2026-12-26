package com.calypsan.listenup.client.features.profiles

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.devicesignin.RoomTitle
import com.calypsan.listenup.client.features.devicesignin.focusRing
import com.calypsan.listenup.client.features.devicesignin.roomText
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.PeopleQuestion
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.profiles_checking
import listenup.composeapp.generated.resources.profiles_list_manage
import listenup.composeapp.generated.resources.profiles_list_manage_done
import listenup.composeapp.generated.resources.profiles_list_sign_in_again
import listenup.composeapp.generated.resources.profiles_list_title
import listenup.composeapp.generated.resources.profiles_list_unnamed
import listenup.composeapp.generated.resources.profiles_menu_add
import listenup.composeapp.generated.resources.profiles_remove
import org.jetbrains.compose.resources.stringResource

/** Long enough to read from a sofa. */
private const val NOTICE_SHOWS_MS = 6_000L

private val TileWidth = 144.dp
private const val FOCUSED_FACE_SCALE = 1.1f

/** [PeopleScreen] for a remote: one row of large faces, and what else can be done below them. */
@Composable
internal fun RoomPeople(
    state: DeviceScreen.People,
    device: String,
    actions: PeopleActions,
    startId: String?,
    onFocus: (id: String) -> Unit,
) {
    var isManaging by rememberSaveable { mutableStateOf(false) }
    // A held OK asks its question before it is let go. What is left of that press must not answer it.
    var isStillHeld by remember { mutableStateOf(false) }
    val ask = { id: String ->
        isStillHeld = true
        actions.askToRemove(id)
    }
    RoomTheme {
        Box(
            Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                val isLeftOver = isStillHeld && event.key.isOk
                if (isLeftOver && event.type == KeyEventType.KeyUp) isStillHeld = false
                isLeftOver
            },
        ) {
            val question = state.question
            if (question != null) {
                PlatformBackHandler(enabled = true, onBack = actions.no)
                RoomQuestion(question, device, actions)
            } else {
                PlatformBackHandler(enabled = isManaging) { isManaging = false }
                Column(
                    modifier = Modifier.fillMaxSize().padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    RoomTitle(stringResource(Res.string.profiles_list_title))
                    Notice(state, device, actions.noticeShown)
                    val below = remember { FocusRequester() }
                    Faces(
                        faces = state.faces,
                        startId = startId,
                        isManaging = isManaging,
                        onFocus = onFocus,
                        choose = { if (isManaging) actions.askToRemove(it) else actions.choose(it) },
                        hold = ask,
                        below = below,
                    )
                    BelowTheFaces(
                        isManaging = isManaging,
                        add = { actions.add(false) },
                        manage = { isManaging = !isManaging },
                        first = below,
                    )
                }
            }
        }
    }
}

@Composable
private fun BelowTheFaces(
    isManaging: Boolean,
    add: () -> Unit,
    manage: () -> Unit,
    first: FocusRequester,
) {
    Row(
        modifier = Modifier.padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (!isManaging) {
            RemoteButton(
                text = stringResource(Res.string.profiles_menu_add),
                onClick = add,
                modifier = Modifier.focusRequester(first),
                icon = ListenUpIcons.PersonAdd,
            )
        }
        // The same button before and after, so it keeps the focus.
        key("manage") {
            RemoteButton(
                text =
                    stringResource(
                        if (isManaging) Res.string.profiles_list_manage_done else Res.string.profiles_list_manage,
                    ),
                onClick = manage,
                modifier = if (isManaging) Modifier.focusRequester(first) else Modifier,
            )
        }
    }
}

private val Key.isOk get() = this == Key.DirectionCenter || this == Key.Enter || this == Key.NumPadEnter

/** Something that has just happened. It has a place of its own, so nothing moves when it comes or goes. */
@Composable
private fun Notice(
    state: DeviceScreen.People,
    device: String,
    onShown: () -> Unit,
) {
    val text = state.notice?.let { noticeText(it, device) }
    val currentOnShown by rememberUpdatedState(onShown)
    LaunchedEffect(text) {
        if (text != null) {
            delay(NOTICE_SHOWS_MS)
            currentOnShown()
        }
    }
    Box(Modifier.height(56.dp).padding(horizontal = 58.dp), contentAlignment = Alignment.Center) {
        if (text != null) {
            Text(
                text = text,
                style = roomText(size = 18.sp, line = 24.sp),
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun Faces(
    faces: List<ProfileFace>,
    startId: String?,
    isManaging: Boolean,
    onFocus: (id: String) -> Unit,
    choose: (id: String) -> Unit,
    hold: (id: String) -> Unit,
    below: FocusRequester,
) {
    val start = remember { FocusRequester() }
    val startsOn = remember { faces.firstOrNull { it.id == startId } ?: faces.firstOrNull() }
    LaunchedEffect(Unit) { if (startsOn != null) start.requestFocus() }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // More of them than fit move along with the focus.
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 48.dp)) {
            faces.forEach { face ->
                key(face.id) {
                    Face(
                        face = face,
                        isManaging = isManaging,
                        choose = { choose(face.id) },
                        hold = { hold(face.id) },
                        modifier =
                            Modifier
                                .then(if (face.id == startsOn?.id) Modifier.focusRequester(start) else Modifier)
                                // The first button, not the one that happens to be nearest.
                                .focusProperties { down = below }
                                .onFocusChanged { if (it.isFocused) onFocus(face.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun Face(
    face: ProfileFace,
    isManaging: Boolean,
    choose: () -> Unit,
    hold: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) FOCUSED_FACE_SCALE else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    )
    val name = face.name.ifBlank { stringResource(Res.string.profiles_list_unnamed) }
    val remove = stringResource(Res.string.profiles_remove, name)
    Column(
        modifier =
            modifier
                .width(TileWidth)
                .combinedClickable(
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = remove.takeIf { isManaging },
                    onLongClickLabel = remove,
                    onLongClick = hold,
                    onClick = choose,
                ).padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.focusRing(isFocused, corner = AvatarSize.Large.dp / 2),
        ) {
            NamedAvatar(face.userId, face.name, size = AvatarSize.Large)
            when {
                isManaging -> PersonBadge(ListenUpIcons.Close, Modifier.align(Alignment.TopEnd))
                face.needsSignIn -> PersonBadge(ListenUpIcons.ErrorOutline, Modifier.align(Alignment.BottomEnd))
            }
        }
        Text(
            text = name,
            style =
                roomText(
                    size = 17.sp,
                    line = 22.sp,
                    weight = if (isFocused) FontWeight.Bold else FontWeight.Medium,
                ),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 18.dp),
        )
        if (face.needsSignIn) {
            Text(
                text = stringResource(Res.string.profiles_list_sign_in_again),
                style = roomText(size = 14.sp, line = 18.sp),
                color = MaterialTheme.colorScheme.error,
            )
        }
        face.email?.let { email ->
            Text(
                text = email,
                style = roomText(size = 14.sp, line = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

/** The answer that changes nothing comes first, and has the focus. */
@Composable
private fun RoomQuestion(
    question: PeopleQuestion,
    device: String,
    actions: PeopleActions,
) {
    val words = questionWords(question, device)
    val isRemoving = question is PeopleQuestion.Remove && question.isRemoving
    // Asked again in stronger words, it starts from the safe answer again.
    key(words.title) {
        RoomMessage(title = words.title, texts = [words.text], face = question.face) {
            MainButton(words.no, actions.no)
            RemoteButton(
                text = if (isRemoving) stringResource(Res.string.profiles_checking) else words.yes,
                onClick = actions.yes,
                whyNot = stringResource(Res.string.profiles_checking).takeIf { isRemoving },
            )
        }
    }
}
