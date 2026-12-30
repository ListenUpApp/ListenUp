package com.calypsan.listenup.client.widget

import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.calypsan.listenup.client.composeapp.R
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.NowListeningBook
import java.util.Locale

/** What each tap does. */
internal interface WidgetActions {
    /** The app itself: sign-in, or wherever it was. */
    fun openApp(): Action

    /** The full player on [bookId], not started. */
    fun openPlayer(bookId: String): Action

    fun openLibrary(): Action

    /** Play [bookId] and open the player on it. */
    fun playAndOpen(bookId: String): Action

    /** Play [bookId] in place. */
    fun play(bookId: String): Action

    /** Pause in place. */
    fun pause(): Action
}

/**
 * The "Now listening" widget at whatever size it was given. A null [model] is the first moment, before anything is
 * known, drawn in wallpaper colours only if [loadingUsesWallpaper]; null [actions] is the picker's preview, which can't
 * be tapped.
 */
@Composable
internal fun WidgetContent(
    model: WidgetModel?,
    actions: WidgetActions?,
    loadingUsesWallpaper: Boolean = false,
) {
    val fontScale = LocalContext.current.resources.configuration.fontScale
    val listening = model?.content as? NowListening.Listening
    val hasUpNext = listening == null || listening.upNext.isNotEmpty()
    val layout = widgetLayout(LocalSize.current, fontScale, hasUpNext)
    val colors = widgetColors(model?.usesWallpaperColors ?: loadingUsesWallpaper)
    when (val content = model?.content) {
        null -> {
            Surface(colors = colors, layout = layout, onClick = actions?.openApp(), label = null) {
                Skeleton(layout, colors).Content()
            }
        }

        NowListening.SignedOut -> {
            Surface(colors = colors, layout = layout, onClick = actions?.openApp(), label = model.strings.signIn) {
                Invitation(layout, colors, Invite.signIn(model.strings))
            }
        }

        NowListening.NothingPlayed -> {
            Surface(colors = colors, layout = layout, onClick = actions?.openLibrary(), label = model.strings.startBook) {
                Invitation(layout, colors, Invite.startBook(model.strings))
            }
        }

        is NowListening.Listening -> {
            val scene = BookScene(shown = content, model = model, layout = layout, colors = colors, actions = actions)
            Surface(
                colors = colors,
                layout = layout,
                onClick = actions?.openPlayer(content.book.bookId),
                label = model.strings.summaryOf(content.book),
            ) {
                when (layout.shape) {
                    WidgetShape.COVER_AND_BUTTON -> scene.CoverAndButton()
                    WidgetShape.ROW -> scene.RowContent()
                    WidgetShape.SQUARE -> scene.SquareContent()
                    WidgetShape.WIDE -> scene.WideContent()
                    WidgetShape.TALL -> scene.TallContent()
                }
            }
        }
    }
}

/**
 * The widget while nobody's profile is open: no book and no cover, only [words] and the way into the app. The smallest
 * sizes have room for [shortWords] alone.
 */
@Composable
internal fun ChooseProfileContent(
    words: String,
    shortWords: String,
    actions: WidgetActions?,
) {
    val fontScale = LocalContext.current.resources.configuration.fontScale
    val layout = widgetLayout(LocalSize.current, fontScale, hasUpNext = false)
    val colors = widgetColors(usesWallpaperColors = false)
    Surface(colors = colors, layout = layout, onClick = actions?.openApp(), label = words) {
        Invitation(layout, colors, Invite.chooseProfile(words, shortWords))
    }
}

/** The widget's surface: one tap target, which TalkBack reads as [label]. */
@Composable
private fun Surface(
    colors: WidgetColors,
    layout: WidgetLayout,
    onClick: Action?,
    label: String?,
    content: @Composable () -> Unit,
) {
    val described = if (label == null) GlanceModifier else GlanceModifier.semantics { contentDescription = label }
    Box(
        modifier =
            GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .then(colors.surface)
                .then(described)
                .onTap(onClick)
                .padding(horizontal = layout.margin, vertical = layout.verticalMargin),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** One book drawn in one layout. */
private class BookScene(
    private val shown: NowListening.Listening,
    private val model: WidgetModel,
    private val layout: WidgetLayout,
    private val colors: WidgetColors,
    private val actions: WidgetActions?,
) {
    private val book: NowListeningBook get() = shown.book

    @Composable
    fun CoverAndButton() {
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            layout.cover?.let { Cover(book, it, fitsHeight = layout.coverFitsHeight) }
            Spacer(GlanceModifier.defaultWeight())
            PlayButton()
        }
    }

    @Composable
    fun RowContent() {
        val gap = if (layout.button < 56.dp) NARROW_ROW_GAP else ROW_GAP
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            layout.cover?.let { side ->
                Cover(book, side, fitsHeight = layout.coverFitsHeight)
                Gap(gap)
            }
            Column(GlanceModifier.defaultWeight()) {
                Title()
                TimeLeft(top = 4.dp)
                layout.bar?.let { ProgressBar(it, top = 7.dp) }
            }
            Gap(gap)
            PlayButton()
        }
    }

    @Composable
    fun SquareContent() {
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth()) {
                layout.cover?.let { Cover(book, it, fitsHeight = layout.coverFitsHeight) }
                Spacer(GlanceModifier.defaultWeight())
                PlayButton()
            }
            Spacer(GlanceModifier.defaultWeight())
            Title()
            layout.bar?.let { ProgressBar(it, top = 7.dp) }
            TimeLeft(top = if (layout.bar == null) 0.dp else 7.dp)
        }
    }

    @Composable
    fun WideContent() {
        Column(GlanceModifier.fillMaxSize()) {
            // The top gives way, never the button, when the widget is shorter than the launcher said.
            Row(GlanceModifier.fillMaxWidth().defaultWeight().padding(bottom = LINE_GAP)) {
                layout.cover?.let { side ->
                    Cover(book, side, fitsHeight = layout.coverFitsHeight)
                    Gap(WIDE_GAP)
                }
                Facts(GlanceModifier.defaultWeight().padding(top = 2.dp))
            }
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    layout.bar?.let { ProgressBar(it, top = 0.dp) }
                    TimeLeft(top = 6.dp)
                }
                Gap(WIDE_GAP)
                PlayButton()
            }
        }
    }

    @Composable
    fun TallContent() {
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                layout.cover?.let { side ->
                    Cover(book, side, fitsHeight = layout.coverFitsHeight)
                    Gap(ROW_GAP)
                }
                if (layout.isLargeText) {
                    Column(GlanceModifier.defaultWeight()) {
                        Title()
                        TimeLeft(top = 0.dp)
                    }
                } else {
                    Facts(GlanceModifier.defaultWeight())
                }
                Gap(ROW_GAP)
                PlayButton()
            }
            if (layout.isLargeText) {
                layout.bar?.let { ProgressBar(it, top = 9.dp) }
                Spacer(GlanceModifier.defaultWeight())
            } else {
                Spacer(GlanceModifier.defaultWeight())
                layout.bar?.let { ProgressBar(it, top = 0.dp) }
                TimeLeft(top = 6.dp)
                Spacer(GlanceModifier.defaultWeight())
            }
            UpNext()
        }
    }

    /** Title, author or the book a part is from, and chapter, as far as the layout has room. */
    @Composable
    private fun Facts(modifier: GlanceModifier) {
        Column(modifier) {
            Title()
            val second = model.strings.secondLine(book)
            if (layout.showsAuthor && second != null) {
                Label(
                    text = second,
                    size = 14.sp,
                    color = colors.onSurfaceVariant,
                    modifier = GlanceModifier.padding(top = layout.factGap),
                )
            }
            val chapter = shown.chapter
            if (layout.showsChapter && chapter != null) {
                Label(
                    text = model.strings.chapter(chapter),
                    size = 12.sp,
                    color = colors.onSurfaceVariant,
                    modifier = GlanceModifier.padding(top = layout.factGap),
                    weight = FontWeight.Medium,
                )
            }
        }
    }

    @Composable
    private fun Title() {
        Label(
            text = book.shownTitle,
            size = 16.sp,
            color = colors.onSurface,
            weight = FontWeight.Medium,
            maxLines = layout.titleLines,
        )
    }

    @Composable
    private fun TimeLeft(top: Dp) {
        Label(
            text = book.timeLeft,
            size = 12.sp,
            color = colors.onSurfaceVariant,
            modifier = GlanceModifier.padding(top = top),
            maxLines = layout.timeLines,
        )
    }

    /** Says and does exactly what its glyph shows: never a toggle, which an old picture could turn the wrong way. */
    @Composable
    private fun PlayButton() {
        val strings = model.strings
        val label =
            (if (shown.isPlaying) strings.pauseBook else strings.playBook).format(Locale.getDefault(), book.shownTitle)
        Box(
            modifier =
                GlanceModifier
                    .size(layout.button)
                    .semantics { contentDescription = label }
                    .onTap(if (shown.isPlaying) actions?.pause() else actions?.play(book.bookId)),
            contentAlignment = Alignment.Center,
        ) {
            Shape(
                if (shown.isPlaying) R.drawable.widget_shape_playing else R.drawable.widget_shape_circle,
                colors.primary,
                GlanceModifier.size(layout.button),
            )
            Shape(
                if (shown.isPlaying) R.drawable.widget_ic_pause else R.drawable.widget_ic_play,
                colors.onPrimary,
                GlanceModifier.size(26.dp),
            )
        }
    }

    /** M3's flat linear indicator: active track, gap, inactive track, stop dot. Flat, as the wave means live. */
    @Composable
    private fun ProgressBar(
        length: Dp,
        top: Dp,
    ) {
        val active = (length * book.progress).coerceIn(BAR_HEIGHT, length)
        val rest = length - active - BAR_GAP
        Row(GlanceModifier.padding(top = top)) {
            Shape(R.drawable.widget_shape_pill, colors.primary, GlanceModifier.width(active).height(BAR_HEIGHT))
            if (rest > BAR_GAP) {
                // Its height too: without one, Android 11 makes a spacer as tall as a line of text.
                Spacer(GlanceModifier.width(BAR_GAP).height(BAR_HEIGHT))
                Box(GlanceModifier.width(rest).height(BAR_HEIGHT), contentAlignment = Alignment.CenterEnd) {
                    Shape(
                        R.drawable.widget_shape_pill,
                        colors.secondaryContainer,
                        GlanceModifier.width(rest).height(BAR_HEIGHT),
                    )
                    Shape(R.drawable.widget_shape_stop, colors.primary, GlanceModifier.width(5.dp).height(4.dp))
                }
            }
        }
    }

    @Composable
    private fun UpNext() {
        val books = shown.upNext.take(layout.rows)
        Column(GlanceModifier.fillMaxWidth()) {
            books.forEachIndexed { index, next ->
                if (index > 0) Spacer(GlanceModifier.height(ROW_SEAM))
                UpNextRow(next, rowShape(index, books.size))
            }
        }
    }

    @Composable
    private fun UpNextRow(
        next: NowListeningBook,
        @DrawableRes shape: Int,
    ) {
        val label = model.strings.playBook.format(Locale.getDefault(), next.shownTitle)
        Row(
            modifier =
                GlanceModifier
                    .fillMaxWidth()
                    .height(layout.rowHeight)
                    .background(ImageProvider(shape), colorFilter = ColorFilter.tint(colors.row))
                    .semantics { contentDescription = label }
                    .onTap(actions?.playAndOpen(next.bookId))
                    .padding(start = if (layout.isLargeText) 16.dp else 6.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!layout.isLargeText) {
                Cover(next, 36.dp, corner = 10.dp)
                Gap(12.dp)
            }
            Column(GlanceModifier.defaultWeight()) {
                Label(text = next.shownTitle, size = 14.sp, color = colors.onSurface, weight = FontWeight.Medium)
                Label(next.timeLeft, 12.sp, colors.onSurfaceVariant)
            }
            if (!layout.isLargeText) {
                Gap(8.dp)
                Shape(R.drawable.widget_ic_play, colors.onSurfaceVariant, GlanceModifier.size(20.dp))
            }
        }
    }

    /** [of]'s cover, [side] wide; one that [fitsHeight] is as tall as its row, the picture staying square. */
    @Composable
    private fun Cover(
        of: NowListeningBook,
        side: Dp,
        corner: Dp = COVER_CORNER,
        fitsHeight: Boolean = false,
    ) {
        val density = LocalContext.current.resources.displayMetrics.density
        val source = model.covers[of.bookId]
        val picture =
            remember(source, of.bookId, of.title, of.authorNames, side, density) {
                coverPicture(
                    book = of,
                    source = source,
                    sidePx = (side.value * density).toInt(),
                    radiusPx = corner.value * density,
                )
            }
        Image(
            provider = ImageProvider(picture),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = GlanceModifier.width(side).run { if (fitsHeight) fillMaxHeight() else height(side) },
        )
    }
}

private fun coverPicture(
    book: NowListeningBook,
    source: Bitmap?,
    sidePx: Int,
    radiusPx: Float,
): Bitmap =
    source?.let { squareCover(it, sidePx, radiusPx) }
        ?: generatedCover(
            bookId = book.bookId,
            title = book.title,
            author = book.authorNames,
            sidePx = sidePx,
            radiusPx = radiusPx,
        )

private val COVER_CORNER = 12.dp
private val BAR_GAP = 4.dp

/** How much of its tile the "start a book" glyph fills. */
private const val BOOK_IN_TILE = 0.45f

/** The wide invitation's picture beside a cover there: smaller, as two lines of words go under it. */
private const val INVITE_IN_COVER = 0.8f

/** How much shorter than the launcher said a widget of one row may be. */
private val ROW_OVERSTATED = 5.dp

/** The rows read as one rounded group: outer corners large, inner ones small. */
@DrawableRes
private fun rowShape(
    index: Int,
    count: Int,
): Int =
    when {
        count == 1 -> R.drawable.widget_shape_row_only
        index == 0 -> R.drawable.widget_shape_row_first
        index == count - 1 -> R.drawable.widget_shape_row_last
        else -> R.drawable.widget_shape_row_middle
    }

/** What an empty widget invites the listener to do. */
private data class Invite(
    val title: String,
    /** The title where there is room for two words. */
    val shortTitle: String,
    val hint: String?,
    /** Whether the 2×2 has room for the hint under the title. */
    val hintFitsSquare: Boolean,
    val picture: @Composable (side: Dp, colors: WidgetColors) -> Unit,
) {
    companion object {
        fun startBook(strings: WidgetStrings) =
            Invite(
                title = strings.startBook,
                shortTitle = strings.startBook,
                hint = strings.startBookHint,
                hintFitsSquare = true,
            ) { side, colors ->
                Box(GlanceModifier.size(side), contentAlignment = Alignment.Center) {
                    Shape(R.drawable.widget_shape_tile, colors.secondaryContainer, GlanceModifier.size(side))
                    Shape(
                        R.drawable.widget_ic_book,
                        colors.onSecondaryContainer,
                        GlanceModifier.size(side * BOOK_IN_TILE),
                    )
                }
            }

        fun chooseProfile(
            words: String,
            shortWords: String,
        ) = Invite(title = words, shortTitle = shortWords, hint = null, hintFitsSquare = false) { side, _ ->
            Image(ImageProvider(R.drawable.widget_app_mark), null, GlanceModifier.size(side))
        }

        fun signIn(strings: WidgetStrings) =
            Invite(
                title = strings.signIn,
                shortTitle = strings.signInShort,
                hint = strings.signInHint,
                hintFitsSquare = false,
            ) { side, _ ->
                Image(ImageProvider(R.drawable.widget_app_mark), null, GlanceModifier.size(side))
            }
    }
}

@Composable
private fun Invitation(
    layout: WidgetLayout,
    colors: WidgetColors,
    invite: Invite,
) {
    when (layout.shape) {
        WidgetShape.COVER_AND_BUTTON -> {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (!layout.isLargeText) {
                    invite.picture(minOf(56.dp, layout.cover ?: 56.dp), colors)
                    Gap(12.dp)
                }
                Label(
                    text = invite.shortTitle,
                    size = 14.sp,
                    color = colors.onSurface,
                    weight = FontWeight.Medium,
                    maxLines = layout.titleLines,
                )
            }
        }

        WidgetShape.ROW -> {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                layout.cover?.let { side ->
                    invite.picture(minOf(72.dp, side - ROW_OVERSTATED), colors)
                    Gap(WIDE_GAP)
                }
                Column { InviteText(invite = invite, colors = colors, layout = layout, hint = true) }
            }
        }

        WidgetShape.SQUARE -> {
            Column(GlanceModifier.fillMaxSize()) {
                invite.picture(layout.cover ?: 72.dp, colors)
                Spacer(GlanceModifier.defaultWeight())
                InviteText(invite = invite, colors = colors, layout = layout, hint = invite.hintFitsSquare)
            }
        }

        WidgetShape.WIDE, WidgetShape.TALL -> {
            Column(
                GlanceModifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val isTall = layout.shape == WidgetShape.TALL
                val side = if (isTall) 128.dp else (layout.cover ?: 120.dp) * INVITE_IN_COVER
                // Large text needs all of a 4×2; a taller widget keeps a small picture.
                if (isTall || !layout.isLargeText) {
                    invite.picture(if (layout.isLargeText) 56.dp else side, colors)
                    Spacer(GlanceModifier.height(18.dp))
                }
                Label(
                    text = invite.title,
                    size = 22.sp,
                    color = colors.onSurface,
                    weight = FontWeight.Medium,
                    align = TextAlign.Center,
                    maxLines = 2,
                )
                if (invite.hint != null) {
                    Label(
                        text = invite.hint,
                        size = 14.sp,
                        color = colors.onSurfaceVariant,
                        modifier = GlanceModifier.padding(top = 4.dp),
                        maxLines = 2,
                        align = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun InviteText(
    invite: Invite,
    colors: WidgetColors,
    layout: WidgetLayout,
    hint: Boolean,
) {
    // Where large text wraps even the time left, only the short title is sure to fit.
    val title = if (layout.timeLines > 1) invite.shortTitle else invite.title
    Label(text = title, size = 16.sp, color = colors.onSurface, weight = FontWeight.Medium, maxLines = 2)
    if (hint && invite.hint != null && !layout.isLargeText) {
        Label(
            text = invite.hint,
            size = 14.sp,
            color = colors.onSurfaceVariant,
            modifier = GlanceModifier.padding(top = 4.dp),
            maxLines = 2,
        )
    }
}

/** The first moment after the widget is placed: the shapes of what is coming, in place of a spinner. */
private class Skeleton(
    private val layout: WidgetLayout,
    private val colors: WidgetColors,
) {
    @Composable
    fun Content() {
        when (layout.shape) {
            WidgetShape.COVER_AND_BUTTON -> {
                Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Cover()
                    Spacer(GlanceModifier.defaultWeight())
                    Button()
                }
            }

            WidgetShape.ROW -> {
                Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Cover()
                    Gap(ROW_GAP)
                    Column(GlanceModifier.defaultWeight()) {
                        Line(width = 120.dp, height = 14.dp)
                        Line(width = 80.dp, height = 11.dp, top = 10.dp)
                        Bar(top = 10.dp)
                    }
                    Button()
                }
            }

            WidgetShape.SQUARE -> {
                Column(GlanceModifier.fillMaxSize()) {
                    Row(GlanceModifier.fillMaxWidth()) {
                        Cover()
                        Spacer(GlanceModifier.defaultWeight())
                        Button()
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Line(width = 104.dp, height = 15.dp)
                    Bar(top = 12.dp)
                    Line(width = 72.dp, height = 11.dp, top = 12.dp)
                }
            }

            WidgetShape.WIDE -> {
                Column(GlanceModifier.fillMaxSize()) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        Cover()
                        Gap(WIDE_GAP)
                        Column(GlanceModifier.padding(top = 6.dp)) {
                            Line(width = 130.dp, height = 15.dp)
                            Line(width = 96.dp, height = 12.dp, top = 10.dp)
                            Line(width = 84.dp, height = 12.dp, top = 10.dp)
                        }
                    }
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Bar(top = 0.dp)
                        Spacer(GlanceModifier.defaultWeight())
                        Button()
                    }
                }
            }

            WidgetShape.TALL -> {
                Column(GlanceModifier.fillMaxSize()) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Cover()
                        Gap(ROW_GAP)
                        Column(GlanceModifier.defaultWeight()) {
                            Line(width = 130.dp, height = 15.dp)
                            Line(width = 90.dp, height = 12.dp, top = 10.dp)
                        }
                        Button()
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Bar(top = 0.dp)
                    Spacer(GlanceModifier.defaultWeight())
                    repeat(layout.rows) { index ->
                        if (index > 0) Spacer(GlanceModifier.height(ROW_SEAM))
                        Shape(
                            rowShape(index, layout.rows),
                            colors.row,
                            GlanceModifier.fillMaxWidth().height(layout.rowHeight),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun Cover() {
        val side = (layout.cover ?: layout.button) - if (layout.coverFitsHeight) ROW_OVERSTATED else 0.dp
        Shape(R.drawable.widget_shape_tile, colors.row, GlanceModifier.size(side))
    }

    @Composable
    private fun Button() {
        Shape(R.drawable.widget_shape_circle, colors.row, GlanceModifier.size(layout.button))
    }

    /** A line of text to come: no longer than the bar under it, which knows the width there is. */
    @Composable
    private fun Line(
        width: Dp,
        height: Dp,
        top: Dp = 0.dp,
    ) {
        val fitting = if (layout.shape == WidgetShape.ROW) minOf(width, layout.bar ?: width) else width
        Box(GlanceModifier.padding(top = top)) {
            Shape(R.drawable.widget_shape_line, colors.row, GlanceModifier.width(fitting).height(height))
        }
    }

    @Composable
    private fun Bar(top: Dp) {
        val length = layout.bar ?: return
        Box(GlanceModifier.padding(top = top)) {
            Shape(R.drawable.widget_shape_pill, colors.row, GlanceModifier.width(length).height(BAR_HEIGHT))
        }
    }
}

private fun GlanceModifier.onTap(action: Action?): GlanceModifier = if (action == null) this else clickable(action)

/** A white drawable in one of the widget's colours; silent to TalkBack. */
@Composable
private fun Shape(
    @DrawableRes drawable: Int,
    color: ColorProvider,
    modifier: GlanceModifier,
) {
    Image(
        provider = ImageProvider(drawable),
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        colorFilter = ColorFilter.tint(color),
        modifier = modifier,
    )
}

@Composable
private fun Label(
    text: String,
    size: TextUnit,
    color: ColorProvider,
    modifier: GlanceModifier = GlanceModifier,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    align: TextAlign? = null,
) {
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align),
        maxLines = maxLines,
    )
}

@Composable
private fun Gap(width: Dp) {
    Spacer(GlanceModifier.width(width))
}
