package com.calypsan.listenup.client.features.profiles

import listenup.composeapp.generated.resources.profiles_checking
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import listenup.composeapp.generated.resources.profiles_pin_is_new
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.TwoPaneMinWidth
import com.calypsan.listenup.client.design.components.ListenUpAlertDialog
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.auth.components.AuthBrandPanel
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.NewPinProblem
import com.calypsan.listenup.client.presentation.profiles.PinProblem
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_back
import listenup.composeapp.generated.resources.profiles_back_to_list
import listenup.composeapp.generated.resources.profiles_list_unnamed
import listenup.composeapp.generated.resources.profiles_new_pin_again_text
import listenup.composeapp.generated.resources.profiles_new_pin_again_title
import listenup.composeapp.generated.resources.profiles_new_pin_different
import listenup.composeapp.generated.resources.profiles_new_pin_failed
import listenup.composeapp.generated.resources.profiles_new_pin_no_server
import listenup.composeapp.generated.resources.profiles_new_pin_text
import listenup.composeapp.generated.resources.profiles_new_pin_title
import listenup.composeapp.generated.resources.profiles_new_pin_welcome
import listenup.composeapp.generated.resources.profiles_new_pin_welcome_text
import listenup.composeapp.generated.resources.profiles_pin_already_here
import listenup.composeapp.generated.resources.profiles_pin_cant_check_text
import listenup.composeapp.generated.resources.profiles_pin_cant_check_title
import listenup.composeapp.generated.resources.profiles_pin_forgot
import listenup.composeapp.generated.resources.profiles_pin_prompt
import listenup.composeapp.generated.resources.profiles_pin_wrong
import listenup.composeapp.generated.resources.profiles_pin_wrong_last
import listenup.composeapp.generated.resources.profiles_pin_wrong_last_offline
import listenup.composeapp.generated.resources.profiles_stop_confirm
import listenup.composeapp.generated.resources.profiles_stop_keep
import listenup.composeapp.generated.resources.profiles_stop_text
import listenup.composeapp.generated.resources.profiles_stop_title
import listenup.composeapp.generated.resources.profiles_try_again
import org.jetbrains.compose.resources.stringResource

/** A check that answers sooner than this shows no loader. */
private const val LOADER_AFTER_MS = 500L

/** Below this height a phone lies on its side, and the words go beside the keys instead of above them. */
private val StackedMinHeight = 600.dp

/** Taller than any phone held upright. */
private val TabletMinHeight = 1000.dp

/** The keypad that opens one person's library. */
@Composable
internal fun EnterPinScreen(
    state: DeviceScreen.EnterPin,
    device: String,
    onPin: (String) -> Unit,
    onForgot: () -> Unit,
    onTryAgain: () -> Unit,
    onBack: () -> Unit,
) {
    val problem = state.problem
    if (problem == PinProblem.CantCheck) {
        CantCheckScreen(face = state.face, device = device, onTryAgain = onTryAgain, onBack = onBack)
        return
    }
    PinScreen(
        step = state.face.id,
        problem = problem,
        problemText = (problem as? PinProblem.Wrong)?.let { wrongPinText(it) },
        isBusy = state.isChecking,
        onPin = onPin,
        onBack = onBack,
        header = { onColor ->
            NamedAvatar(state.face.userId, state.face.name)
            Spacer(Modifier.height(Spacing.md))
            PinTitle(
                title = state.face.name.ifBlank { stringResource(Res.string.profiles_list_unnamed) },
                text =
                    when {
                        state.isNewPin -> stringResource(Res.string.profiles_pin_is_new)
                        state.isAlreadyHere -> stringResource(Res.string.profiles_pin_already_here, device)
                        else -> stringResource(Res.string.profiles_pin_prompt)
                    },
                onColor = onColor,
            )
        },
        footer = {
            QuietButton(stringResource(Res.string.profiles_pin_forgot), onForgot, enabled = !state.isChecking)
        },
    )
}

/** A new PIN, typed twice, for someone new or someone who forgot theirs. */
@Composable
internal fun ChoosePinScreen(
    state: DeviceScreen.ChoosePin,
    device: String,
    onPin: (String) -> Unit,
    onKeepAdding: () -> Unit,
    onStopAdding: () -> Unit,
    onBack: () -> Unit,
) {
    if (state.asksToStop && LocalDeviceContext.current.isLeanback) {
        ProfileMessage(
            title = stringResource(Res.string.profiles_stop_title, state.firstName),
            texts = [stringResource(Res.string.profiles_stop_text, state.firstName, device)],
            onBack = onKeepAdding,
        ) {
            MainButton(stringResource(Res.string.profiles_stop_keep), onKeepAdding)
            QuietButton(stringResource(Res.string.profiles_stop_confirm), onStopAdding)
        }
        return
    }
    PinScreen(
        step = state.isSecondTime,
        problem = state.problem,
        problemText = state.problem?.let { newPinProblemText(it) },
        isBusy = state.isSaving,
        onPin = onPin,
        onBack = onBack,
        header = { onColor ->
            when {
                state.isSecondTime -> {
                    PinTitle(
                        stringResource(Res.string.profiles_new_pin_again_title),
                        stringResource(Res.string.profiles_new_pin_again_text),
                        onColor,
                    )
                }

                state.isNewPerson && state.firstName.isNotBlank() -> {
                    PinTitle(
                        stringResource(Res.string.profiles_new_pin_welcome, state.firstName),
                        stringResource(Res.string.profiles_new_pin_welcome_text),
                        onColor,
                    )
                }

                else -> {
                    PinTitle(
                        stringResource(Res.string.profiles_new_pin_title),
                        stringResource(Res.string.profiles_new_pin_text),
                        onColor,
                    )
                }
            }
        },
    )
    if (state.asksToStop && !LocalDeviceContext.current.isLeanback) {
        ListenUpAlertDialog(
            onDismissRequest = onKeepAdding,
            title = stringResource(Res.string.profiles_stop_title, state.firstName),
            text = stringResource(Res.string.profiles_stop_text, state.firstName, device),
            confirmText = stringResource(Res.string.profiles_stop_confirm),
            onConfirm = onStopAdding,
            dismissText = stringResource(Res.string.profiles_stop_keep),
            onDismiss = onKeepAdding,
            confirmColor = MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * Words, four dots and the keys, for every PIN there is to type. A wide window has the words in the brand's panel, and a
 * phone on its side has them beside the keys.
 *
 * @param step See [rememberPinEntry].
 * @param header The words. Told whether they stand on the brand's colour.
 */
@Composable
internal fun PinScreen(
    step: Any?,
    problem: Any?,
    problemText: String?,
    isBusy: Boolean,
    onPin: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    footer: @Composable () -> Unit = {},
    header: @Composable (onColor: Boolean) -> Unit,
) {
    val shake = rememberShake()
    val entry = rememberPinEntry(step = step, problem = problem, isBusy = isBusy, shake = shake::run, onPin = onPin)
    val isRoom = LocalDeviceContext.current.isLeanback
    val focus = remember { FocusRequester() }
    LaunchedEffect(isRoom) { if (!isRoom) focus.requestFocus() }
    val words = problemText.takeIf { entry.showsProblem }
    if (isRoom) {
        RoomPin(
            entry = entry,
            shake = shake,
            problemText = words,
            isBusy = isBusy,
            footer = footer,
            header = { header(false) },
        )
        return
    }
    Surface(
        modifier =
            modifier
                .fillMaxSize()
                .onKeyEvent { event ->
                    when {
                        event.key == Key.Escape -> {
                            if (event.type == KeyEventType.KeyDown) onBack()
                            true
                        }

                        isBusy -> {
                            false
                        }

                        else -> {
                            entry.onKey(event)
                        }
                    }
                }.focusRequester(focus)
                .focusable(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        val pane = @Composable { keyHeight: Dp, title: (@Composable () -> Unit)? ->
            PinPane(
                entry = entry,
                shake = shake,
                problemText = words,
                isBusy = isBusy,
                keyHeight = keyHeight,
                onBack = onBack,
                footer = footer,
                header = title,
            )
        }
        BoxWithConstraints {
            val available = maxWidth
            val isBeside = available >= TwoPaneMinWidth || maxHeight < StackedMinHeight
            if (isBeside) {
                val keyHeight = ((maxHeight - 190.dp) / 4).coerceIn(44.dp, 72.dp)
                Row {
                    AuthBrandPanel(available) { PinWords(Modifier.fillMaxSize().systemBarsPadding()) { header(true) } }
                    pane(keyHeight, null)
                }
            } else {
                pane(66.dp) { header(false) }
            }
        }
    }
}

@Composable
private fun PinWords(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier.padding(horizontal = Spacing.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun PinPane(
    entry: PinEntry,
    shake: DotShake,
    problemText: String?,
    isBusy: Boolean,
    keyHeight: Dp,
    onBack: () -> Unit,
    footer: @Composable () -> Unit,
    header: (@Composable () -> Unit)?,
) {
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
        val height = maxHeight
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = height)
                    .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
            // With the words above them the keys go to the bottom, where a thumb reaches them. An upright tablet is no
            // thumb's reach, and there they stay beside what they fill in.
            verticalArrangement =
                if (header == null || height >= TabletMinHeight) Arrangement.Center else Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (header != null) {
                    Spacer(Modifier.height(48.dp))
                    PinWords { header() }
                    Spacer(Modifier.height(Spacing.lg))
                }
                PinDots(entry, shake)
                // Room for the longest problem, so nothing below moves when one appears.
                Box(
                    modifier =
                        Modifier
                            .padding(vertical = Spacing.md)
                            .heightIn(min = if (header == null) 48.dp else 88.dp)
                            .widthIn(max = 324.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    when {
                        isBusy -> LateLoader()
                        problemText != null -> PinProblemText(problemText)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PinKeys(entry, enabled = !isBusy, keyHeight = keyHeight)
                Spacer(Modifier.height(Spacing.sm))
                footer()
            }
        }
        BackArrow(onBack, enabled = !isBusy)
    }
}

/** A loader that keeps out of the way of an answer that comes at once. */
@Composable
internal fun LateLoader() {
    var isLate by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(LOADER_AFTER_MS)
        isLate = true
    }
    if (isLate) ListenUpLoadingIndicator()
}

@Composable
internal fun BackArrow(
    onBack: () -> Unit,
    enabled: Boolean = true,
) {
    IconButton(onClick = onBack, enabled = enabled, modifier = Modifier.padding(Spacing.xs)) {
        Icon(ListenUpIcons.ArrowBack, contentDescription = stringResource(Res.string.common_back))
    }
}

@Composable
internal fun QuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (LocalDeviceContext.current.isLeanback) {
        // Beside the others in its row, so never the width it has on a phone.
        RemoteButton(text, onClick, whyNot = stringResource(Res.string.profiles_checking).takeUnless { enabled })
        return
    }
    val haptics = LocalHaptics.current
    TextButton(
        onClick = {
            haptics.press()
            onClick()
        },
        enabled = enabled,
        modifier = modifier,
    ) { Text(text) }
}

/** What this screen is for. With a remote it has the focus first, unless something else [takesFocus]. */
@Composable
internal fun MainButton(
    text: String,
    onClick: () -> Unit,
    isBusy: Boolean = false,
    takesFocus: Boolean = true,
) {
    if (!LocalDeviceContext.current.isLeanback) {
        ListenUpButton(text = text, onClick = onClick, enabled = !isBusy, isLoading = isBusy)
        return
    }
    val focus = remember { FocusRequester() }
    if (takesFocus) LaunchedEffect(Unit) { focus.requestFocus() }
    RemoteButton(
        text = text,
        onClick = onClick,
        modifier = Modifier.focusRequester(focus),
        whyNot = text.takeIf { isBusy },
    )
}

@Composable
internal fun PinTitle(
    title: String,
    text: String,
    onColor: Boolean,
) {
    if (LocalDeviceContext.current.isLeanback) {
        RoomWords(title, text)
        return
    }
    val colors = MaterialTheme.colorScheme
    Text(
        text = title,
        style = if (onColor) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
        color = if (onColor) colors.onPrimaryContainer else colors.onSurface,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(Spacing.xs))
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (onColor) colors.onPrimaryContainer else colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.widthIn(max = 360.dp),
    )
}

@Composable
private fun CantCheckScreen(
    face: ProfileFace,
    device: String,
    onTryAgain: () -> Unit,
    onBack: () -> Unit,
) {
    ProfileMessage(
        title = stringResource(Res.string.profiles_pin_cant_check_title),
        face = face,
        onBack = onBack,
        actions = {
            MainButton(stringResource(Res.string.profiles_try_again), onClick = onTryAgain)
            QuietButton(stringResource(Res.string.profiles_back_to_list), onBack, Modifier.fillMaxWidth())
        },
        texts = [stringResource(Res.string.profiles_pin_cant_check_text, device)],
    )
}

/** A title, some words and what to do: for every state here that isn't a list or a keypad. */
@Composable
internal fun ProfileMessage(
    title: String,
    texts: List<String>,
    onBack: () -> Unit,
    face: ProfileFace? = null,
    header: (@Composable () -> Unit)? = null,
    actions: @Composable () -> Unit,
) {
    if (LocalDeviceContext.current.isLeanback) {
        RoomMessage(
            title = title,
            texts = texts,
            face = face,
            header = header,
            actions = actions,
        )
        return
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier =
                    Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = Spacing.xl, end = Spacing.xl, top = 72.dp, bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                if (face != null) {
                    Box(Modifier.size(96.dp)) { NamedAvatar(face.userId, face.name) }
                }
                header?.invoke()
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading() },
                )
                texts.forEach { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                actions()
            }
            Box(Modifier.align(Alignment.TopStart)) { BackArrow(onBack) }
        }
    }
}

@Composable
private fun wrongPinText(problem: PinProblem.Wrong): String =
    when {
        problem.triesLeft > 1 -> stringResource(Res.string.profiles_pin_wrong, problem.triesLeft)
        problem.isOffline -> stringResource(Res.string.profiles_pin_wrong_last_offline)
        else -> stringResource(Res.string.profiles_pin_wrong_last)
    }

@Composable
internal fun newPinProblemText(problem: NewPinProblem): String =
    stringResource(
        when (problem) {
            NewPinProblem.DIFFERENT -> Res.string.profiles_new_pin_different
            NewPinProblem.NO_SERVER -> Res.string.profiles_new_pin_no_server
            NewPinProblem.OTHER -> Res.string.profiles_new_pin_failed
        },
    )
