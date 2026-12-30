package com.calypsan.listenup.client.features.readingorder.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.AdaptiveSheet
import com.calypsan.listenup.client.design.components.DISABLED_CONTENT_ALPHA
import com.calypsan.listenup.client.design.components.ExplainedName
import com.calypsan.listenup.client.design.components.ExplainedOption
import com.calypsan.listenup.client.design.components.ExpressiveCheckbox
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpSearchField
import com.calypsan.listenup.client.design.components.UnavailableReason
import com.calypsan.listenup.client.design.components.reason
import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import com.calypsan.listenup.client.design.components.rememberOverlayErrors
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isLargeFontScale
import com.calypsan.listenup.client.design.util.isSheetTooShortForFixedParts
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.features.readingorder.ReadingOrderEditorActions
import com.calypsan.listenup.client.features.seriesdetail.components.META_SEPARATOR
import com.calypsan.listenup.client.features.seriesdetail.components.SERIES_PATH_SEPARATOR
import com.calypsan.listenup.client.presentation.readingorder.AddBooksGroupUi
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.RestOfLibraryUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_add
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.import_change
import listenup.composeapp.generated.resources.part_chooser_parts_title
import listenup.composeapp.generated.resources.player_mini_whole_book
import listenup.composeapp.generated.resources.search_search_your_library
import listenup.composeapp.generated.resources.series_also_in
import listenup.composeapp.generated.resources.series_book_sequence
import listenup.composeapp.generated.resources.series_order_add_books
import listenup.composeapp.generated.resources.series_order_add_count
import listenup.composeapp.generated.resources.series_order_add_count_one
import listenup.composeapp.generated.resources.series_order_add_from_rest
import listenup.composeapp.generated.resources.series_order_add_mixed
import listenup.composeapp.generated.resources.series_order_add_no_matches
import listenup.composeapp.generated.resources.series_order_add_parts
import listenup.composeapp.generated.resources.series_order_add_parts_one
import listenup.composeapp.generated.resources.series_order_already_in
import listenup.composeapp.generated.resources.series_order_choose_parts
import listenup.composeapp.generated.resources.series_order_from
import listenup.composeapp.generated.resources.series_order_how_much_a11y
import listenup.composeapp.generated.resources.series_order_part_count
import listenup.composeapp.generated.resources.series_order_part_count_one
import listenup.composeapp.generated.resources.series_order_will_be_added
import listenup.composeapp.generated.resources.server_support_learn_more
import listenup.composeapp.generated.resources.server_support_outside_books
import org.jetbrains.compose.resources.stringResource

/**
 * Chooses books for an order: out of its series and everything under it, grouped as the series page groups them, and by
 * searching out of the rest of the library. The ones it holds already are ticked and say where. The sheet closes when
 * the editor hears that the books are in.
 *
 * @param list where the books are scrolled to. The caller keeps it while the sheet makes way for another page.
 */
@Composable
internal fun AddBooksSheet(
    state: AddBooksUiState,
    actions: ReadingOrderEditorActions,
    onDismiss: () -> Unit,
    list: LazyListState = rememberLazyListState(),
) {
    val errors = rememberOverlayErrors()
    AdaptiveSheet(
        title = stringResource(Res.string.series_order_add_books),
        onDismiss = onDismiss,
        scrollable = false,
        errors = errors,
    ) { _ ->
        when (state) {
            is AddBooksUiState.Loading -> {
                Box(Modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
                    ListenUpLoadingIndicator()
                }
            }

            is AddBooksUiState.Ready -> {
                WithPartsExplained(state) { parts, explainOutside ->
                    BookPicker(
                        state = state,
                        list = list,
                        parts = parts,
                        explainOutside = explainOutside,
                        actions = actions,
                        onAdd = {
                            errors.clear()
                            actions.onAddSelectedBooks()
                        },
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }
}

/** Whether parts of books can go in, and what says why not. */
private data class PartsOffer(
    val support: FeatureAvailability,
    val explain: (() -> Unit)?,
)

/**
 * Explains, over the sheet, what the connected server can't take yet. Hosted here, not in the rows: one that the search
 * takes away would take its explanation with it.
 */
@Composable
private fun WithPartsExplained(
    state: AddBooksUiState.Ready,
    content: @Composable (parts: PartsOffer, explainOutside: (() -> Unit)?) -> Unit,
) {
    val outside = state.restOfLibrary?.support ?: FeatureAvailability.Available
    ExplainedOption(ExplainedName.AddingBookParts, state.partsSupport) { explainParts ->
        ExplainedOption(ExplainedName.AddingOutsideBooks, outside) { explainOutside ->
            content(PartsOffer(state.partsSupport, explainParts), explainOutside)
        }
    }
}

/** Search, the books, and the buttons. Where there is no room to hold two of them still, all three scroll. */
@Composable
private fun ColumnScope.BookPicker(
    state: AddBooksUiState.Ready,
    list: LazyListState,
    parts: PartsOffer,
    explainOutside: (() -> Unit)?,
    actions: ReadingOrderEditorActions,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val query = rememberForwardingTextFieldState(state.query, onEdited = actions.onChangeBookQuery)
    val search = @Composable {
        ListenUpSearchField(
            state = query,
            onSubmit = {},
            placeholder = stringResource(Res.string.search_search_your_library),
            clearable = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.md),
        )
    }
    val buttons = @Composable {
        PickerButtons(
            label = addLabel(count = state.selectedCount, parts = state.selectedParts),
            canAdd = state.selectedCount > 0,
            onAdd = onAdd,
            onCancel = onDismiss,
        )
    }
    val allScrolls = isSheetTooShortForFixedParts()

    if (!allScrolls) search()
    LazyColumn(state = list, modifier = Modifier.weight(1f, fill = false).fillMaxWidth()) {
        if (allScrolls) item(key = "search", contentType = "search") { search() }
        seriesBooks(state, parts, actions)
        state.restOfLibrary?.let { rest ->
            restOfLibrary(rest = rest, parts = parts, explainOutside = explainOutside, actions = actions)
        }
        if (allScrolls) item(key = "buttons", contentType = "buttons") { buttons() }
    }
    if (!allScrolls) buttons()
}

/** The books of the order's series. A search says when it finds none of them, for they are only half of the answer. */
private fun LazyListScope.seriesBooks(
    state: AddBooksUiState.Ready,
    parts: PartsOffer,
    actions: ReadingOrderEditorActions,
) {
    state.groups.forEach { group ->
        bookGroup(group = group, seriesName = state.seriesName, parts = parts, actions = actions)
    }
    if (state.groups.isEmpty() && state.query.isNotBlank()) {
        item(key = "group:none", contentType = "group") { FromSeriesHeading(state.seriesName) }
        item(key = "no-matches", contentType = "note") { NoMatches() }
    }
}

/**
 * The books from outside the series, which only a search brings up: the library is too long a list to go through. Where
 * the server takes none, the reason stands in their place.
 */
private fun LazyListScope.restOfLibrary(
    rest: RestOfLibraryUi,
    parts: PartsOffer,
    explainOutside: (() -> Unit)?,
    actions: ReadingOrderEditorActions,
) {
    item(key = "rest", contentType = "group") {
        PickerHeading(stringResource(Res.string.series_order_add_from_rest))
    }
    if (!rest.support.isAvailable) {
        item(key = "rest-reason", contentType = "reason") {
            NoGuests(rest.support, onExplain = { explainOutside?.invoke() })
        }
        return
    }
    if (rest.books.isEmpty()) item(key = "rest-none", contentType = "note") { NoMatches() }
    items(rest.books, key = { "rest/${it.book.id.value}" }, contentType = { "book" }) { book ->
        AddableBook(book = book, detail = book.guestDetail(), parts = parts, actions = actions)
    }
}

private fun LazyListScope.bookGroup(
    group: AddBooksGroupUi,
    seriesName: String,
    parts: PartsOffer,
    actions: ReadingOrderEditorActions,
) {
    item(key = "group:${group.key}", contentType = "group") {
        if (group.path.isEmpty()) FromSeriesHeading(seriesName) else GroupHeading(group)
    }
    // A book in two of the series is listed under both.
    items(group.books, key = { "${group.key}/${it.book.id.value}" }, contentType = { "book" }) { book ->
        AddableBook(book = book, detail = book.detail(), parts = parts, actions = actions)
    }
}

/** A book to tick, and once it is, how much of it goes in. */
@Composable
private fun AddableBook(
    book: AddableBookUi,
    detail: String,
    parts: PartsOffer,
    actions: ReadingOrderEditorActions,
) {
    val id = book.book.id.value
    Column {
        BookRow(book = book, detail = detail, onToggle = { actions.onToggleBook(id) })
        if (book.hasParts && (book.isSelected || !book.isSelectable)) {
            HowMuch(
                book = book,
                parts = parts,
                onWhole = { actions.onChooseWholeBook(id) },
                onParts = { actions.onPartChooser(PartChooserEvent.OpenForBook(id)) },
            )
        }
    }
}

/** "From Cosmere", over the books of the order's series. */
@Composable
private fun FromSeriesHeading(seriesName: String) {
    PickerHeading(stringResource(Res.string.series_order_from, seriesName))
}

/** "Mistborn › Mistborn Era 1", or "Also in Cosmere". */
@Composable
private fun GroupHeading(group: AddBooksGroupUi) {
    PickerHeading(
        if (group.isAlsoIn) {
            stringResource(Res.string.series_also_in, group.path.last())
        } else {
            group.path.joinToString(SERIES_PATH_SEPARATOR)
        },
    )
}

@Composable
private fun PickerHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.xs).semantics { heading() },
    )
}

@Composable
private fun BookRow(
    book: AddableBookUi,
    detail: String,
    onToggle: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val isTicked = book.isSelected || !book.isSelectable
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .toggleable(value = isTicked, enabled = book.isSelectable, role = Role.Checkbox) { isChosen ->
                    haptics.toggle(isChosen)
                    onToggle()
                }.heightIn(min = ROW_HEIGHT)
                .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        // The row is the checkbox; this is its picture.
        ExpressiveCheckbox(
            checked = isTicked,
            modifier = Modifier.alpha(if (book.isSelectable) 1f else UNAVAILABLE_ALPHA),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.book.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** "Already in the order · 2", "Book 3.5 · will be added at the end", "Will be added at the end", or nothing. */
@Composable
private fun AddableBookUi.detail(): String {
    numberInOrder?.let { return stringResource(Res.string.series_order_already_in, it) }
    return listOfNotNull(
        sequence?.let { stringResource(Res.string.series_book_sequence, it) },
        if (isSelected) stringResource(Res.string.series_order_will_be_added) else null,
    ).joinToString(META_SEPARATOR).replaceFirstChar { it.uppercase() }
}

/** Whether the whole book goes in, or parts of it. One that is in the order already can only go in again in parts. */
@Composable
private fun HowMuch(
    book: AddableBookUi,
    parts: PartsOffer,
    onWhole: () -> Unit,
    onParts: () -> Unit,
) {
    val howMuch = stringResource(Res.string.series_order_how_much_a11y)
    val hasChosenParts = book.partNames.isNotEmpty()
    Column(
        Modifier.padding(start = OPTIONS_INDENT).selectableGroup().semantics { contentDescription = howMuch },
    ) {
        if (book.isSelectable) {
            HowMuchOption(
                label = stringResource(Res.string.player_mini_whole_book),
                isSelected = !hasChosenParts,
                onClick = onWhole,
            )
        }
        if (!parts.support.isAvailable) {
            UnavailableParts(parts)
            return@Column
        }
        HowMuchOption(
            label =
                when (book.partNames.size) {
                    0 -> stringResource(Res.string.series_order_choose_parts)
                    1 -> stringResource(Res.string.series_order_part_count_one)
                    else -> stringResource(Res.string.series_order_part_count, book.partNames.size)
                },
            isSelected = hasChosenParts,
            detail = if (hasChosenParts) book.partNames.joinToString() else null,
            change = if (hasChosenParts) stringResource(Res.string.import_change) else null,
            onClick = onParts,
        )
    }
}

/** "Choose parts", faded, over what the server needs for it. A tap explains. */
@Composable
private fun UnavailableParts(parts: PartsOffer) {
    val haptics = LocalHaptics.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClickLabel = stringResource(Res.string.server_support_learn_more), role = Role.Button) {
                    haptics.press()
                    parts.explain?.invoke()
                }.heightIn(min = MinTouchTarget)
                .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        RadioButton(selected = false, onClick = null, modifier = Modifier.alpha(DISABLED_CONTENT_ALPHA))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.part_chooser_parts_title),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.alpha(DISABLED_CONTENT_ALPHA),
            )
            UnavailableReason(parts.support)
        }
    }
}

/** What the server needs before it takes books from outside the series. A tap explains. */
@Composable
private fun NoGuests(
    support: FeatureAvailability,
    onExplain: () -> Unit,
) {
    val haptics = LocalHaptics.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClickLabel = stringResource(Res.string.server_support_learn_more), role = Role.Button) {
                    haptics.press()
                    onExplain()
                }.heightIn(min = ROW_HEIGHT)
                .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Icon(ListenUpIcons.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(text = support.reason().orEmpty(), style = MaterialTheme.typography.bodyLarge)
            if (support is FeatureAvailability.NeedsNewerServer) {
                Text(
                    text = stringResource(Res.string.server_support_outside_books),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** @param change the word for choosing again, on an option that opens something. */
@Composable
private fun HowMuchOption(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    detail: String? = null,
    change: String? = null,
) {
    val haptics = LocalHaptics.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .selectable(selected = isSelected, role = Role.RadioButton) {
                    haptics.selectionTick()
                    onClick()
                }.semantics { change?.let { onClick(label = it, action = null) } }
                .heightIn(min = MinTouchTarget)
                .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        // The row is the radio button; this is its picture.
        RadioButton(selected = isSelected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (change != null) {
            Text(
                text = change,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                // Said as what a tap does.
                modifier = Modifier.clearAndSetSemantics {}.padding(end = Spacing.sm),
            )
        }
    }
}

/** "Add" while nothing is chosen; then "Add 3 books", "Add 2 parts", or "Add 3 to the order" for some of each. */
@Composable
private fun addLabel(
    count: Int,
    parts: Int,
): String =
    when {
        count == 0 -> stringResource(Res.string.common_add)
        parts == 0 && count == 1 -> stringResource(Res.string.series_order_add_count_one)
        parts == 0 -> stringResource(Res.string.series_order_add_count, count)
        parts < count -> stringResource(Res.string.series_order_add_mixed, count)
        count == 1 -> stringResource(Res.string.series_order_add_parts_one)
        else -> stringResource(Res.string.series_order_add_parts, count)
    }

/** "Ann Radcliffe · 16h 2m": a book from outside the series is known by who wrote it. */
@Composable
private fun AddableBookUi.guestDetail(): String {
    numberInOrder?.let { return stringResource(Res.string.series_order_already_in, it) }
    val authors = book.authors.joinToString { it.name }
    return [authors, book.formatDuration()].filter { it.isNotEmpty() }.joinToString(META_SEPARATOR)
}

@Composable
private fun NoMatches() {
    Text(
        text = stringResource(Res.string.series_order_add_no_matches),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = Spacing.lg).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Cancel beside the wider "Add 3 books", or under it at a large font. */
@Composable
private fun PickerButtons(
    label: String,
    canAdd: Boolean,
    onAdd: () -> Unit,
    onCancel: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val cancel = {
        haptics.press()
        onCancel()
    }
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (isLargeFontScale()) {
            ListenUpButton(
                text = label,
                onClick = onAdd,
                enabled = canAdd,
                modifier = Modifier.padding(top = Spacing.md),
            )
            TextButton(onClick = cancel, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.common_cancel))
            }
        } else {
            Row(
                modifier = Modifier.padding(top = Spacing.md),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = cancel, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.common_cancel))
                }
                ListenUpButton(
                    text = label,
                    onClick = onAdd,
                    enabled = canAdd,
                    modifier = Modifier.weight(2f),
                )
            }
        }
    }
}

private val ROW_HEIGHT = 56.dp

/** Under the book's title, past its checkbox. */
private val OPTIONS_INDENT = 36.dp
private const val UNAVAILABLE_ALPHA = 0.6f
