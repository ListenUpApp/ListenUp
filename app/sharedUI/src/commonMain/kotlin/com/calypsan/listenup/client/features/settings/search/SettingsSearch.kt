package com.calypsan.listenup.client.features.settings.search

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.components.SectionGroup
import com.calypsan.listenup.client.design.components.SettingRowFrame
import com.calypsan.listenup.client.design.components.emphasise
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.presentation.settings.search.SettingGroup
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.client.presentation.settings.search.SettingMatch
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchUiState
import kotlinx.coroutines.flow.drop
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_back
import listenup.composeapp.generated.resources.common_clear_search
import listenup.composeapp.generated.resources.settings_search_matched_keyword
import listenup.composeapp.generated.resources.settings_search_no_matches
import listenup.composeapp.generated.resources.settings_search_no_matches_hint
import listenup.composeapp.generated.resources.settings_search_placeholder
import listenup.composeapp.generated.resources.settings_search_result_count
import listenup.composeapp.generated.resources.settings_search_result_count_one
import listenup.composeapp.generated.resources.settings_search_waiting_body
import listenup.composeapp.generated.resources.settings_search_waiting_title
import org.jetbrains.compose.resources.stringResource

/** Search at rest, as the first thing on Settings: a field to look at, and one button to press. */
@Composable
internal fun SettingsSearchButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.widthIn(max = DockedWidth).fillMaxWidth().semantics { role = Role.Button },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.heightIn(min = FieldHeight).padding(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ListenUpIcons.Search, contentDescription = null)
            Text(
                text = stringResource(Res.string.settings_search_placeholder),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

/**
 * What [SettingsSearchView] covers can't be reached while it does, by a screen reader or a keyboard. It stays
 * composed, so Settings is where it was when the search ends.
 */
internal fun Modifier.behindSearch(isSearching: Boolean): Modifier =
    if (isSearching) {
        focusProperties { onEnter = { cancelFocusChange() } }.focusGroup().clearAndSetSemantics {}
    } else {
        this
    }

/**
 * Search in Settings while it is open: the field, leading with Back, and the settings that match. A phone gives it the
 * whole screen; from the medium width up it is docked over the settings, which show through a scrim.
 *
 * It is part of the page and not Material's own full-screen search, which is a dialog: a page opened from a result has
 * to cover it, and Back has to bring it back as it was.
 *
 * @param results What matches the words in [search].
 * @param tiles The icon and accent each result wears.
 * @param dockTop How far down the window the docked field starts: where the resting one is, before any scrolling.
 * @param onChoose Invoked with the setting tapped.
 */
@Composable
internal fun SettingsSearchView(
    search: SettingsSearchState,
    results: SettingsSearchUiState,
    tiles: Map<SettingId, IndexedSetting>,
    dockTop: Dp,
    onChoose: (SettingId) -> Unit,
) {
    PlatformBackHandler(enabled = true, onBack = search::close)
    // A phone on its side is wide, but docked there the keyboard would leave the results no height at all.
    val isDocked =
        currentWindowAdaptiveInfoV2().windowSizeClass.isAtLeastBreakpoint(
            widthDpBreakpoint = WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
            heightDpBreakpoint = WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND,
        )
    val closeOnEscape =
        Modifier.onPreviewKeyEvent { event ->
            val isEscape = event.key == Key.Escape
            if (isEscape && event.type == KeyEventType.KeyUp) search.close()
            isEscape
        }
    Box(closeOnEscape) {
        if (isDocked) {
            DockedSearch(
                search = search,
                results = results,
                tiles = tiles,
                top = dockTop,
                onChoose = onChoose,
            )
        } else {
            FullScreenSearch(search = search, results = results, tiles = tiles, onChoose = onChoose)
        }
        Announcement(results)
    }
}

@Composable
private fun FullScreenSearch(
    search: SettingsSearchState,
    results: SettingsSearchUiState,
    tiles: Map<SettingId, IndexedSetting>,
    onChoose: (SettingId) -> Unit,
) {
    ListenUpScaffold(
        topBar = {
            SearchField(
                search = search,
                modifier =
                    Modifier
                        .windowInsetsPadding(
                            WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        ).padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            )
        },
    ) { padding ->
        SearchResults(
            search = search,
            results = results,
            tiles = tiles,
            onChoose = onChoose,
            contentPadding =
                PaddingValues(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = Spacing.xl),
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
        )
    }
}

@Composable
private fun DockedSearch(
    search: SettingsSearchState,
    results: SettingsSearchUiState,
    tiles: Map<SettingId, IndexedSetting>,
    top: Dp,
    onChoose: (SettingId) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Beside the results and not around them: a tap on a heading or a gap among them isn't a tap on the scrim.
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                .pointerInput(search) { detectTapGestures { search.close() } },
        )
        Column(
            modifier =
                Modifier
                    .padding(start = Spacing.screenMargin, end = Spacing.screenMargin, top = top)
                    .windowInsetsPadding(
                        WindowInsets.systemBars.union(LocalNowPlayingInsets.current).only(WindowInsetsSides.Bottom),
                    ).imePadding()
                    .padding(bottom = Spacing.lg)
                    .widthIn(max = DockedWidth),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            SearchField(search)
            if (results != SettingsSearchUiState.Idle) {
                Surface(
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                    shape = RoundedCornerShape(PanelCorner),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shadowElevation = PanelElevation,
                ) {
                    SearchResults(
                        search = search,
                        results = results,
                        tiles = tiles,
                        onChoose = onChoose,
                        contentPadding =
                            PaddingValues(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = 20.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchField(
    search: SettingsSearchState,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val keyboard = LocalSoftwareKeyboardController.current
    val label = stringResource(Res.string.settings_search_placeholder)
    val focus = remember { FocusRequester() }
    LaunchedEffect(search.wantsKeyboard) {
        if (search.wantsKeyboard) {
            focus.requestFocus()
            search.keyboardTaken()
        }
    }
    Surface(modifier = modifier, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        SearchBarDefaults.InputField(
            textFieldState = search.text,
            // Always the open field of a search: the resting one is a button of its own.
            searchBarState = rememberSearchBarState(initialValue = SearchBarValue.Expanded),
            // Results come as you type; all that is left to do is to get the keyboard out of their way.
            onSearch = { keyboard?.hide() },
            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
            placeholder = { Text(label) },
            leadingIcon = {
                IconButton(
                    onClick = {
                        haptics.press()
                        search.close()
                    },
                ) { Icon(ListenUpIcons.ArrowBack, contentDescription = stringResource(Res.string.common_back)) }
            },
            trailingIcon =
                if (search.text.text.isEmpty()) {
                    null
                } else {
                    { ClearButton(search, focus) }
                },
            colors =
                TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTrailingIconColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurface,
                    focusedLeadingIconColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurface,
                ),
        )
    }
}

/** Empties the field and stays in it, to type something else. */
@Composable
private fun ClearButton(
    search: SettingsSearchState,
    field: FocusRequester,
) {
    val haptics = LocalHaptics.current
    IconButton(
        onClick = {
            haptics.press()
            search.clear()
            field.requestFocus()
        },
    ) { Icon(ListenUpIcons.Close, contentDescription = stringResource(Res.string.common_clear_search)) }
}

@Composable
private fun SearchResults(
    search: SettingsSearchState,
    results: SettingsSearchUiState,
    tiles: Map<SettingId, IndexedSetting>,
    onChoose: (SettingId) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    when (results) {
        SettingsSearchUiState.Idle -> {
            Box(modifier)
        }

        is SettingsSearchUiState.NoMatches -> {
            NoResults(
                title = stringResource(Res.string.settings_search_no_matches, results.query),
                body = stringResource(Res.string.settings_search_no_matches_hint),
                modifier = modifier,
            )
        }

        SettingsSearchUiState.Waiting -> {
            NoResults(
                title = stringResource(Res.string.settings_search_waiting_title),
                body = stringResource(Res.string.settings_search_waiting_body),
                modifier = modifier,
            )
        }

        is SettingsSearchUiState.Results -> {
            ResultList(
                search = search,
                groups = results.groups,
                tiles = tiles,
                onChoose = onChoose,
                contentPadding = contentPadding,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun NoResults(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .padding(horizontal = Spacing.xxl, vertical = Spacing.xl)
                .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ResultList(
    search: SettingsSearchState,
    groups: List<SettingGroup>,
    tiles: Map<SettingId, IndexedSetting>,
    onChoose: (SettingId) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val list = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    // The keyboard covers half the results, and a finger on them is done typing.
    val isDragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(isDragged) { if (isDragged) keyboard?.hide() }
    // Other words, other results: from the top. Coming back to the same words keeps the place.
    LaunchedEffect(search) {
        snapshotFlow { search.text.text.toString() }.drop(1).collect { list.scrollToItem(0) }
    }
    LazyColumn(
        state = list,
        modifier = modifier,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        items(groups, key = { it.section }) { group ->
            SectionGroup(label = group.section) {
                group.matches.forEach { match ->
                    ResultRow(
                        match = match,
                        section = group.section,
                        tile = tiles[match.id],
                        onClick = { onChoose(match.id) },
                    )
                }
            }
        }
    }
}

/** A setting that matches: its own tile and words, where it is when that isn't here, and the word that found it. */
@Composable
private fun ResultRow(
    match: SettingMatch,
    section: String,
    tile: IndexedSetting?,
    onClick: () -> Unit,
) {
    SettingRowFrame(
        icon = tile?.icon,
        accent = tile?.accent ?: MaterialTheme.colorScheme.primary,
        danger = match.id == SettingId.SIGN_OUT,
        onClick = onClick,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(ResultLineGap)) {
            Text(
                text = emphasise(match.title, match.titleEmphasis.map { it.start until it.end }),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            match.description?.let { description ->
                Text(
                    text = emphasise(description, match.descriptionEmphasis.map { it.start until it.end }),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val path = shownPath(match.path, match.title, section)
            if (path.isNotEmpty()) {
                val spoken = path.joinToString(", ")
                Text(
                    text = path.joinToString(" › "),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { contentDescription = spoken },
                )
            }
            match.matchedKeyword?.let { keyword ->
                Text(
                    text = stringResource(Res.string.settings_search_matched_keyword, keyword),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * What a result says of the way to its row. A group that is one setting has that setting's name, which the result
 * already shows; and a way that is only the [section] is the heading the result stands under.
 */
internal fun shownPath(
    path: List<String>,
    title: String,
    section: String,
): List<String> {
    val way = if (path.lastOrNull() == title) path.dropLast(1) else path
    return if (way.singleOrNull() == section) [] else way
}

/**
 * Says what the words found: nothing else tells a screen reader that typing did something. It is there, silent, from
 * the moment the search opens, as Android speaks a live region when it changes and not when it appears.
 */
@Composable
private fun Announcement(results: SettingsSearchUiState) {
    val spoken = results.spoken()
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = spoken
        },
    )
}

@Composable
private fun SettingsSearchUiState.spoken(): String =
    when (this) {
        SettingsSearchUiState.Idle -> {
            ""
        }

        is SettingsSearchUiState.NoMatches -> {
            stringResource(Res.string.settings_search_no_matches, query)
        }

        SettingsSearchUiState.Waiting -> {
            stringResource(Res.string.settings_search_waiting_title)
        }

        is SettingsSearchUiState.Results -> {
            if (count == 1) {
                stringResource(Res.string.settings_search_result_count_one)
            } else {
                stringResource(Res.string.settings_search_result_count, count)
            }
        }
    }

/** Material's search field height and docked width (m3.material.io/components/search/specs). */
private val FieldHeight = 56.dp
private val DockedWidth = 720.dp

private val PanelCorner = 28.dp
private val PanelElevation = 6.dp
private val ResultLineGap = 3.dp

/** Material's scrim (m3.material.io/styles/color/roles). */
private const val SCRIM_ALPHA = 0.32f
