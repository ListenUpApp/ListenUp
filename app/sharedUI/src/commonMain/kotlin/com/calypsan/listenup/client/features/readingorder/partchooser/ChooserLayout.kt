package com.calypsan.listenup.client.features.readingorder.partchooser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isLargeFontScale

/** How many items [ChooserLayout] puts in its list before the caller's own. */
internal const val CHOOSER_HEADERS = 1

/**
 * A page that chooses from a long list. What has been chosen stays in reach of the thumb under the list; on a wide
 * window it has a pane of its own beside it. At a large font only [finish] stays put, and the rest scrolls with the
 * list, which would have no room otherwise.
 *
 * @param above what stands over the list: a name to type.
 * @param controls what the choice is, under the list.
 * @param finish the last thing under those: the button.
 */
@Composable
internal fun ChooserLayout(
    list: LazyListState,
    topBar: @Composable () -> Unit,
    above: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    finish: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val isWide =
        currentWindowAdaptiveInfoV2().windowSizeClass.isWidthAtLeastBreakpoint(
            WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
        )
    val allScrolls = !isWide && isLargeFontScale()
    ListenUpScaffold(topBar = topBar) { padding ->
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        val page =
            Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal))
                .consumeWindowInsets(bottom)
                .imePadding()
        val rows = @Composable { modifier: Modifier ->
            LazyColumn(state = list, modifier = modifier, contentPadding = PaddingValues(vertical = Spacing.sm)) {
                // Always there, so that a chapter keeps its place in the list whatever the layout.
                item(key = HEADER_KEY, contentType = HEADER_KEY) {
                    if (allScrolls) {
                        ChooserStack(Modifier.padding(bottom = Spacing.md)) {
                            above()
                            controls()
                        }
                    }
                }
                content()
            }
        }
        if (isWide) {
            Row(
                modifier = page.padding(horizontal = Spacing.screenMargin).padding(bottom),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
            ) {
                ChooserStack(
                    Modifier
                        .weight(CHOICE_SHARE)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = Spacing.sm),
                ) {
                    above()
                    controls()
                    finish()
                }
                rows(Modifier.weight(1f - CHOICE_SHARE).fillMaxHeight())
            }
        } else {
            Column(page) {
                if (!allScrolls) Box(Modifier.padding(horizontal = Spacing.lg)) { above() }
                rows(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.lg))
                ChooserStack(
                    Modifier
                        .clip(DockShape)
                        // Down to the edge of the screen, under the system's own bar.
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(bottom)
                        .padding(horizontal = Spacing.lg, vertical = Spacing.md),
                ) {
                    if (!allScrolls) controls()
                    finish()
                }
            }
        }
    }
}

@Composable
private fun ChooserStack(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.md)) { content() }
}

private val DockShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/** How much of a wide window the choice takes; the list has the rest. */
private const val CHOICE_SHARE = 0.4f
private const val HEADER_KEY = "header"
