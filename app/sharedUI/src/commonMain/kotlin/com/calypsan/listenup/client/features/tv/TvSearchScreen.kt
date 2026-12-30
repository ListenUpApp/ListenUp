package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.domain.model.MIN_SEARCH_QUERY_LENGTH
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.library_books
import listenup.composeapp.generated.resources.common_series
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.search_keep_typing
import listenup.composeapp.generated.resources.search_keep_typing_description
import listenup.composeapp.generated.resources.search_no_results_for_query
import listenup.composeapp.generated.resources.search_people
import listenup.composeapp.generated.resources.search_try_a_different_search_term
import listenup.composeapp.generated.resources.search_unavailable
import listenup.composeapp.generated.resources.tv_look_not_play
import listenup.composeapp.generated.resources.tv_search_before
import listenup.composeapp.generated.resources.tv_search_before_no_mic
import listenup.composeapp.generated.resources.tv_search_hint
import listenup.composeapp.generated.resources.tv_speak_a11y
import org.jetbrains.compose.resources.stringResource

private const val FIELD = "field"
private const val MIC = "mic"
private const val BOOKS = "books"
private const val SERIES = "series"
private const val PEOPLE = "people"
private val FoundRows = [BOOKS, SERIES, PEOPLE]

private val FieldHeight = 46.dp
private val CoverWhileTyping = 120.dp
private val CoverBesideOthers = 130.dp
private val CoverForLargeText = 170.dp
private val OthersWidth = 216.dp

/** Everything the search page can ask for. */
internal data class TvSearchActions(
    val openBook: (bookId: String) -> Unit,
    val openSeries: (seriesId: String) -> Unit,
    val openPerson: (personId: String) -> Unit,
    val tryAgain: () -> Unit,
)

/**
 * What the page does next by itself.
 *
 * @property opensKeyboard The keyboard opens as soon as the field has the focus, and stays until it is put away.
 * @property goesToResults The focus goes to what is found as soon as there is something.
 */
@Stable
private class NextSteps(
    opensKeyboard: Boolean,
    goesToResults: Boolean,
) {
    var opensKeyboard by mutableStateOf(opensKeyboard)
    var goesToResults by mutableStateOf(goesToResults)
}

/**
 * Search on a television: the words at the top, typed on the television's own keyboard or spoken, and what was found
 * under them.
 *
 * @param isKeyboardUp Whether the television's keyboard covers the lower half of the screen.
 * @param canPlay Whether the server can be reached. What is on this television can be looked through without it.
 * @param voice Null where nothing can listen, and then nothing on the page speaks of a microphone.
 */
@Composable
internal fun TvSearchScreen(
    words: TextFieldState,
    content: TvSearchContent,
    isKeyboardUp: Boolean,
    canPlay: Boolean,
    voice: TvVoice?,
    actions: TvSearchActions,
    frame: TvPageFrame,
) {
    val places = rememberTvPlaces()
    val spoken = voice?.state
    // Coming back from a book, neither happens again.
    var hasBegun by rememberSaveable { mutableStateOf(false) }
    val next =
        remember {
            NextSteps(
                opensKeyboard = !hasBegun && words.text.isEmpty(),
                goesToResults = !hasBegun && words.text.isNotEmpty(),
            )
        }
    LaunchedEffect(Unit) { hasBegun = true }

    val bar = if (voice == null) [FIELD] else [FIELD, MIC]
    val found = (content as? TvSearchContent.Found)?.takeIf { spoken == null }
    val results = found?.rows(isKeyboardUp).orEmpty()
    val rows =
        buildMap {
            put(TOP_BAR, bar)
            if (spoken != null) put(VOICE, voiceKeys(spoken))
            putAll(results)
            if (spoken == null && content == TvSearchContent.Failed) put(MESSAGE, [ONLY])
        }
    FollowVoice(spoken, places, next)
    FollowKeyboard(isKeyboardUp, next)
    if (found != null) FollowAnswer(found, places, next)
    val first = results.entries.firstOrNull()
    LaunchedEffect(next.goesToResults, first?.key, first?.value) {
        if (next.goesToResults && first != null) {
            places.goTo(first.key, first.value.first())
            next.goesToResults = false
        }
    }
    val type = {
        voice?.close()
        places.goTo(TOP_BAR, FIELD)
        next.opensKeyboard = true
    }

    TvPage(
        places = places,
        rows = rows,
        start = TOP_BAR,
        isCovered = frame.isCovered,
        onBack = {
            if (spoken == null) {
                frame.leave()
            } else {
                voice.close()
                places.goTo(TOP_BAR, MIC)
            }
        },
    ) {
        Column(Modifier.fillMaxSize().padding(top = PageTop)) {
            SearchRow(
                words = words,
                isTyping = isKeyboardUp,
                voice = voice,
                bar = bar,
                places = places,
                next = next,
            )
            if (spoken == null) {
                if (!canPlay) CannotPlay()
                Answer(
                    content = content,
                    isKeyboardUp = isKeyboardUp,
                    hasMicrophone = voice != null,
                    places = places,
                    actions = actions,
                )
            } else {
                VoicePage(
                    voice = voice,
                    state = spoken,
                    places = places,
                    onType = type,
                    modifier = Modifier.padding(top = 32.dp),
                )
            }
        }
    }
}

/** While they type only the books show, for the keyboard covers the rest. */
private fun TvSearchContent.Found.rows(isKeyboardUp: Boolean): Map<String, List<String>> =
    buildMap {
        if (books.isNotEmpty()) put(BOOKS, books.map { it.id })
        if (!isKeyboardUp) {
            if (series.isNotEmpty()) put(SERIES, series.map { it.id })
            if (people.isNotEmpty()) put(PEOPLE, people.map { it.id })
        }
    }

/** The microphone's buttons get the focus as they come, and what was heard is followed to what it finds. */
@Composable
private fun FollowVoice(
    state: TvVoiceState?,
    places: TvPlaces,
    next: NextSteps,
) {
    var last by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (state != null) {
            places.goTo(VOICE, VOICE_FIRST)
        } else if (last == TvVoiceState.Listening && places.row == VOICE) {
            // Words were heard. Until they find something, the focus waits on them.
            places.goTo(TOP_BAR, FIELD)
            next.goesToResults = true
        }
        last = state
    }
}

/** Putting the keyboard away means they are done typing. */
@Composable
private fun FollowKeyboard(
    isUp: Boolean,
    next: NextSteps,
) {
    var wasUp by remember { mutableStateOf(isUp) }
    LaunchedEffect(isUp) {
        if (isUp != wasUp) next.goesToResults = !isUp
        if (wasUp && !isUp) next.opensKeyboard = false
        wasUp = isUp
    }
}

/**
 * Another answer is looked at from its beginning. The keyboard may go before the last letters are searched for, and
 * then the focus is on the first book of the answer before, which may stand far down the new one.
 */
@Composable
private fun FollowAnswer(
    found: TvSearchContent.Found,
    places: TvPlaces,
    next: NextSteps,
) {
    val answer = [found.books.map { it.id }, found.series.map { it.id }, found.people.map { it.id }].hashCode()
    var last by rememberSaveable { mutableStateOf<Int?>(null) }
    // Read now: the book with the focus may leave the page before the effect runs, and take the focus with it.
    val row = places.row
    LaunchedEffect(answer) {
        if (answer == last) return@LaunchedEffect
        last = answer
        FoundRows.forEach(places::forget)
        if (row in FoundRows) next.goesToResults = true
    }
}

@Composable
private fun SearchRow(
    words: TextFieldState,
    isTyping: Boolean,
    voice: TvVoice?,
    bar: List<String>,
    places: TvPlaces,
    next: NextSteps,
) {
    val place = places.itemOf(TOP_BAR, bar)

    fun Modifier.inBar(item: String) =
        tvItem(
            places = places,
            row = TOP_BAR,
            item = item,
            isPlace = item == place,
            ends = RowEnds(bar.indexOf(item), bar.size),
        )

    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = TvEdge),
    ) {
        SearchField(
            words = words,
            isTyping = isTyping,
            next = next,
            item = Modifier.inBar(FIELD),
            modifier = Modifier.weight(1f),
        )
        if (voice != null) MicrophoneButton(onClick = voice::listen, modifier = Modifier.inBar(MIC))
    }
}

/**
 * The words. The keyboard opens over the page by itself only when the page does; later it takes OK, so that going
 * through the page with the arrows doesn't bring it up again.
 *
 * @param isTyping Whether the keyboard has the remote, and so the field isn't what the arrows would leave.
 * @param item What makes the field itself, rather than what is drawn around it, a place for the focus.
 */
@Composable
private fun SearchField(
    words: TextFieldState,
    isTyping: Boolean,
    next: NextSteps,
    item: Modifier,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val hint = stringResource(Res.string.tv_search_hint)
    val isLit = isFocused && !isTyping
    val content = focusedContent(isLit)
    var wasFocused by remember { mutableStateOf(false) }
    LaunchedEffect(isFocused, next.opensKeyboard) {
        if (isFocused && next.opensKeyboard) keyboard?.show()
        // Gone from the field, the arrows may come back to it without the keyboard.
        if (wasFocused && !isFocused) next.opensKeyboard = false
        wasFocused = isFocused
    }
    BasicTextField(
        state = words,
        textStyle = TvText.body.copy(color = content),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, showKeyboardOnFocus = next.opensKeyboard),
        onKeyboardAction = { keyboard?.hide() },
        interactionSource = interactions,
        modifier =
            modifier
                .onPreviewKeyEvent { event ->
                    val way = Ways[event.key]
                    val isDown = event.type == KeyEventType.KeyDown
                    if (way != null && isDown) focusManager.moveFocus(way)
                    if (event.key == Key.DirectionCenter && isDown) {
                        if (next.opensKeyboard) keyboard?.show() else next.opensKeyboard = true
                    }
                    way != null || event.key == Key.DirectionCenter
                }.then(item)
                .semantics { contentDescription = hint },
        decorator = { field ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(11.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .background(focusContainer(isLit), CircleShape)
                        .heightIn(min = FieldHeight)
                        .padding(horizontal = 18.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = ListenUpIcons.Search,
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(22.dp),
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (words.text.isEmpty()) {
                        Text(
                            text = hint,
                            style = TvText.body,
                            color = content,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    field()
                }
            }
        },
    )
}

/** Arrows leave the field: a remote has no use for going through the letters. */
private val Ways =
    mapOf(
        Key.DirectionUp to FocusDirection.Up,
        Key.DirectionDown to FocusDirection.Down,
        Key.DirectionLeft to FocusDirection.Left,
        Key.DirectionRight to FocusDirection.Right,
    )

@Composable
private fun MicrophoneButton(
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val spoken = stringResource(Res.string.tv_speak_a11y)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .focusLift(isFocused, lifted = 1.08f)
                .background(focusContainer(isFocused), CircleShape)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = spoken }
                .size(FieldHeight),
    ) {
        Icon(
            imageVector = ListenUpIcons.MicFilled,
            contentDescription = null,
            tint = focusedContent(isFocused),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun CannotPlay() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = TvEdge, top = 14.dp, end = TvEdge),
    ) {
        Icon(
            imageVector = ListenUpIcons.CloudOff,
            contentDescription = null,
            tint = quietColor(),
            modifier = Modifier.size(20.dp),
        )
        Text(stringResource(Res.string.tv_look_not_play), style = TvText.label, color = quietColor())
    }
}

@Composable
private fun Answer(
    content: TvSearchContent,
    isKeyboardUp: Boolean,
    hasMicrophone: Boolean,
    places: TvPlaces,
    actions: TvSearchActions,
) {
    when (content) {
        TvSearchContent.Searching -> {}

        TvSearchContent.Before -> {
            Words(
                text =
                    stringResource(
                        if (hasMicrophone) Res.string.tv_search_before else Res.string.tv_search_before_no_mic,
                    ),
            )
        }

        TvSearchContent.TooShort -> {
            Words(
                title = stringResource(Res.string.search_keep_typing),
                text = stringResource(Res.string.search_keep_typing_description, MIN_SEARCH_QUERY_LENGTH),
            )
        }

        is TvSearchContent.Nothing -> {
            Words(
                title = stringResource(Res.string.search_no_results_for_query, content.query),
                text = stringResource(Res.string.search_try_a_different_search_term),
            )
        }

        TvSearchContent.Failed -> {
            TvMessageWords(
                message =
                    TvMessage(
                        title = stringResource(Res.string.search_unavailable),
                        text = null,
                        button = stringResource(Res.string.common_try_again),
                        onClick = actions.tryAgain,
                    ),
                places = places,
                top = 60.dp,
            )
        }

        is TvSearchContent.Found -> {
            Found(content = content, isKeyboardUp = isKeyboardUp, places = places, actions = actions)
        }
    }
}

/** Clear of the keyboard, which covers the lower part of the screen. */
@Composable
private fun Words(
    text: String,
    title: String? = null,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier =
            Modifier
                .padding(start = TvEdge, top = 54.dp, end = TvEdge)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        if (title != null) {
            Text(text = title, style = TvText.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(text, style = TvText.body, color = quietColor())
    }
}

@Composable
private fun Found(
    content: TvSearchContent.Found,
    isKeyboardUp: Boolean,
    places: TvPlaces,
    actions: TvSearchActions,
) {
    if (isKeyboardUp) {
        BookRow(
            books = content.books,
            cover = CoverWhileTyping,
            places = places,
            actions = actions,
            others = null,
            modifier = Modifier.padding(top = 31.dp),
        )
        return
    }
    val others: @Composable (Modifier) -> Unit = { modifier ->
        Column(verticalArrangement = Arrangement.spacedBy(20.dp), modifier = modifier) {
            FoundList(
                row = SERIES,
                heading = stringResource(Res.string.common_series),
                found = content.series,
                places = places,
                onOpen = actions.openSeries,
            )
            FoundList(
                row = PEOPLE,
                heading = stringResource(Res.string.search_people),
                found = content.people,
                places = places,
                onOpen = actions.openPerson,
            )
        }
    }
    // The first of the lists, whichever stands nearest.
    val firstOther =
        when {
            content.series.isNotEmpty() -> places.requester(SERIES)
            content.people.isNotEmpty() -> places.requester(PEOPLE)
            else -> null
        }
    // Larger words need the whole width, so the other kinds go under the books.
    if (isLargeText()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 20.dp, bottom = 27.dp),
        ) {
            if (content.books.isNotEmpty()) {
                FoundBooks(
                    books = content.books,
                    cover = CoverForLargeText,
                    places = places,
                    actions = actions,
                    others = null,
                )
            }
            others(Modifier.padding(horizontal = TvEdge))
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(top = 20.dp)) {
            if (content.books.isNotEmpty()) {
                FoundBooks(
                    books = content.books,
                    cover = CoverBesideOthers,
                    places = places,
                    actions = actions,
                    others = firstOther,
                    modifier = Modifier.weight(1f),
                )
            }
            others(
                if (content.books.isEmpty()) {
                    Modifier.padding(start = TvEdge).width(OthersWidth * 2)
                } else {
                    Modifier.padding(end = 30.dp).width(OthersWidth)
                }.verticalScroll(rememberScrollState())
                    .padding(bottom = 27.dp),
            )
        }
    }
}

@Composable
private fun FoundBooks(
    books: List<TvBook>,
    cover: Dp,
    places: TvPlaces,
    actions: TvSearchActions,
    others: FocusRequester?,
    modifier: Modifier = Modifier,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = modifier) {
        TvHeading(stringResource(Res.string.library_books), Modifier.padding(start = TvEdge))
        BookRow(books = books, cover = cover, places = places, actions = actions, others = others)
    }
}

/**
 * Every book that was found, side by side.
 *
 * @param others The first of the other kinds, where they stand beside the books: right of the last book, and down from
 *   any, so that a long row need not be gone through to reach them.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookRow(
    books: List<TvBook>,
    cover: Dp,
    places: TvPlaces,
    actions: TvSearchActions,
    others: FocusRequester?,
    modifier: Modifier = Modifier,
) {
    val keys = books.map { it.id }
    val place = places.itemOf(BOOKS, keys)
    // Other words find other books, and those are looked at from the best one on.
    val scroll = rememberSaveable(keys, saver = LazyListState.Saver) { LazyListState() }
    val margin = with(LocalDensity.current) { TvEdge.toPx() }
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(margin) { ClearOfEdges(margin) }) {
        LazyRow(
            state = scroll,
            contentPadding = PaddingValues(horizontal = TvEdge),
            horizontalArrangement = Arrangement.spacedBy(TvGap),
            modifier = modifier.fillMaxWidth().tvRow(places, BOOKS),
        ) {
            itemsIndexed(books, key = { _, book -> book.id }) { index, book ->
                val isLast = index == books.lastIndex
                BookCell(
                    cell = TvCell(book, under = book.authors?.let(TvUnder::Words)),
                    size = cover,
                    onClick = { actions.openBook(book.id) },
                    modifier =
                        Modifier
                            .tvItem(
                                places = places,
                                row = BOOKS,
                                item = book.id,
                                isPlace = book.id == place,
                                ends = RowEnds(isFirst = index == 0, isLast = isLast && others == null),
                            ).focusProperties {
                                if (others != null) {
                                    down = others
                                    if (isLast) right = others
                                }
                            }.heightIn(min = cellHeight(cover)),
                )
            }
        }
    }
}

/** Names one under another. Nothing at all, not even the heading, when there are none. */
@Composable
private fun FoundList(
    row: String,
    heading: String,
    found: List<TvFound>,
    places: TvPlaces,
    onOpen: (id: String) -> Unit,
) {
    if (found.isEmpty()) return
    val place = places.itemOf(row, found.map { it.id })
    Column {
        TvHeading(heading)
        Column(Modifier.outdent().padding(top = 4.dp).tvRow(places, row)) {
            for (item in found) {
                val count = item.bookCount?.let { bookCount(it) }
                TvListRow(
                    text = item.name,
                    onClick = { onOpen(item.id) },
                    under = count.takeUnless { isLargeText() },
                    end = count.takeIf { isLargeText() },
                    resting = MaterialTheme.colorScheme.surface,
                    maxLines = 1,
                    modifier =
                        Modifier.tvItem(
                            places = places,
                            row = row,
                            item = item.id,
                            isPlace = item.id == place,
                            ends = RowEnds(isFirst = false, isLast = true),
                        ),
                )
            }
        }
    }
}
