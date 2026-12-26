package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.design.components.stableColorForUserId
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import com.calypsan.listenup.client.design.qr.QrCode
import com.calypsan.listenup.client.design.qr.forEachDark
import com.calypsan.listenup.client.design.qr.wholeModule
import com.calypsan.listenup.client.presentation.auth.DeviceCodeUiState
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.device_sign_in_tv_welcome
import listenup.composeapp.generated.resources.device_sign_in_tv_welcome_spoken
import listenup.composeapp.generated.resources.profiles_opening
import listenup.composeapp.generated.resources.profiles_opening_unnamed
import org.jetbrains.compose.resources.stringResource

private const val GATHER_MS = 350
private const val TRAVEL_AFTER_MS = 150L
private const val COLOUR_MS = 300
private const val FACE_AFTER_MS = 400L
private const val FADE_MS = 200

/** From the approval until the library may open, so that there is time to read who was signed in. */
private const val WELCOME_MS = 2_000L

/** Where a face stands on these screens, as a share of the height: a little above the middle, its words below it. */
private const val FACE_AT = 0.426f
private val FaceSize = AvatarSize.Hero.dp

/** How far each part of the moment has come, from 0 to 1. */
@Stable
private class Moment {
    val gather = Animatable(0f)
    val travel = Animatable(0f)
    val colour = Animatable(0f)
    val face = Animatable(0f)

    suspend fun play(): Unit =
        coroutineScope {
            launch { gather.animateTo(1f, tween(GATHER_MS)) }
            launch {
                delay(TRAVEL_AFTER_MS)
                travel.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
            }
            launch {
                delay(TRAVEL_AFTER_MS)
                colour.animateTo(1f, tween(COLOUR_MS))
            }
            launch {
                delay(FACE_AFTER_MS)
                face.animateTo(1f, tween(FADE_MS))
            }
        }

    /** Nothing travels, grows or bounces: the old screen goes and the new one comes, each in its place. */
    suspend fun fade(): Unit =
        coroutineScope {
            launch { gather.animateTo(1f, tween(FADE_MS)) }
            launch { face.animateTo(1f, tween(FADE_MS)) }
        }
}

/**
 * The code somebody just scanned turns into them: its squares gather, and its panel rounds off, takes their colour and
 * settles as their face.
 *
 * @param link What the code held; null when it wasn't on screen, and then only the face comes.
 * @param from Where its panel was.
 * @param letters What was written under the code, if anything was; it goes before the panel sets off.
 * @param leaving What else was on screen, in its place; it fades.
 */
@Composable
internal fun WelcomeMoment(
    person: DeviceCodeUiState.SignedIn,
    link: String?,
    from: Rect,
    letters: String?,
    onWelcomed: () -> Unit,
    leaving: @Composable () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val isStill = reduceMotion || link == null || from.isEmpty
    val moment = remember(person.userId) { Moment() }
    val currentOnWelcomed by rememberUpdatedState(onWelcomed)
    LaunchedEffect(moment) {
        launch { if (isStill) moment.fade() else moment.play() }
        delay(WELCOME_MS)
        currentOnWelcomed()
    }
    val code = remember(link) { link?.let(QrCode::of) }
    val colour = stableColorForUserId(person.userId)

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .graphicsLayer { alpha = 1f - moment.gather.value }
                .focusProperties { canFocus = false }
                .clearAndSetSemantics {},
        ) { leaving() }
        if (code != null && !from.isEmpty) {
            Canvas(Modifier.fillMaxSize()) {
                if (isStill) {
                    drawPanel(
                        panel = from,
                        corner = PanelCorner.toPx(),
                        colour = Color.White,
                        alpha = 1f - moment.gather.value,
                    )
                    drawSquares(code = code, panel = from, gathered = 0f, alpha = 1f - moment.gather.value)
                } else {
                    drawTravellingPanel(moment = moment, code = code, from = from, colour = colour)
                }
            }
        }
        if (letters != null) {
            CodeLetters(
                code = letters,
                modifier =
                    Modifier
                        .offset { IntOffset(from.left.roundToInt(), from.top.roundToInt()) }
                        .size(PanelWidth, PanelHeight)
                        .padding(top = CodeTop + CodeSize)
                        .graphicsLayer { alpha = 1f - 2 * moment.gather.value }
                        .clearAndSetSemantics {},
            )
        }
        FaceAndWords(
            face = ProfileFace(id = "", name = person.name, userId = person.userId),
            title = stringResource(Res.string.device_sign_in_tv_welcome, person.firstName),
            spoken = stringResource(Res.string.device_sign_in_tv_welcome_spoken, person.firstName),
            alpha = { moment.face.value },
        )
    }
}

private fun DrawScope.drawTravellingPanel(
    moment: Moment,
    code: QrCode,
    from: Rect,
    colour: Color,
) {
    val travelled = moment.travel.value
    val radius = FaceSize.toPx() / 2
    val to = Rect(Offset(size.width / 2, size.height * FACE_AT), radius)
    // It is square before it leaves, so that it can become round.
    val square = Rect(from.center, from.minDimension / 2)
    val start = lerp(from, square, moment.gather.value)
    val now = lerp(start, to, travelled)
    val corner = PanelCorner.toPx() + (now.minDimension / 2 - PanelCorner.toPx()) * moment.colour.value
    drawPanel(panel = now, corner = corner, colour = lerp(Color.White, colour, moment.colour.value), alpha = 1f)
    drawSquares(
        code = code,
        panel = now,
        gathered = moment.gather.value,
        alpha = 1f - travelled.coerceIn(0f, 1f),
    )
}

private fun DrawScope.drawPanel(
    panel: Rect,
    corner: Float,
    colour: Color,
    alpha: Float,
) = drawRoundRect(
    color = colour,
    topLeft = panel.topLeft,
    size = panel.size,
    cornerRadius = CornerRadius(corner),
    alpha = alpha,
)

/** How small the code gets while it gathers. */
private const val GATHERED_SCALE = 0.3f

/** The code's squares, which draw in to a disc in the middle of [panel] as [gathered] goes to 1. */
private fun DrawScope.drawSquares(
    code: QrCode,
    panel: Rect,
    gathered: Float,
    alpha: Float,
) {
    if (alpha <= 0f) return
    // As it stood in its panel, to the pixel; a panel that is square held nothing else.
    val isAlone = panel.height <= panel.width
    val box = panel.width * if (isAlone) BIG_CODE_SHARE else CODE_SHARE
    val full = wholeModule(box, code)
    val module = full * (1f - (1f - GATHERED_SCALE) * gathered)
    val resting = if (isAlone) panel.center else Offset(panel.center.x, panel.top + CodeTop.toPx() + box / 2)
    val centre = lerp(resting, panel.center, gathered)
    val middle = code.size / 2f
    // From the corners, about 0.71 of the size, to the edge of a disc.
    val reach = code.size * (0.72f - 0.24f * gathered)
    code.forEachDark { x, y ->
        val dx = x + 0.5f - middle
        val dy = y + 0.5f - middle
        if (hypot(dx, dy) > reach) return@forEachDark
        val corner = Offset(centre.x + (x - middle) * module, centre.y + (y - middle) * module)
        drawRect(color = Color.Black, topLeft = corner, size = Size(module, module), alpha = alpha)
    }
}

/** A library on its way: the same face in the same place, now with what is happening. */
@Composable
internal fun RoomOpening(
    face: ProfileFace,
    saysOpening: Boolean,
) {
    RoomTheme {
        val opening =
            if (face.firstName.isBlank()) {
                stringResource(Res.string.profiles_opening_unnamed)
            } else {
                stringResource(Res.string.profiles_opening, face.firstName)
            }
        FaceAndWords(face = face, title = opening, spoken = opening, alpha = { 1f }, isLoading = saysOpening)
    }
}

@Composable
private fun FaceAndWords(
    face: ProfileFace,
    title: String,
    spoken: String,
    alpha: () -> Float,
    isLoading: Boolean = false,
) {
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }) {
        val faceTop: Dp = maxHeight * FACE_AT - FaceSize / 2
        NamedAvatar(
            userId = face.userId,
            name = face.name,
            size = AvatarSize.Hero,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = faceTop),
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = faceTop + FaceSize + 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = roomText(size = 38.sp, line = 46.sp, weight = FontWeight.Bold),
                textAlign = TextAlign.Center,
                modifier =
                    Modifier.clearAndSetSemantics {
                        contentDescription = spoken
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            if (isLoading) ListenUpLoadingIndicator(Modifier.padding(top = 12.dp))
        }
    }
}
