package com.calypsan.listenup.client.features.tv

import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.domain.model.ScanProgressState
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import com.calypsan.listenup.client.features.devicesignin.focusRing
import com.calypsan.listenup.client.presentation.home.groupedCount
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_library
import listenup.composeapp.generated.resources.common_settings
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.home_arriving_body
import listenup.composeapp.generated.resources.home_arriving_count
import listenup.composeapp.generated.resources.home_continue_listening
import listenup.composeapp.generated.resources.home_couldnt_load
import listenup.composeapp.generated.resources.home_couldnt_load_listening
import listenup.composeapp.generated.resources.home_my_shelves
import listenup.composeapp.generated.resources.home_welcome_headline
import listenup.composeapp.generated.resources.library_empty_title
import listenup.composeapp.generated.resources.profiles_menu_switch
import listenup.composeapp.generated.resources.profiles_menu_switch_playing
import listenup.composeapp.generated.resources.tv_arriving
import listenup.composeapp.generated.resources.tv_empty_text
import listenup.composeapp.generated.resources.tv_face_a11y
import listenup.composeapp.generated.resources.tv_failed_text
import listenup.composeapp.generated.resources.tv_loading_a11y
import listenup.composeapp.generated.resources.tv_new_text
import listenup.composeapp.generated.resources.tv_offline
import listenup.composeapp.generated.resources.tv_search_hint
import listenup.composeapp.generated.resources.tv_server_unreachable
import org.jetbrains.compose.resources.stringResource

private const val REEL = "reel"
private const val NOTICE = "notice"

private val RowTop = 36.dp
private val SectionGap = 44.dp
private val ReelCover = 234.dp

/** With a line over it saying what is wrong, the large place gives up a little so the next row still shows. */
private val ReelCoverUnderNotice = 206.dp
private val SearchHeight = 42.dp

/** Whoever is listening, for the face at the top and the panel behind it. */
internal data class TvPerson(
    val userId: String,
    val name: String,
)

/** Everything Home can ask for. */
internal data class TvHomeActions(
    val search: () -> Unit,
    val library: () -> Unit,
    val settings: () -> Unit,
    val tryAgain: () -> Unit,
    /** Null where nobody can share this television. */
    val switchProfile: (() -> Unit)?,
    /** Back, with nothing above to go to. */
    val leave: () -> Unit,
    val reel: ReelActions,
    val rows: RowActions,
)

/**
 * Home on a television: what was being listened to, large and already in focus, and a few rows of books under it.
 * No menu stands at the side, for there are only three other places to go and they are at the top.
 *
 * @param isListening Whether something plays or is about to again by itself: then the play keys are the player's.
 * @param hasMicrophone Whether search can be spoken to, which the search bar then shows.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvHomeScreen(
    content: TvHomeContent,
    person: TvPerson?,
    isPlaying: Boolean,
    isListening: Boolean,
    actions: TvHomeActions,
    isCovered: Boolean = false,
    hasMicrophone: Boolean = false,
) {
    val places = rememberTvPlaces()
    val scroll = rememberScrollState()
    val tops = remember { mutableStateMapOf<String, Float>() }
    var hasMoved by rememberSaveable { mutableStateOf(false) }
    // Closed for good once they are gone, or the page would wait under a panel that isn't there.
    var isFaceOpen by remember(person != null) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val rows = content.rows(hasFace = person != null)

    val start = if (content is TvHomeContent.Arriving) TOP_BAR else rows.keys.first { it != TOP_BAR || rows.size == 1 }

    KeepFocus(
        places = places,
        rows = rows,
        start = start,
        hasMoved = { hasMoved },
        onRowGone = { hasMoved = false },
        isCovered = isFaceOpen || isCovered,
    )
    FollowFocus(places = places, scroll = scroll, tops = tops, firstRows = setOf(TOP_BAR, NOTICE, REEL, MESSAGE))

    PlatformBackHandler(enabled = !isFaceOpen && !isCovered) {
        val items = rows.getValue(start)
        if (places.row == start && places.itemOf(start, items) == items.first()) {
            actions.leave()
        } else {
            places.reset(start)
            hasMoved = false
            scope.launch { scroll.animateScrollTo(0) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides StaysPut) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .onPreviewKeyEvent { event ->
                            if (event.key in Arrows) hasMoved = true
                            false
                        }.onPlayKey(
                            story = { if (isListening) null else content.storyAt(places) },
                            play = actions.rows.playPart,
                        ).then(if (isFaceOpen || isCovered) Modifier.clearAndSetSemantics {} else Modifier)
                        .verticalScroll(scroll)
                        .padding(top = PageTop, bottom = 40.dp),
            ) {
                TopBar(
                    places = places,
                    person = person,
                    actions = actions,
                    openFace = { isFaceOpen = true },
                    hasMicrophone = hasMicrophone,
                )
                Page(
                    content = content,
                    places = places,
                    actions = actions,
                    onPlacedRow = { row, top -> tops[row] = top },
                )
            }
        }
        if (person != null) {
            FacePanel(
                isOpen = isFaceOpen,
                name = person.name,
                isPlaying = isPlaying,
                actions = actions,
                onClose = { isFaceOpen = false },
            )
        }
    }
}

internal val Arrows = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

/** The keys that play. While something does, they are the player's own, as they are on any card but a story's. */
private val PlayKeys = setOf(Key.MediaPlayPause, Key.MediaPlay)

/**
 * Gives a press of the play keys to [play] when [story] has one as it begins, and plays that as the key comes up. Any
 * other press is the player's to the end: it pauses on the way down, and a key that is held goes down again and again.
 */
@Composable
private fun Modifier.onPlayKey(
    story: () -> Pair<String, String>?,
    play: (entryId: String, bookTitle: String) -> Unit,
): Modifier {
    var pressed by remember { mutableStateOf<Pair<String, String>?>(null) }
    // The key may come up where this page doesn't hear of it.
    return onFocusChanged { if (!it.hasFocus) pressed = null }.onKeyEvent { event ->
        if (event.key !in PlayKeys) return@onKeyEvent false
        if (event.type == KeyEventType.KeyDown) {
            if (!event.isRepeat) pressed = story()
            pressed != null
        } else {
            val released = pressed
            pressed = null
            released?.let { [entryId, bookTitle] -> play(entryId, bookTitle) }
            released != null
        }
    }
}

/** The story with the focus, by its entry in a reading order, and the title of its book. Null on anything else. */
private fun TvHomeContent.storyAt(places: TvPlaces): Pair<String, String>? {
    val row = places.row ?: return null
    // No story stands at the top, whoever's face is there.
    val item =
        rows(hasFace = false)[row]?.let { places.itemOf(row, it) }?.takeIf { places.isFocused(row, it) } ?: return null
    val page = this as? TvHomeContent.Books ?: return null
    val books =
        if (row == REEL) {
            page.reel
                ?.books
                .orEmpty()
                .map { it.book }
        } else {
            page.rows
                .filterIsInstance<TvRow.Books>()
                .filter { it.kind.name == row }
                .flatMap { it.books }
        }
    val book = books.find { it.key == item }
    val entryId = book?.entryId ?: return null
    return entryId to book.title
}

/** The rows a remote can go to, each with its items: the first after the top bar is the one to begin on. */
private fun TvHomeContent.rows(hasFace: Boolean): Map<String, List<String>> =
    buildMap {
        put(TOP_BAR, topBar(hasFace))
        when (val content = this@rows) {
            TvHomeContent.Loading -> {}

            is TvHomeContent.Failed, TvHomeContent.Empty -> {
                put(MESSAGE, [ONLY])
            }

            is TvHomeContent.Arriving -> {
                content.soFar?.let { put(it.kind.name, it.keys()) }
            }

            is TvHomeContent.Books -> {
                content.reel?.let { put(REEL, it.books.map { book -> book.book.key }) }
                content.rows.forEach { put(it.kind.name, it.keys()) }
                if (content.notice != null) put(NOTICE, [ONLY])
            }
        }
    }

/** Brings the row with the focus up to the top; the first of them stand under the search bar. */
@Composable
internal fun FollowFocus(
    places: TvPlaces,
    scroll: ScrollState,
    tops: Map<String, Float>,
    firstRows: Set<String>,
) {
    val gap = with(LocalDensity.current) { RowTop.toPx() }
    val row = places.row
    val top = if (row == null || row in firstRows) 0f else tops[row]?.let { it - gap }
    LaunchedEffect(top) { if (top != null) scroll.animateScrollTo(top.toInt()) }
}

@Composable
private fun Page(
    content: TvHomeContent,
    places: TvPlaces,
    actions: TvHomeActions,
    onPlacedRow: (row: String, top: Float) -> Unit,
) {
    when (content) {
        TvHomeContent.Loading -> {
            LoadingPage()
        }

        is TvHomeContent.Failed -> {
            Message(
                title = stringResource(Res.string.home_couldnt_load),
                text = stringResource(Res.string.tv_failed_text),
                places = places,
                onTryAgain = actions.tryAgain,
            )
        }

        TvHomeContent.Empty -> {
            Message(
                title = stringResource(Res.string.library_empty_title),
                text = stringResource(Res.string.tv_empty_text),
                places = places,
                onTryAgain = actions.tryAgain,
            )
        }

        is TvHomeContent.Arriving -> {
            Arriving(content.scan)
            content.soFar?.let { row ->
                Spacer(Modifier.height(SectionGap))
                PlacedRow(row = row, places = places, up = null, actions = actions, onPlacedRow = onPlacedRow)
            }
        }

        is TvHomeContent.Books -> {
            BooksPage(content = content, places = places, actions = actions, onPlacedRow = onPlacedRow)
        }
    }
}

@Composable
private fun BooksPage(
    content: TvHomeContent.Books,
    places: TvPlaces,
    actions: TvHomeActions,
    onPlacedRow: (row: String, top: Float) -> Unit,
) {
    val library = places.requester(LIBRARY)
    val above = if (content.notice != null) places.requester(NOTICE) else library
    if (content.notice != null) {
        Notice(notice = content.notice, places = places, up = library, onTryAgain = actions.tryAgain)
    }
    content.reel?.let { reel ->
        Column(Modifier.padding(top = if (content.notice == null) 17.dp else 14.dp)) {
            // The line about what is wrong stands where the heading would.
            if (content.notice == null) ReelHeading(reel.kind)
            Spacer(Modifier.height(if (content.notice == null) 25.dp else 11.dp))
            TvHomeReel(
                reel = reel,
                row = REEL,
                places = places,
                cover = if (content.notice == null) ReelCover else ReelCoverUnderNotice,
                canPlay = content.notice == null || content.notice == TvNotice.ListeningNotLoaded,
                up = above,
                actions = actions.reel,
            )
        }
    }
    content.rows.forEachIndexed { index, row ->
        key(row.kind) {
            Spacer(Modifier.height(if (index == 0 && content.reel == null) 24.dp else SectionGap))
            PlacedRow(
                row = row,
                places = places,
                up = above.takeIf { index == 0 && content.reel == null },
                actions = actions,
                onPlacedRow = onPlacedRow,
            )
        }
    }
}

@Composable
private fun PlacedRow(
    row: TvRow,
    places: TvPlaces,
    up: FocusRequester?,
    actions: TvHomeActions,
    onPlacedRow: (row: String, top: Float) -> Unit,
) {
    TvHomeRow(
        row = row,
        places = places,
        up = up,
        actions = actions.rows,
        modifier = Modifier.onPlaced { onPlacedRow(row.kind.name, it.positionInParent().y) },
    )
}

@Composable
private fun ReelHeading(kind: TvReel.Kind) {
    Row(
        modifier = Modifier.padding(horizontal = TvEdge),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        when (kind) {
            TvReel.Kind.ContinueListening -> {
                TvHeading(stringResource(Res.string.home_continue_listening))
            }

            TvReel.Kind.SomethingNew -> {
                TvHeading(stringResource(Res.string.home_welcome_headline))
                Text(stringResource(Res.string.tv_new_text), style = TvText.small, color = quietColor())
            }
        }
    }
}

private const val SEARCH = "search"
private const val LIBRARY = "library"
private const val FACE = "face"

private fun topBar(hasFace: Boolean) = listOfNotNull(SEARCH, LIBRARY, FACE.takeIf { hasFace })

/** Search, the library and whoever is listening. Search is where the focus waits when there is nothing else. */
@Composable
private fun TopBar(
    places: TvPlaces,
    person: TvPerson?,
    actions: TvHomeActions,
    openFace: () -> Unit,
    hasMicrophone: Boolean,
) {
    val place = places.itemOf(TOP_BAR, topBar(hasFace = person != null))

    fun Modifier.inBar(
        item: String,
        ends: RowEnds = RowEnds(isFirst = false, isLast = false),
    ) = tvItem(places = places, row = TOP_BAR, item = item, isPlace = item == place, ends = ends)

    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = TvEdge),
    ) {
        SearchBar(
            onClick = actions.search,
            hasMicrophone = hasMicrophone,
            modifier = Modifier.weight(1f).inBar(SEARCH, RowEnds(isFirst = true, isLast = false)),
        )
        RemoteButton(
            text = stringResource(Res.string.common_library),
            onClick = actions.library,
            icon = ListenUpIcons.LibraryBooks,
            modifier = Modifier.focusRequester(places.requester(LIBRARY)).inBar(LIBRARY),
        )
        if (person != null) {
            Face(
                person = person,
                avatar = actions.rows.avatar,
                onClick = openFace,
                modifier = Modifier.inBar(FACE, RowEnds(isFirst = false, isLast = true)),
            )
        }
    }
}

@Composable
private fun SearchBar(
    onClick: () -> Unit,
    hasMicrophone: Boolean,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val content = focusedContent(isFocused)
    Row(
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .focusLift(isFocused, lifted = 1.02f)
                .background(focusContainer(isFocused), CircleShape)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .heightIn(min = SearchHeight)
                .padding(horizontal = 18.dp, vertical = 5.dp),
    ) {
        Icon(
            imageVector = ListenUpIcons.Search,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = stringResource(Res.string.tv_search_hint),
            style = TvText.label,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (hasMicrophone) {
            Icon(
                imageVector = ListenUpIcons.MicFilled,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun Face(
    person: TvPerson,
    avatar: @Composable (userId: String, name: String, size: AvatarSize) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val spoken = stringResource(Res.string.tv_face_a11y, person.name)
    Box(
        modifier
            .focusLift(isFocused, lifted = 1.08f)
            .focusRing(isFocused, corner = AvatarSize.Medium.dp / 2)
            .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken },
    ) {
        Box(Modifier.clearAndSetSemantics {}) { avatar(person.userId, person.name, AvatarSize.Medium) }
    }
}

/** What belongs to whoever is listening. */
@Composable
private fun FacePanel(
    isOpen: Boolean,
    name: String,
    isPlaying: Boolean,
    actions: TvHomeActions,
    onClose: () -> Unit,
) {
    TvPanel(isOpen = isOpen, title = name, onClose = onClose) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { first.requestFocus() }
        actions.switchProfile?.let { switch ->
            TvListRow(
                text = stringResource(Res.string.profiles_menu_switch),
                under = stringResource(Res.string.profiles_menu_switch_playing).takeIf { isPlaying },
                icon = ListenUpIcons.Group,
                onClick = switch,
                modifier = Modifier.focusRequester(first),
            )
        }
        TvListRow(
            text = stringResource(Res.string.home_my_shelves),
            icon = ListenUpIcons.CollectionsBookmark,
            onClick = {
                onClose()
                actions.rows.seeAllShelves()
            },
            modifier = if (actions.switchProfile == null) Modifier.focusRequester(first) else Modifier,
        )
        TvListRow(
            text = stringResource(Res.string.common_settings),
            icon = ListenUpIcons.Settings,
            onClick = {
                onClose()
                actions.settings()
            },
        )
    }
}

/** What is wrong, in one line, with the one thing to do about it. */
@Composable
private fun Notice(
    notice: TvNotice,
    places: TvPlaces,
    up: FocusRequester,
    onTryAgain: () -> Unit,
) {
    val words =
        when (notice) {
            TvNotice.ServerUnreachable -> Res.string.tv_server_unreachable
            TvNotice.Offline -> Res.string.tv_offline
            TvNotice.ListeningNotLoaded -> Res.string.home_couldnt_load_listening
        }
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = TvEdge, top = 9.dp, end = TvEdge),
    ) {
        val icon = if (notice == TvNotice.ListeningNotLoaded) ListenUpIcons.ErrorOutline else ListenUpIcons.CloudOff
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(
            text = stringResource(words),
            style = TvText.label,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        TryAgain(
            places = places,
            row = NOTICE,
            onClick = onTryAgain,
            modifier = Modifier.focusProperties { this.up = up },
        )
    }
}

@Composable
private fun TryAgain(
    places: TvPlaces,
    row: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RemoteButton(
        text = stringResource(Res.string.common_try_again),
        onClick = onClick,
        modifier =
            modifier
                .tvItem(
                    places = places,
                    row = row,
                    item = ONLY,
                    isPlace = true,
                    ends = RowEnds(isFirst = true, isLast = true),
                ),
    )
}

/** Instead of the books: what happened, and trying again. */
@Composable
private fun Message(
    title: String,
    text: String,
    places: TvPlaces,
    onTryAgain: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(start = TvEdge, top = 104.dp).widthIn(max = 560.dp),
    ) {
        Text(title, style = TvText.title, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Text(text, style = TvText.body, color = quietColor())
        TryAgain(places = places, row = MESSAGE, onClick = onTryAgain, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
internal fun Arriving(scan: ScanProgressState?) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(start = TvEdge, top = 64.dp).width(450.dp),
    ) {
        Text(
            text = stringResource(Res.string.tv_arriving),
            style = TvText.title,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (scan != null && scan.booksTotal > 0) {
            Text(
                stringResource(Res.string.home_arriving_count, groupedCount(scan.books), groupedCount(scan.booksTotal)),
                style = TvText.lead,
                color = quietColor(),
            )
            TvLine(progress = { scan.books.toFloat() / scan.booksTotal })
        }
        Text(stringResource(Res.string.home_arriving_body), style = TvText.body, color = quietColor())
    }
}

/** Quiet shapes where the books will be. */
@Composable
private fun LoadingPage() {
    val loading = stringResource(Res.string.tv_loading_a11y)
    Column(
        Modifier.clearAndSetSemantics { contentDescription = loading }.padding(start = TvEdge, top = 66.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
        ) {
            TvPlaceholder(Modifier.size(ReelCover), corner = coverCorner(ReelCover))
            Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TvPlaceholder(Modifier.size(width = 260.dp, height = 28.dp))
                TvPlaceholder(Modifier.size(width = 150.dp, height = 20.dp))
            }
            repeat(2) { TvPlaceholder(Modifier.size(170.dp), corner = coverCorner(170.dp)) }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(TvGap),
            modifier = Modifier.padding(top = 84.dp),
        ) {
            repeat(6) { TvPlaceholder(Modifier.size(TvRowCover), corner = coverCorner(TvRowCover)) }
        }
    }
}
