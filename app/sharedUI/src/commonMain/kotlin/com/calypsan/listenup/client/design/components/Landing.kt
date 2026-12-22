package com.calypsan.listenup.client.design.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import com.calypsan.listenup.client.design.theme.LandingInk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * One request to take the listener to a place on a page: scroll there, light it up, and move a screen reader to it.
 */
interface Landing {
    /** The place, as the page's [SettingRow]s, [landingHalo]s and [landingSpot]s name theirs. */
    val anchor: Any

    /**
     * This request alone, so asking for the same place again lands again, while a page that is only rebuilt later, by
     * a rotation or on the way back to it, doesn't.
     */
    val visit: String
}

/**
 * A page a listener can be taken to a place on. Once the page [isLoaded] it brings [landing]'s anchor into its upper
 * third and lights it for a moment, once per visit. If the anchor isn't there by then, the page is all they get:
 * a row that turns up later must not pull the page from under their finger. Nor is a listener taken anywhere once they
 * have scrolled the page themselves. When the window changes while the place is still lit, as a turned
 * phone's does, the page lands on it once more: in its new shape the place may be somewhere else.
 *
 * @param landing Where to land, or null for an ordinary visit.
 * @param isLoaded Whether the page shows what it is going to show.
 * @param animateScroll Whether the page travels to the place, for one already on screen, or simply opens there. It
 *   never travels when the listener asked for less motion.
 */
@Composable
fun LandingHost(
    landing: Landing?,
    isLoaded: Boolean,
    animateScroll: Boolean = false,
    content: @Composable () -> Unit,
) {
    var settledVisit by rememberSaveable { mutableStateOf<String?>(null) }
    val state = remember(landing) { LandingState(landing?.takeIf { it.visit != settledVisit }?.anchor) }
    val loaded by rememberUpdatedState(isLoaded)
    val reduceMotion by rememberUpdatedState(LocalReduceMotion.current)
    val inputMode = LocalInputModeManager.current
    LaunchedEffect(state, LocalWindowInfo.current.containerSize) {
        if (state.target == null || settledVisit == landing?.visit) return@LaunchedEffect
        snapshotFlow { loaded || state.isScrolledByListener }.first { it }
        if (state.isScrolledByListener) return@LaunchedEffect
        val found =
            state.reachTarget(animateScroll && !reduceMotion, isTouched = inputMode.inputMode == InputMode.Touch)
        if (found) state.lightUp(reduceMotion)
        settledVisit = landing?.visit
    }
    // On its own: a finger that stops the scroll ends the landing above, and it must not be taken up again later.
    LaunchedEffect(state) {
        snapshotFlow { state.isScrolledByListener }.first { it }
        settledVisit = landing?.visit
    }
    CompositionLocalProvider(LocalLanding provides state, content = content)
}

/** The landing of the page this is on; null on a page nobody is taken to a place on. */
internal val LocalLanding = staticCompositionLocalOf<LandingState?> { null }

/** Where a page is landing, the anchors it has on screen, and how brightly the target is lit. */
@Stable
internal class LandingState(
    val target: Any?,
) {
    private val spots = mutableMapOf<Any, LandingSpotNode>()
    private val viewports = mutableSetOf<LandingViewportNode>()
    private var glow by mutableFloatStateOf(0f)

    val focus = FocusRequester()

    /** Whether the listener has moved the page on their own since they arrived. */
    var isScrolledByListener by mutableStateOf(false)
        private set

    /** Whether the listener got here by touch, where a control can't hold the focus and its row does so for it. */
    var isTouched by mutableStateOf(true)
        private set

    /** Hears the listener's own scrolling of a page this is on, and leaves it alone. A landing's scroll isn't heard. */
    val listenerScroll =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                // Moving the focus, as a landing does, asks for a scroll too: of nothing, when the place is in view.
                if (source == NestedScrollSource.UserInput && available.getDistance() > 0f) isScrolledByListener = true
                return Offset.Zero
            }
        }

    /** How brightly [anchor] is lit, from 0 to 1. */
    fun glowOn(anchor: Any?): Float = if (anchor != null && anchor == target) glow else 0f

    fun add(spot: LandingSpotNode) {
        spots[spot.anchor] = spot
    }

    fun remove(spot: LandingSpotNode) {
        if (spots[spot.anchor] === spot) spots -= spot.anchor
    }

    fun add(viewport: LandingViewportNode) {
        viewports += viewport
    }

    fun remove(viewport: LandingViewportNode) {
        viewports -= viewport
    }

    /** Scrolls to the target and moves the focus there. False when the page doesn't have it. */
    suspend fun reachTarget(
        animateScroll: Boolean,
        isTouched: Boolean,
    ): Boolean {
        // What has just loaded is composed and laid out in the next frame.
        repeat(LAYOUT_FRAMES) { withFrameNanos {} }
        val anchor = target ?: return false
        if (anchor !in spots) {
            // A lazy list composes only what shows, so it has to go to the item before the row in it exists.
            viewports.toList().forEach { it.showItemOf(anchor) }
            repeat(LAYOUT_FRAMES) { withFrameNanos {} }
        }
        val spot = spots[anchor] ?: return false
        spot.scrollIntoUpperThird(animateScroll)
        this.isTouched = isTouched
        focus.requestFocus()
        return true
    }

    /** Lights the target for about a second and a half. Without motion it is lit and then not, with no fade. */
    suspend fun lightUp(reduceMotion: Boolean) {
        try {
            if (reduceMotion) {
                glow = 1f
                delay(GLOW_MS)
            } else {
                animate(0f, 1f, animationSpec = tween(GLOW_IN_MS)) { value, _ -> glow = value }
                delay(GLOW_MS - GLOW_IN_MS - GLOW_OUT_MS)
                animate(1f, 0f, animationSpec = tween(GLOW_OUT_MS)) { value, _ -> glow = value }
            }
        } finally {
            glow = 0f
        }
    }

    private companion object {
        const val LAYOUT_FRAMES = 2
        const val GLOW_MS = 1_500L
        const val GLOW_IN_MS = 150
        const val GLOW_OUT_MS = 600
    }
}

/** The anchor of each row on a page that can be landed on, for a test to compare with what can be searched for. */
internal val LandingAnchorKey = SemanticsPropertyKey<Any>("LandingAnchor")

/** The [LandingAnchorKey] of a row nobody can be taken to. */
internal data object Unanchored

/** [resting], turning to the lit fill while [anchor] is where the listener has just landed. */
@Composable
internal fun landingFill(
    anchor: Any?,
    resting: Color,
): Color = resting.litTo(LandingInk.fill(), anchor)

/** The anchor of the row or segment this is in, which it is lit with. */
private val LocalLitAnchor = staticCompositionLocalOf<Any?> { null }

/** [resting] text, turning to the lit fill's text colour while the [LandingInkScope] it is in is lit. */
@Composable
internal fun landingInk(resting: Color): Color = resting.litTo(LandingInk.onFill(), LocalLitAnchor.current)

@Composable
private fun Color.litTo(
    lit: Color,
    anchor: Any?,
): Color {
    val glow = LocalLanding.current?.glowOn(anchor) ?: 0f
    return if (glow == 0f) this else lerp(this, lit, glow)
}

/**
 * The content of a row or segment with a [landingFill] for [anchor]: text without a colour of its own turns with the
 * fill, and [landingInk] says how the rest does.
 */
@Composable
internal fun LandingInkScope(
    anchor: Any?,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalLitAnchor provides anchor) {
        CompositionLocalProvider(
            LocalContentColor provides landingInk(LocalContentColor.current),
            content = content,
        )
    }
}

/**
 * Makes this the place [anchor] names. Only while it is the target does it take the focus and read as one: a row that
 * is no button of its own is otherwise several stops, and has nothing for a screen reader to rest on.
 *
 * It never presses anything: a focused control waits for the listener.
 *
 * @param label What a screen reader says here, for a place whose own words sit in controls inside it.
 * @param isControl Whether what follows this modifier is one control that can be used. With a keyboard, that control
 *   takes the focus itself, so Enter works on it at once.
 */
@Composable
internal fun Modifier.landingSpot(
    anchor: Any?,
    label: String? = null,
    isControl: Boolean = false,
): Modifier {
    val landing = LocalLanding.current ?: return this
    val marked = semantics { this[LandingAnchorKey] = anchor ?: Unanchored }
    if (anchor == null) return marked
    val spot = marked then LandingSpotElement(landing, anchor)
    if (landing.target != anchor) return spot
    var hasFocus by remember { mutableStateOf(false) }
    return spot
        .onFocusChanged { hasFocus = it.hasFocus }
        .focusRequester(landing.focus)
        .semantics(mergeDescendants = true) {
            label?.let { contentDescription = it }
            // The row and its control are one to a screen reader, whichever of the two holds the focus.
            if (isControl) focused = hasFocus
        }.focusProperties { canFocus = !isControl || landing.isTouched }
        .focusable()
}

/**
 * A [landingSpot] for a button, a tile or a field, which keeps its own fill: a ring of the lit colour appears around
 * it, following [shape].
 */
@Composable
internal fun Modifier.landingHalo(
    anchor: Any?,
    shape: Shape,
    label: String? = null,
    isControl: Boolean = false,
): Modifier {
    val landing = LocalLanding.current ?: return this
    val halo = LandingInk.halo()
    return landingSpot(anchor, label, isControl).drawWithCache {
        val reach = HaloWidth.toPx()
        val outline =
            shape.createOutline(Size(size.width + 2 * reach, size.height + 2 * reach), layoutDirection, this)
        onDrawBehind {
            val glow = landing.glowOn(anchor)
            if (glow > 0f) translate(-reach, -reach) { drawOutline(outline, halo.copy(alpha = halo.alpha * glow)) }
        }
    }
}

/** How far a [landingHalo] reaches past what it rings. */
private val HaloWidth = 10.dp

/** Marks what [scrollable] scrolls, so a landing inside it knows what to move. It goes before the scroll modifier. */
@Composable
internal fun Modifier.landingViewport(scrollable: ScrollableState): Modifier {
    val landing = LocalLanding.current ?: return this
    return nestedScroll(landing.listenerScroll) then LandingViewportElement(landing, scrollable, showItemOf = NoItems)
}

private val NoItems: suspend (Any) -> Unit = {}

/**
 * Marks a lazy list a landing can be inside. [itemOf] says which item holds an anchor, or null when none does: the
 * list composes only what shows, so it can't be asked where a row below the fold is.
 */
@Composable
internal fun Modifier.landingViewport(
    list: LazyListState,
    itemOf: (anchor: Any) -> Int?,
): Modifier {
    val landing = LocalLanding.current ?: return this
    val latestItemOf by rememberUpdatedState(itemOf)
    val showItemOf: suspend (Any) -> Unit =
        remember(list) { { anchor -> latestItemOf(anchor)?.let { list.scrollToItem(it) } } }
    return nestedScroll(landing.listenerScroll) then LandingViewportElement(landing, list, showItemOf)
}

private data class LandingSpotElement(
    val landing: LandingState,
    val anchor: Any,
) : ModifierNodeElement<LandingSpotNode>() {
    override fun create() = LandingSpotNode(landing, anchor)

    override fun update(node: LandingSpotNode) = node.moveTo(landing, anchor)

    override fun InspectorInfo.inspectableProperties() {
        name = "landingSpot"
        properties["anchor"] = anchor
    }
}

internal class LandingSpotNode(
    private var landing: LandingState,
    anchor: Any,
) : Modifier.Node() {
    var anchor = anchor
        private set

    override fun onAttach() = landing.add(this)

    override fun onDetach() = landing.remove(this)

    fun moveTo(
        landing: LandingState,
        anchor: Any,
    ) {
        this.landing.remove(this)
        this.landing = landing
        this.anchor = anchor
        landing.add(this)
    }

    /** Rests the top of this a quarter of the way down what scrolls it, or as near as the ends allow. */
    suspend fun scrollIntoUpperThird(animate: Boolean) {
        // Nothing scrolls this: it is always in view.
        val viewport = findNearestAncestor(ViewportKey) as? LandingViewportNode ?: return
        val here = requireLayoutCoordinates()
        val window = viewport.requireLayoutCoordinates()
        val top = window.localPositionOf(here, Offset.Zero).y
        val room = (window.size.height - here.size.height).coerceAtLeast(0)
        val distance = top - minOf(window.size.height * RESTING_PLACE, room.toFloat())
        if (animate) viewport.scrollable.animateScrollBy(distance) else viewport.scrollable.scrollBy(distance)
    }

    private companion object {
        const val RESTING_PLACE = 0.25f
    }
}

private data class LandingViewportElement(
    val landing: LandingState,
    val scrollable: ScrollableState,
    val showItemOf: suspend (anchor: Any) -> Unit,
) : ModifierNodeElement<LandingViewportNode>() {
    override fun create() = LandingViewportNode(landing, scrollable, showItemOf)

    override fun update(node: LandingViewportNode) = node.moveTo(landing, scrollable, showItemOf)

    override fun InspectorInfo.inspectableProperties() {
        name = "landingViewport"
    }
}

/** What a row looks for among its ancestors to find the list or column it scrolls in. */
private object ViewportKey

internal class LandingViewportNode(
    private var landing: LandingState,
    scrollable: ScrollableState,
    showItemOf: suspend (anchor: Any) -> Unit,
) : Modifier.Node(),
    TraversableNode {
    override val traverseKey: Any = ViewportKey

    var scrollable = scrollable
        private set

    var showItemOf = showItemOf
        private set

    override fun onAttach() = landing.add(this)

    override fun onDetach() = landing.remove(this)

    fun moveTo(
        landing: LandingState,
        scrollable: ScrollableState,
        showItemOf: suspend (anchor: Any) -> Unit,
    ) {
        this.landing.remove(this)
        this.landing = landing
        this.scrollable = scrollable
        this.showItemOf = showItemOf
        landing.add(this)
    }
}
