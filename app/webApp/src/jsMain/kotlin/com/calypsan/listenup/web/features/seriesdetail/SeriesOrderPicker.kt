package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.NodeHolder
import com.calypsan.listenup.web.design.RovingAxis
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.rovingTarget
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

/**
 * Every order the page can be read in, as one listbox: the built-in two, the page's own, then those of each series
 * above it. A long list gets a search field.
 *
 * Opens with focus on the order showing. The arrows, Home and End walk the orders across groups without picking one,
 * because picking follows it on every device; Enter, Space or a click picks.
 */
@Composable
internal fun SeriesOrderPicker(
    state: SeriesDetailUiState.Ready,
    onPick: (SeriesOrderChoiceUi) -> Unit,
    onNew: () -> Unit,
    onEdit: (orderId: String, seriesId: String) -> Unit,
) {
    val groups = orderGroups(state)
    var query by remember { mutableStateOf("") }
    val matches = groups.matching(query.trim())
    val list = remember { NodeHolder() }
    val selectedIndex = matches.flatMap { it.rows }.indexOfFirst { it.choice == state.order.selected }
    val tabStop = selectedIndex.coerceAtLeast(0)

    LaunchedEffect(Unit) { list.focusOption(tabStop) }

    if (state.order.groups.sumOf { it.options.size } > MOST_WITHOUT_SEARCH) {
        OrderSearch(
            orderCount = groups.sumOf { it.rows.size },
            query = query,
            hasMatches = matches.isNotEmpty(),
            onQuery = { query = it },
            onEnterList = { list.focusOption(0) },
        )
    }
    if (matches.isNotEmpty()) {
        Div(attrs = {
            classes("sd-ord-list")
            attr("role", "listbox")
            attr(ATTR_ARIA_LABEL, "Reading order")
            ref { element ->
                list.element = element
                onDispose { list.element = null }
            }
        }) {
            val optionCount = matches.sumOf { it.rows.size }
            var index = 0
            matches.forEach { group ->
                val first = index
                index += group.rows.size
                OrderOptionGroup(group.label) {
                    group.rows.forEachIndexed { offset, row ->
                        OrderOption(
                            row = row,
                            isSelected = row.choice == state.order.selected,
                            isTabStop = first + offset == tabStop,
                            onKey = { key -> rovingTarget(key, first + offset, optionCount, RovingAxis.Vertical) },
                            onFocusOption = list::focusOption,
                            onPick = { onPick(row.choice) },
                        )
                    }
                }
            }
        }
    }
    if (state.order.groups.any { !it.isOwn }) {
        P(attrs = { classes("sd-ord-note") }) {
            Text("Choosing an order here changes ${state.seriesName}, not the series above it.")
        }
    }
    OrderMakingRows(state, matches.flatMap { it.rows }.map { it.choice }.toSet(), onNew, onEdit)
}

/** Filters the orders by name. ArrowDown steps from the field into the list. */
@Composable
private fun OrderSearch(
    orderCount: Int,
    query: String,
    hasMatches: Boolean,
    onQuery: (String) -> Unit,
    onEnterList: () -> Unit,
) {
    val prompt = "Search $orderCount orders"
    Div(attrs = { classes("f-wrap") }) {
        Div(attrs = { classes("f-box") }) {
            Icon(WebIcon.Search, size = SEARCH_ICON_SIZE, attrs = { classes("f-ico") })
            Input(type = InputType.Search) {
                classes("f-input")
                value(query)
                attr("placeholder", prompt)
                attr(ATTR_ARIA_LABEL, prompt)
                attr("autocomplete", "off")
                attr("spellcheck", "false")
                onInput { event -> onQuery(event.value) }
                onKeyDown { event ->
                    if (event.key == "ArrowDown") {
                        event.preventDefault()
                        onEnterList()
                    }
                }
            }
        }
        // Here before there is anything to say, so a screen reader hears it when there is.
        Div(attrs = { attr("role", "status") }) {
            if (!hasMatches) P(attrs = { classes("sd-ord-note") }) { Text("No orders match that search.") }
        }
    }
}

@Composable
private fun OrderOptionGroup(
    label: String,
    options: @Composable () -> Unit,
) {
    Div(attrs = {
        classes("sd-ord-group")
        attr("role", "group")
        attr(ATTR_ARIA_LABEL, label)
    }) {
        // The group's name already says it; this is for the eye.
        Span(attrs = {
            classes("menu-h")
            attr("aria-hidden", "true")
        }) { Text(label) }
        options()
    }
}

@Composable
private fun OrderOption(
    row: OrderRow,
    isSelected: Boolean,
    isTabStop: Boolean,
    onKey: (String) -> Int?,
    onFocusOption: (Int) -> Unit,
    onPick: () -> Unit,
) {
    Button(attrs = {
        classes("sd-ord-opt")
        attr("type", "button")
        attr("role", "option")
        attr("aria-selected", isSelected.toString())
        attr(ATTR_ARIA_LABEL, "${row.name}, ${row.detail}")
        tabIndex(if (isTabStop) 0 else -1)
        onKeyDown { event ->
            onKey(event.key)?.let { next ->
                event.preventDefault()
                onFocusOption(next)
            }
        }
        onClick { onPick() }
    }) {
        Span(attrs = { classes("sd-ord-check") }) {
            if (isSelected) Icon(WebIcon.Check, size = CHECK_ICON_SIZE)
        }
        Span(attrs = { classes("sd-ord-text") }) {
            Span(attrs = { classes("sd-ord-name") }) { Text(row.name) }
            Span(attrs = { classes("sd-ord-detail") }) { Text(row.detail) }
        }
    }
}

private fun NodeHolder.focusOption(index: Int) {
    (element?.querySelectorAll("[role=option]")?.item(index) as? HTMLElement)?.focus()
}

/** Most user-made orders the picker lists before it offers a search. */
private const val MOST_WITHOUT_SEARCH = 8

private const val ATTR_ARIA_LABEL = "aria-label"

private const val SEARCH_ICON_SIZE = 18

private const val CHECK_ICON_SIZE = 18
