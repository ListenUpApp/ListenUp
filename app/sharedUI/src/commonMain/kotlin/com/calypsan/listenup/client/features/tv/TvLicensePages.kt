package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.features.settings.LicenseRow
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.licenses_text_unavailable
import listenup.composeapp.generated.resources.settings_open_source_licenses
import org.jetbrains.compose.resources.stringResource

/** Everything the app is built with. OK opens a licence, and Back from it returns to where they were. */
@Composable
internal fun TvLicensesPage(
    licenses: List<LicenseRow>,
    frame: TvPageFrame,
    open: (LicenseRow) -> Unit,
) {
    PlatformBackHandler(enabled = !frame.isCovered, onBack = frame.leave)
    var at by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TvHeader(
            header = TvPageHeader(title = stringResource(Res.string.settings_open_source_licenses)),
            places = rememberTvPlaces(),
            playing = null,
        )
        // Laid out anew once nothing lies over it, which gives the focus back.
        if (licenses.isEmpty() || frame.isCovered) return@Column
        Box(Modifier.weight(1f).padding(top = 14.dp, end = TvEdge, start = TvEdge)) {
            LongList(count = licenses.size, start = at.coerceAtMost(licenses.lastIndex)) { index, modifier ->
                val license = licenses[index]
                TvListRow(
                    text = license.name,
                    onClick = { open(license) },
                    end = license.spdxId,
                    resting = MaterialTheme.colorScheme.surface,
                    maxLines = 1,
                    modifier = modifier.onFocusChanged { if (it.isFocused) at = index },
                )
            }
        }
    }
}

/** One licence, in full. Up and Down go through it. */
@Composable
internal fun TvLicensePage(
    license: LicenseRow,
    frame: TvPageFrame,
) {
    PlatformBackHandler(enabled = !frame.isCovered, onBack = frame.leave)
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val text = remember { FocusRequester() }
    LaunchedEffect(frame.isCovered) { if (!frame.isCovered) text.requestFocus() }
    Column(Modifier.fillMaxSize()) {
        TvHeader(
            header = TvPageHeader(title = license.name, under = license.version.ifBlank { null }),
            places = rememberTvPlaces(),
            playing = null,
        )
        Column(
            Modifier
                .weight(1f)
                .padding(top = 14.dp)
                .focusRequester(text)
                .onPreviewKeyEvent { event ->
                    val by =
                        when (event.key) {
                            Key.DirectionDown -> scroll.viewportSize / 2
                            Key.DirectionUp -> -scroll.viewportSize / 2
                            else -> 0
                        }
                    if (by != 0 && event.type == KeyEventType.KeyDown) {
                        scope.launch { scroll.animateScrollTo(scroll.value + by) }
                    }
                    by != 0
                }.focusable()
                .verticalScroll(scroll),
        ) {
            Text(
                text = license.licenseText?.ifBlank { null } ?: stringResource(Res.string.licenses_text_unavailable),
                style = TvText.body,
                modifier = Modifier.padding(start = TvEdge, end = TvEdge, bottom = 27.dp).widthIn(max = 720.dp),
            )
        }
    }
}
