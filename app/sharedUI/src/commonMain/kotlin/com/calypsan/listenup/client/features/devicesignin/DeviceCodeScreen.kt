package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.qr.QrImage
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.presentation.auth.DeviceCodeUiState
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.device_sign_in_tv_bigger
import listenup.composeapp.generated.resources.device_sign_in_tv_bigger_back
import listenup.composeapp.generated.resources.device_sign_in_tv_cant_scan
import listenup.composeapp.generated.resources.device_sign_in_tv_code_back
import listenup.composeapp.generated.resources.device_sign_in_tv_code_spoken
import listenup.composeapp.generated.resources.device_sign_in_tv_declined_text
import listenup.composeapp.generated.resources.device_sign_in_tv_declined_title
import listenup.composeapp.generated.resources.device_sign_in_tv_getting
import listenup.composeapp.generated.resources.device_sign_in_tv_lost_panel
import listenup.composeapp.generated.resources.device_sign_in_tv_lost_password
import listenup.composeapp.generated.resources.device_sign_in_tv_lost_text
import listenup.composeapp.generated.resources.device_sign_in_tv_lost_title
import listenup.composeapp.generated.resources.device_sign_in_tv_new_code
import listenup.composeapp.generated.resources.device_sign_in_tv_new_code_spoken
import listenup.composeapp.generated.resources.device_sign_in_tv_password
import listenup.composeapp.generated.resources.device_sign_in_tv_scan
import listenup.composeapp.generated.resources.device_sign_in_tv_scan_add
import listenup.composeapp.generated.resources.device_sign_in_tv_title
import listenup.composeapp.generated.resources.device_sign_in_tv_title_add
import listenup.composeapp.generated.resources.device_sign_in_tv_type
import listenup.composeapp.generated.resources.device_sign_in_tv_type_spoken
import listenup.composeapp.generated.resources.device_sign_in_tv_used_up
import listenup.composeapp.generated.resources.device_sign_in_tv_wait_panel
import listenup.composeapp.generated.resources.device_sign_in_tv_wait_text
import listenup.composeapp.generated.resources.device_sign_in_tv_wait_title
import org.jetbrains.compose.resources.stringResource

private const val CODE_FADE_MS = 200
internal val CodeSize = 314.dp
private val BigPanel = 460.dp
private val BigCodeSize = BigPanel - 4.dp

/** How far below its panel's top the code stands. */
internal val CodeTop = 10.dp

/** How much of its panel's width the code takes, with its margin. */
internal val CODE_SHARE = CodeSize / PanelWidth
internal val BIG_CODE_SHARE = BigCodeSize / BigPanel
private val CodeInk = Color(0xFF1A1110)

/**
 * A device waiting to be signed in from a phone: a code to scan, or to type.
 *
 * @param serverName The server it signs in to, once known.
 * @param isAdding Whether others already use this device, so somebody else than whoever holds the remote should scan.
 * @param onWelcomed The person signed in has been greeted, and their library can open.
 */
@Composable
internal fun DeviceCodeScreen(
    state: DeviceCodeUiState,
    serverName: String?,
    isAdding: Boolean,
    onPassword: () -> Unit,
    onNewCode: () -> Unit,
    onWelcomed: () -> Unit,
) {
    // What was on screen when somebody approved: the welcome grows out of it.
    var waiting by remember { mutableStateOf<DeviceCodeUiState>(DeviceCodeUiState.GettingCode) }
    var panel by remember { mutableStateOf(Rect.Zero) }
    var isBigger by rememberSaveable { mutableStateOf(false) }
    if (state !is DeviceCodeUiState.SignedIn) waiting = state
    val code = state.codeToScan()

    RoomTheme {
        when {
            state is DeviceCodeUiState.SignedIn -> {
                WelcomeMoment(
                    person = state,
                    link = waiting.codeToScan()?.link,
                    from = panel,
                    letters = waiting.codeToScan()?.code.takeIf { !isBigger },
                    onWelcomed = onWelcomed,
                ) { if (!isBigger) LeavingWords(waiting, serverName, isAdding) }
            }

            isBigger && code != null -> {
                PlatformBackHandler(enabled = true) { isBigger = false }
                BiggerCode(
                    code = code,
                    serverName = serverName,
                    onPlaced = { panel = it },
                    onClose = { isBigger = false },
                )
            }

            else -> {
                Waiting(
                    state = state,
                    serverName = serverName,
                    isAdding = isAdding,
                    onPassword = onPassword,
                    onNewCode = onNewCode,
                    onBigger = { isBigger = true },
                    onPlaced = { panel = it },
                )
            }
        }
    }
}

/** The code somebody could scan now, if there is one. */
private fun DeviceCodeUiState.codeToScan(): DeviceCodeUiState.Showing? =
    (this as? DeviceCodeUiState.Showing)?.takeIf { !it.isOffline }

private val DeviceCodeUiState.isLost: Boolean
    get() =
        when (this) {
            is DeviceCodeUiState.Showing -> isOffline

            is DeviceCodeUiState.CantGetCode -> error !is AuthError.RateLimited

            DeviceCodeUiState.Declined, DeviceCodeUiState.GettingCode, DeviceCodeUiState.NotSupported,
            is DeviceCodeUiState.SignedIn,
            -> false
        }

@Composable
private fun Waiting(
    state: DeviceCodeUiState,
    serverName: String?,
    isAdding: Boolean,
    onPassword: () -> Unit,
    onNewCode: () -> Unit,
    onBigger: () -> Unit,
    onPlaced: (Rect) -> Unit,
) {
    val onPanel = remember { FocusRequester() }
    val onButton = remember { FocusRequester() }
    val isDeclined = state == DeviceCodeUiState.Declined
    LaunchedEffect(isDeclined) { (if (isDeclined) onButton else onPanel).requestFocus() }

    RoomColumns(
        words = { WaitingWords(state, serverName, isAdding) },
        buttons = {
            val towardsPanel =
                Modifier.focusProperties {
                    if (!isDeclined) {
                        right = onPanel
                        up = onPanel
                    }
                }
            if (isDeclined) {
                RemoteButton(
                    text = stringResource(Res.string.device_sign_in_tv_new_code),
                    onClick = onNewCode,
                    modifier = Modifier.focusRequester(onButton),
                )
            }
            val whyNoPassword =
                if (state.isLost) stringResource(Res.string.device_sign_in_tv_lost_password) else null
            RemoteButton(
                text = stringResource(Res.string.device_sign_in_tv_password),
                onClick = onPassword,
                modifier = if (isDeclined) Modifier else towardsPanel.focusRequester(onButton),
                whyNot = whyNoPassword,
            )
            if (whyNoPassword != null) Text(whyNoPassword, style = roomText(14.5.sp, 20.sp))
        },
        panel = {
            CodePanel(
                state = state,
                onBigger = onBigger,
                onPlaced = onPlaced,
                modifier =
                    Modifier.focusRequester(onPanel).focusProperties {
                        canFocus = !isDeclined
                        left = onButton
                        down = onButton
                    },
            )
        },
    )
}

@Composable
private fun WaitingWords(
    state: DeviceCodeUiState,
    serverName: String?,
    isAdding: Boolean,
) {
    Column {
        RoomServer(serverName)
        RoomTitle(
            stringResource(
                when {
                    state == DeviceCodeUiState.Declined -> Res.string.device_sign_in_tv_declined_title
                    isAdding -> Res.string.device_sign_in_tv_title_add
                    else -> Res.string.device_sign_in_tv_title
                },
            ),
        )
        RoomLead(
            stringResource(
                when {
                    state == DeviceCodeUiState.Declined -> Res.string.device_sign_in_tv_declined_text
                    state.isLost -> Res.string.device_sign_in_tv_lost_title
                    state is DeviceCodeUiState.CantGetCode -> Res.string.device_sign_in_tv_wait_title
                    isAdding -> Res.string.device_sign_in_tv_scan_add
                    else -> Res.string.device_sign_in_tv_scan
                },
            ),
        )
        if (state.codeToScan() != null || state == DeviceCodeUiState.GettingCode) {
            val question = stringResource(Res.string.device_sign_in_tv_cant_scan)
            val spoken = "$question ${stringResource(Res.string.device_sign_in_tv_type_spoken)}"
            Text(
                text = "$question ${stringResource(Res.string.device_sign_in_tv_type)}".withBold(question),
                style = roomText(size = 16.sp, line = 23.sp),
                modifier =
                    Modifier
                        .padding(top = 18.dp)
                        .width(410.dp)
                        .clearAndSetSemantics { contentDescription = spoken },
            )
        }
    }
}

/** One panel in one place, whatever is in it. OK makes the code bigger, so a press by reflex never leads away from it. */
@Composable
private fun CodePanel(
    state: DeviceCodeUiState,
    onBigger: () -> Unit,
    onPlaced: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val code = state.codeToScan()
    val history = remember { CodeHistory() }
    val news = remember(code?.code, state.isLost) { history.next(code?.code, state.isLost) }
    val spoken = code?.let { spokenCode(it.code, news) }
    val hint = stringResource(Res.string.device_sign_in_tv_bigger)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(
            modifier
                .onGloballyPositioned { onPlaced(it.boundsInRoot()) }
                .focusRing(isFocused, PanelCorner)
                .clickable(interactions, indication = null) { if (code != null) onBigger() }
                .then(
                    if (spoken == null) {
                        Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                    } else {
                        Modifier.clearAndSetSemantics {
                            contentDescription = "$spoken. $hint"
                            liveRegion = LiveRegionMode.Polite
                            role = Role.Button
                            onClick {
                                onBigger()
                                true
                            }
                        }
                    },
                ),
        ) {
            Crossfade(state.panelContent(), animationSpec = tween(CODE_FADE_MS)) { content -> PanelInside(content) }
        }
        Text(
            text = if (isFocused && code != null) hint else "",
            style = roomText(size = 14.5.sp, line = 20.sp),
        )
    }
}

/** What is in the panel, so that it fades only when that changes. */
private sealed interface PanelContent {
    data object Getting : PanelContent

    /** One to scan, or to type. */
    data class Code(
        val code: String,
        val link: String,
    ) : PanelContent

    data object Lost : PanelContent

    data object ToldToWait : PanelContent

    data object UsedUp : PanelContent
}

private fun DeviceCodeUiState.panelContent(): PanelContent =
    when (this) {
        is DeviceCodeUiState.Showing -> if (isOffline) PanelContent.Lost else PanelContent.Code(code, link)

        is DeviceCodeUiState.CantGetCode -> if (isLost) PanelContent.Lost else PanelContent.ToldToWait

        DeviceCodeUiState.Declined -> PanelContent.UsedUp

        DeviceCodeUiState.GettingCode, DeviceCodeUiState.NotSupported, is DeviceCodeUiState.SignedIn,
        -> PanelContent.Getting
    }

@Composable
private fun PanelInside(content: PanelContent) {
    when (content) {
        PanelContent.Getting -> {
            RoomPanel {
                ListenUpLoadingIndicator(size = 56.dp)
                PanelMessage(stringResource(Res.string.device_sign_in_tv_getting))
            }
        }

        is PanelContent.Code -> {
            Column(
                modifier =
                    Modifier
                        .size(PanelWidth, PanelHeight)
                        .background(Color.White, RoundedCornerShape(PanelCorner))
                        .padding(top = CodeTop),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                QrImage(content.link, Modifier.size(CodeSize))
                CodeLetters(content.code, Modifier.weight(1f))
            }
        }

        PanelContent.Lost -> {
            RoomPanel {
                PanelMessage(
                    title = stringResource(Res.string.device_sign_in_tv_lost_panel),
                    text = stringResource(Res.string.device_sign_in_tv_lost_text),
                    icon = ListenUpIcons.WifiOff,
                )
            }
        }

        PanelContent.ToldToWait -> {
            RoomPanel {
                PanelMessage(
                    title = stringResource(Res.string.device_sign_in_tv_wait_panel),
                    text = stringResource(Res.string.device_sign_in_tv_wait_text),
                    icon = ListenUpIcons.HourglassEmpty,
                )
            }
        }

        PanelContent.UsedUp -> {
            RoomPanel {
                PanelMessage(stringResource(Res.string.device_sign_in_tv_used_up), icon = ListenUpIcons.Block)
            }
        }
    }
}

private val CodeSpacing = 0.06.em

@Composable
internal fun CodeLetters(
    code: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            text = code,
            color = CodeInk,
            style = roomText(size = 36.sp, line = 44.sp, weight = FontWeight.Bold),
            letterSpacing = CodeSpacing,
            maxLines = 1,
        )
    }
}

/** Everything but the panel, as it was when somebody approved. */
@Composable
private fun LeavingWords(
    state: DeviceCodeUiState,
    serverName: String?,
    isAdding: Boolean,
) {
    RoomColumns(
        words = { WaitingWords(state, serverName, isAdding) },
        buttons = { RemoteButton(stringResource(Res.string.device_sign_in_tv_password), onClick = {}) },
        panel = { Spacer(Modifier.size(PanelWidth, PanelHeight)) },
    )
}

@Composable
private fun BiggerCode(
    code: DeviceCodeUiState.Showing,
    serverName: String?,
    onPlaced: (Rect) -> Unit,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val spoken = spokenCode(code.code, CodeNews.FIRST)
    Row(
        modifier = Modifier.fillMaxSize().padding(RoomEdges),
        horizontalArrangement = Arrangement.spacedBy(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            RoomServer(serverName)
            Text(
                text = code.code.replace("-", "-\n"),
                style = roomText(size = 62.sp, line = 74.sp, weight = FontWeight.ExtraBold),
                letterSpacing = CodeSpacing,
                modifier = Modifier.padding(top = 16.dp).clearAndSetSemantics {},
            )
            RoomLead(stringResource(Res.string.device_sign_in_tv_bigger_back))
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .onGloballyPositioned { onPlaced(it.boundsInRoot()) }
                    .focusRing(isFocused = true, PanelCorner)
                    .focusRequester(focus)
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose)
                    .clearAndSetSemantics {
                        contentDescription = spoken
                        liveRegion = LiveRegionMode.Polite
                        onClick {
                            onClose()
                            true
                        }
                    }.background(Color.White, RoundedCornerShape(PanelCorner))
                    .size(BigPanel),
        ) {
            QrImage(code.link, Modifier.size(BigCodeSize))
        }
    }
}

/** What to say of a code beyond its letters. */
private enum class CodeNews { FIRST, REPLACED, BACK }

/** Tells a code that replaces another from one that was only out of reach. */
private class CodeHistory {
    private var last: String? = null
    private var wasLost = false

    fun next(
        code: String?,
        isLost: Boolean,
    ): CodeNews {
        val news =
            when {
                last == null -> CodeNews.FIRST
                code == last && wasLost -> CodeNews.BACK
                code == last -> CodeNews.FIRST
                else -> CodeNews.REPLACED
            }
        if (code != null) last = code
        wasLost = isLost
        return news
    }
}

/** [code] letter by letter, with its [news]. */
@Composable
private fun spokenCode(
    code: String,
    news: CodeNews,
): String {
    val letters = remember(code) { code.split('-').joinToString(". ") { half -> half.toList().joinToString(", ") } }
    val read = stringResource(Res.string.device_sign_in_tv_code_spoken, letters)
    return when (news) {
        CodeNews.FIRST -> read
        CodeNews.REPLACED -> stringResource(Res.string.device_sign_in_tv_new_code_spoken, letters)
        CodeNews.BACK -> "${stringResource(Res.string.device_sign_in_tv_code_back)} $read"
    }
}
