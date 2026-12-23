package com.calypsan.listenup.client.widget

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.presentation.nowlistening.NowListening

/** The five arrangements the widget steps through as it is stretched. */
internal enum class WidgetShape {
    /** 2×1: cover and button. */
    COVER_AND_BUTTON,

    /** 4×1: one row with title, time left and bar. */
    ROW,

    /** 2×2: cover and button over the title. */
    SQUARE,

    /** 4×2, the default: author and chapter too. */
    WIDE,

    /** 4×3 and up: [WIDE]'s facts over the up-next rows. */
    TALL,
}

/**
 * How the widget fills the space a launcher gave it. Chosen from the space in dp and never the cell count, which
 * launchers size differently.
 */
internal data class WidgetLayout(
    val shape: WidgetShape,
    val margin: Dp,
    val verticalMargin: Dp,
    /** The cover's side, or null where large text takes its place. */
    val cover: Dp?,
    /** Whether the cover takes its row's whole height, and so shrinks with a widget shorter than the launcher said. */
    val coverFitsHeight: Boolean,
    val button: Dp,
    /** The progress bar's length, or null where there is no room for it. */
    val bar: Dp?,
    val titleLines: Int,
    val timeLines: Int,
    /** The gap between title, author and chapter. */
    val factGap: Dp,
    val showsAuthor: Boolean,
    val showsChapter: Boolean,
    val rows: Int,
    val rowHeight: Dp,
    /** Text is large enough that rows drop their covers and glyphs. */
    val isLargeText: Boolean,
)

private val WIDE_FROM = 250.dp
private val TWO_ROWS_FROM = 170.dp
private val TALL_FROM = 300.dp
private val NARROW_PAIR = 150.dp
private val NARROW_ROW = 300.dp

private val BUTTON = 56.dp

/** Material's smallest touch target, which every button and row keeps. */
private val SMALL_BUTTON = 48.dp

/** The widest gap between the parts either side of a bar. */
internal val WIDE_GAP = 16.dp
internal val ROW_GAP = 14.dp
internal val NARROW_ROW_GAP = 12.dp

/** The seam between two up-next rows. */
internal val ROW_SEAM = 2.dp

/** Text at this scale still fits the ordinary layouts; above it, parts leave to make room. */
private const val LARGEST_ORDINARY_TEXT = 1.3f

/** One line of a title and of small text at scale 1, as a TextView measures them. */
private val TITLE_LINE = 21.dp
private val AUTHOR_LINE = 19.dp
private val SMALL_LINE = 16.dp

/** One line of the 2×1's empty-state title at scale 1. */
private val INVITE_LINE = 18.dp
internal val LINE_GAP = 7.dp

/**
 * How much shorter than the launcher said a widget of two rows or more may be. The Pixel launcher drew a new one some
 * 10dp shorter, which cut the foot off its button: what a layout can't give up has to fit without this much.
 */
private val OVERSTATED = 10.dp

/** Lays the widget out in [size] with text at [fontScale]; one with nothing up next has no use for [WidgetShape.TALL]. */
internal fun widgetLayout(
    size: DpSize,
    fontScale: Float,
    hasUpNext: Boolean = true,
): WidgetLayout {
    val isWide = size.width >= WIDE_FROM
    return when {
        size.height < TWO_ROWS_FROM -> if (isWide) row(size, fontScale) else coverAndButton(size, fontScale)
        !isWide -> square(size, fontScale)
        size.height < TALL_FROM || !hasUpNext -> wide(size, fontScale)
        else -> tall(size, fontScale)
    }
}

private fun coverAndButton(
    size: DpSize,
    fontScale: Float,
): WidgetLayout {
    val isNarrow = size.width < NARROW_PAIR
    val margin = margin(isNarrow)
    val button = if (isNarrow) SMALL_BUTTON else BUTTON
    val room = minOf(size.height - verticalMargin(size, margin) * 2, size.width - margin * 2 - button - LINE_GAP)
    return bare(size = size, shape = WidgetShape.COVER_AND_BUTTON, margin = margin, button = button).copy(
        titleLines = if (size.height - verticalMargin(size, margin) * 2 >= INVITE_LINE * 2 * fontScale) 2 else 1,
        isLargeText = fontScale > LARGEST_ORDINARY_TEXT,
        cover = (if (isNarrow) 50.dp else 72.dp).coerceAtMost(room),
    )
}

private fun row(
    size: DpSize,
    fontScale: Float,
): WidgetLayout {
    val isNarrow = size.width < NARROW_ROW
    val isLarge = fontScale > LARGEST_ORDINARY_TEXT
    val margin = margin(isNarrow)
    val room = size.height - verticalMargin(size, margin) * 2
    val gap = if (isNarrow) NARROW_ROW_GAP else ROW_GAP
    val button = if (isNarrow) SMALL_BUTTON else BUTTON
    val cover = (if (isNarrow) 60.dp else 75.dp).coerceAtMost(room)
    val hasBar = !isLarge && room >= (TITLE_LINE + SMALL_LINE) * fontScale + LINE_GAP * 2 + BAR_HEIGHT
    return bare(size = size, shape = WidgetShape.ROW, margin = margin, button = button).copy(
        cover = cover.takeUnless { isLarge },
        bar = (size.width - margin * 2 - cover - gap * 2 - button).takeIf { hasBar },
        isLargeText = isLarge,
    )
}

private fun square(
    size: DpSize,
    fontScale: Float,
): WidgetLayout {
    val isNarrow = size.width < NARROW_PAIR
    val isLarge = fontScale > LARGEST_ORDINARY_TEXT
    val margin = margin(isNarrow)
    val cover =
        when {
            isNarrow -> 54.dp
            isLarge -> 64.dp
            else -> 72.dp
        }
    val timeWraps = isNarrow && isLarge
    val barRoom = if (isLarge) 0.dp else BAR_HEIGHT + LINE_GAP * 2
    val textRoom = size.height - verticalMargin(size, margin) * 2 - cover - barRoom - OVERSTATED
    return bare(
        size = size,
        shape = WidgetShape.SQUARE,
        margin = margin,
        button = if (isNarrow) SMALL_BUTTON else BUTTON,
    ).copy(
        cover = cover,
        bar = (size.width - margin * 2).takeUnless { isLarge },
        // On a narrow grid large text breaks the time left over two lines, which matter more than the title's second.
        titleLines = if (!timeWraps && textRoom >= (TITLE_LINE * 2 + SMALL_LINE) * fontScale) 2 else 1,
        timeLines = if (timeWraps) 2 else 1,
        isLargeText = isLarge,
    )
}

private fun wide(
    size: DpSize,
    fontScale: Float,
): WidgetLayout {
    val isLarge = fontScale > LARGEST_ORDINARY_TEXT
    val margin = margin(isNarrow = false)
    val textRoom = size.height - verticalMargin(size, margin) * 2 - BUTTON - LINE_GAP
    val cover =
        when {
            isLarge -> 72.dp
            size.width < NARROW_ROW -> 96.dp
            else -> 120.dp
        }
    return bare(size = size, shape = WidgetShape.WIDE, margin = margin, button = BUTTON)
        .copy(
            cover = cover.coerceAtMost(textRoom),
            coverFitsHeight = textRoom < cover + OVERSTATED,
            bar = size.width - margin * 2 - WIDE_GAP - BUTTON,
            isLargeText = isLarge,
        ).withFactsIn(textRoom, fontScale)
}

private fun tall(
    size: DpSize,
    fontScale: Float,
): WidgetLayout {
    val isLarge = fontScale > LARGEST_ORDINARY_TEXT
    val margin = margin(isNarrow = false)
    val cover = 88.dp
    val header = if (isLarge) (TITLE_LINE + SMALL_LINE) * fontScale + LINE_GAP else cover
    val progress = if (isLarge) BAR_HEIGHT + LINE_GAP else BAR_HEIGHT + LINE_GAP + SMALL_LINE * fontScale
    val room = size.height - verticalMargin(size, margin) * 2 - header - progress - LINE_GAP * 2 - OVERSTATED
    val rowHeight = if (isLarge) TALL_TEXT_ROW * fontScale else ordinaryRow(room)
    val rows = ((room + ROW_SEAM) / (rowHeight + ROW_SEAM)).toInt().coerceIn(0, NowListening.MAX_UP_NEXT)
    val layout =
        bare(size = size, shape = WidgetShape.TALL, margin = margin, button = BUTTON).copy(
            cover = cover.takeUnless { isLarge },
            bar = size.width - margin * 2,
            rows = rows,
            rowHeight = rowHeight,
            factGap = 4.dp,
            isLargeText = isLarge,
        )
    return if (isLarge) layout else layout.withFactsIn(cover, fontScale)
}

/** An up-next row holding only text, at scale 1: two lines and their padding. */
private val TALL_TEXT_ROW = 42.dp

private val COMPACT_ROW = 48.dp
private val ROOMY_ROW = 64.dp

/** Rows grow only once all of them can. */
private fun ordinaryRow(room: Dp): Dp {
    val all = NowListening.MAX_UP_NEXT
    return if (room >= ROOMY_ROW * all + ROW_SEAM * (all - 1)) ROOMY_ROW else COMPACT_ROW
}

/** Two title lines, then the author, then the chapter, as far as [room] and the text size allow. */
private fun WidgetLayout.withFactsIn(
    room: Dp,
    fontScale: Float,
): WidgetLayout {
    val title = TITLE_LINE * 2 * fontScale
    val author = title + factGap + AUTHOR_LINE * fontScale
    val chapter = author + factGap + SMALL_LINE * fontScale
    return copy(
        titleLines = if (room >= title) 2 else 1,
        showsAuthor = !isLargeText && room >= author,
        showsChapter = !isLargeText && room >= chapter,
    )
}

private fun margin(isNarrow: Boolean): Dp = if (isNarrow) 12.dp else 16.dp

/** [margin], given up above and below before the button's touch target is. */
private fun verticalMargin(
    size: DpSize,
    margin: Dp,
): Dp = ((size.height - SMALL_BUTTON) / 2).coerceIn(0.dp, margin)

private fun bare(
    size: DpSize,
    shape: WidgetShape,
    margin: Dp,
    button: Dp,
) = WidgetLayout(
    shape = shape,
    margin = margin,
    verticalMargin = verticalMargin(size, margin),
    cover = null,
    coverFitsHeight = shape == WidgetShape.COVER_AND_BUTTON || shape == WidgetShape.ROW,
    button = button.coerceAtLeast(SMALL_BUTTON),
    bar = null,
    titleLines = 1,
    timeLines = 1,
    factGap = 6.dp,
    showsAuthor = false,
    showsChapter = false,
    rows = 0,
    rowHeight = COMPACT_ROW,
    isLargeText = false,
)

/** The progress bar's thickness. */
internal val BAR_HEIGHT = 6.dp
