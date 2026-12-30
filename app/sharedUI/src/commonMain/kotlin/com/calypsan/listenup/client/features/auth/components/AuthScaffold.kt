package com.calypsan.listenup.client.features.auth.components

import com.calypsan.listenup.client.features.tv.ClearOfEdges
import com.calypsan.listenup.client.design.LocalDeviceContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.TwoPaneMinWidth
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.auth_hero_tagline
import listenup.composeapp.generated.resources.brand_mark
import listenup.composeapp.generated.resources.common_back
import listenup.composeapp.generated.resources.common_listenup
import com.calypsan.listenup.client.design.theme.ContentShapes
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.theme.HeroInk
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.features.devicesignin.TouchTargetsOnlyForTouch
import com.calypsan.listenup.client.features.devicesignin.remoteFocusRing

/** A tertiary-container pill shown in the hero (e.g. "Server administrator"). */
data class AuthBadge(
    val icon: ImageVector,
    val label: String,
)

/** The form column never grows wider than this — keeps text line-length comfortable on big windows. */
private val FormMaxWidth = 460.dp

/** The headline's 44 over 36, relative so that it follows the size when that shrinks. */
private val HeadlineLineHeight = (44f / 36f).em

private val Slogan =
    AnnotatedString(
        "Stream or download from your own ListenUp server — pick up on any device, right where you left off.",
    )

/**
 * Adaptive **and** responsive shell for every auth screen.
 *
 * The layout is chosen from the *actual available width* (via [BoxWithConstraints]), not just the
 * global window size class — so it behaves on resizable desktop windows, Android desktop mode,
 * foldables, and embedded panes:
 * - **< [TwoPaneMinWidth]** → a color-blocked [primaryContainer] hero (brand mark, display title,
 *   subtitle, optional badge, optional back) with the form scrolling beneath it. The form is
 *   centered and width-capped so a wide single-column window never stretches it edge-to-edge.
 * - **≥ [TwoPaneMinWidth]** → a split layout: a constrained brand panel on the left and the centered,
 *   width-capped form on the right. Both panes flex with the window.
 *
 * Screens supply only their [content] (fields + actions); the chrome is identical everywhere, except that a screen may
 * say something of its own under the brand mark of the split layout, in [panel].
 *
 * Where a remote moves the focus, the page is moved with it, and the focus starts on the first field or button of
 * [content] unless the screen sees to that itself, with [startsInFocus] off.
 */
@Composable
fun AuthScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badge: AuthBadge? = null,
    onBack: (() -> Unit)? = null,
    startsInFocus: Boolean = true,
    panel: @Composable ColumnScope.() -> Unit = { AuthPitch(Slogan) },
    content: @Composable ColumnScope.() -> Unit,
) {
    KeepRemoteFocusInView {
        Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            BoxWithConstraints {
                if (maxWidth >= TwoPaneMinWidth) {
                    AuthSplitLayout(
                        availableWidth = maxWidth,
                        title = title,
                        subtitle = subtitle,
                        badge = badge,
                        onBack = onBack,
                        startsInFocus = startsInFocus,
                        panel = panel,
                        content = content,
                    )
                } else {
                    AuthHeroLayout(
                        title = title,
                        subtitle = subtitle,
                        badge = badge,
                        onBack = onBack,
                        content = content,
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthHeroLayout(
    title: String,
    subtitle: String?,
    badge: AuthBadge?,
    onBack: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(ContentShapes.hero)
                    .background(MaterialTheme.colorScheme.primaryContainer),
        ) {
            HeroBlobs()
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        ).padding(start = 26.dp, end = 26.dp, top = 16.dp, bottom = 36.dp),
            ) {
                BrandRow(onBack = onBack, onColor = true)
                Spacer(Modifier.height(30.dp))
                AuthTitleBlock(title = title, subtitle = subtitle, badge = badge, onColor = true)
            }
        }
        // Form — centered + capped so wide single-column windows stay readable. It ends the scroll, so it
        // carries the bottom bar's inset: on the header, that inset left the last button under the nav bar.
        Column(
            modifier =
                Modifier
                    .widthIn(max = FormMaxWidth)
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.systemBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    ).padding(horizontal = 26.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            content = content,
        )
    }
}

@Composable
private fun AuthSplitLayout(
    availableWidth: Dp,
    title: String,
    subtitle: String?,
    badge: AuthBadge?,
    onBack: (() -> Unit)?,
    startsInFocus: Boolean,
    panel: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(modifier = Modifier.fillMaxSize()) {
        AuthBrandPanel(availableWidth) {
            Column(
                modifier = Modifier.fillMaxSize().systemBarsPadding().padding(56.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                BrandMark(onColor = true)
                panel()
            }
        }
        Box(
            modifier = Modifier.fillMaxHeight().weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier =
                    Modifier
                        .systemBarsPadding()
                        .imePadding()
                        .padding(horizontal = 48.dp)
                        .widthIn(max = FormMaxWidth)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        // Inside the scroll, which would otherwise cut the ring of whatever has focus at either end.
                        .padding(vertical = 48.dp),
            ) {
                if (onBack != null) {
                    BackButton(onBack)
                    Spacer(Modifier.height(20.dp))
                }
                AuthTitleBlock(title = title, subtitle = subtitle, badge = badge, onColor = false)
                Spacer(Modifier.height(28.dp))
                TouchTargetsOnlyForTouch {
                    Column(
                        modifier = if (startsInFocus) Modifier.remoteStartsHere() else Modifier,
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                        content = content,
                    )
                }
            }
        }
    }
}

/** How near an edge a remote's focus may come before the page moves: enough to bring the title back. */
private val RemoteScrollMargin = 160.dp

/** Moves [form] under a remote's focus, so that nothing it stands on is cut off. A finger scrolls for itself. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeepRemoteFocusInView(form: @Composable () -> Unit) {
    if (!LocalDeviceContext.current.isLeanback) {
        form()
        return
    }
    val margin = with(LocalDensity.current) { RemoteScrollMargin.toPx() }
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(margin) { ClearOfEdges(margin) }, content = form)
}

/** Puts a remote on the first field or button of this form when it opens. Without a focus a remote is stranded. */
@Composable
private fun Modifier.remoteStartsHere(): Modifier {
    if (!LocalDeviceContext.current.isLeanback) return this
    val form = remember { FocusRequester() }
    LaunchedEffect(Unit) { form.requestFocus() }
    return focusRequester(form).focusGroup()
}

/** The app in a sentence, and under it a quieter [detail]. The headline shrinks before anything is cut off. */
@Composable
internal fun ColumnScope.AuthPitch(
    detail: AnnotatedString,
    color: Color = HeroInk.muted(),
) {
    val headline = MaterialTheme.typography.displaySmall
    Spacer(Modifier.height(32.dp))
    Text(
        text = stringResource(Res.string.auth_hero_tagline),
        style = headline.copy(lineHeight = HeadlineLineHeight),
        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = headline.fontSize),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.weight(1f, fill = false).semantics { heading() },
    )
    Spacer(Modifier.height(16.dp))
    Text(
        text = detail,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = Modifier.widthIn(max = 360.dp),
    )
}

/** The coloured panel at the start of a wide window: ~42% of it, clamped so it neither crushes the rest nor sprawls. */
@Composable
internal fun AuthBrandPanel(
    availableWidth: Dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxHeight()
                .width((availableWidth * 0.42f).coerceIn(280.dp, 560.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
    ) {
        HeroBlobs()
        content()
    }
}

@Composable
private fun AuthTitleBlock(
    title: String,
    subtitle: String?,
    badge: AuthBadge?,
    onColor: Boolean,
) {
    val ink = if (onColor) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val muted =
        if (onColor) {
            HeroInk.muted()
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (badge != null) {
            AssistChip(
                onClick = {},
                enabled = false,
                label = { Text(badge.label) },
                leadingIcon = { Icon(badge.icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                colors =
                    AssistChipDefaults.assistChipColors(
                        disabledContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        disabledLabelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        disabledLeadingIconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                border = null,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall,
            color = ink,
            modifier = Modifier.semantics { heading() },
        )
        if (subtitle != null) {
            Text(text = subtitle, style = MaterialTheme.typography.bodyLarge, color = muted)
        }
    }
}

@Composable
private fun BrandRow(
    onBack: (() -> Unit)?,
    onColor: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (onBack != null) BackButton(onBack)
        BrandMark(onColor = onColor)
    }
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    TouchTargetsOnlyForTouch {
        FilledIconButton(
            onClick = onBack,
            modifier = Modifier.remoteFocusRing(corner = 20.dp),
            colors =
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
        ) {
            Icon(ListenUpIcons.ArrowBack, contentDescription = stringResource(Res.string.common_back))
        }
    }
}

/**
 * The ListenUp brand lockup — a coral rounded-square with a headphones glyph, plus the wordmark.
 * [onColor] picks the on-primary-container ink for use over the hero panel.
 */
@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    onColor: Boolean = false,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(52.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.brand_mark),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(40.dp),
            )
        }
        Text(
            text = stringResource(Res.string.common_listenup),
            style = MaterialTheme.typography.headlineSmall,
            color = if (onColor) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Decorative soft shapes echoing the design's blob hero. Purely cosmetic. */
@Composable
private fun HeroBlobs() {
    Box(modifier = Modifier.fillMaxSize().clip(ContentShapes.hero)) {
        Box(
            modifier =
                Modifier
                    .size(230.dp)
                    .offset(x = 300.dp, y = (-60).dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
        )
        Box(
            modifier =
                Modifier
                    .size(170.dp)
                    .offset(x = (-50).dp, y = 120.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.40f)),
        )
    }
}

/**
 * A muted helper card (icon + body) used under fields — e.g. the tip on the connect screen about
 * which address to type. An optional [action] sits under the text, for a tip that
 * comes with the one thing the user can do about it.
 */
@Composable
fun AuthHelperCard(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(modifier = Modifier.padding(Spacing.lg), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(22.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                action?.invoke()
            }
        }
    }
}
