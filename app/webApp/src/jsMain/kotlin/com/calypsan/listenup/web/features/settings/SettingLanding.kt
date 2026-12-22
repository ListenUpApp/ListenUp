package com.calypsan.listenup.web.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.web.design.Landing
import com.calypsan.listenup.web.design.LandingRow
import com.calypsan.listenup.web.nav.Route
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.SETTING_QUERY_KEY
import org.jetbrains.compose.web.dom.Div

/**
 * The landing `?setting=` asks this page for, if it does.
 *
 * The word leaves the address as soon as it is read, so the history entry is the plain page: Back to it, or a reload,
 * opens the page and lights nothing. The landing itself lasts as long as the page does, and lights once.
 */
@Composable
internal fun rememberSettingLanding(
    route: Route,
    router: Router,
): Landing? {
    val page = route.segments.joinToString("/")
    var landing by remember(page) { mutableStateOf<Landing?>(null) }
    LaunchedEffect(route) {
        val asked = route.query[SETTING_QUERY_KEY] ?: return@LaunchedEffect
        landing = SettingId.fromAnchor(asked)?.let { id -> settingTitle(id)?.let { Landing(id.anchor, name = it) } }
        router.replace(Route(route.segments, route.query - SETTING_QUERY_KEY))
    }
    return landing
}

/**
 * The row of setting [id], which Search in Settings can land on; [rowClasses] as [LandingRow] takes them. A row with
 * no setting behind it (a notification type this build cannot place) is only its element.
 */
@Composable
internal fun SettingRow(
    id: SettingId?,
    vararg rowClasses: String,
    content: @Composable () -> Unit,
) {
    if (id == null) {
        Div(attrs = { classes(*rowClasses) }) { content() }
    } else {
        LandingRow(id.anchor, *rowClasses) { content() }
    }
}
