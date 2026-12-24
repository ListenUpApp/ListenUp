package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.components.SegmentedGroup
import com.calypsan.listenup.client.design.components.SettingNavigationRow
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.presentation.history.BookListeningViewModel
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.history_your_listening
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** A book page's way into the listener's own history with it. No row for a book they never listened to. */
@Composable
fun BookListeningRow(
    bookId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BookListeningViewModel =
        koinViewModel(key = "book-listening-$bookId", parameters = { parametersOf(bookId) }),
) {
    val totals by viewModel.totals.collectAsStateWithLifecycle()
    totals?.let { YourListeningRow(totals = it, onClick = onClick, modifier = modifier) }
}

/** "Your listening" over "14 sittings · 7h 55m". */
@Composable
internal fun YourListeningRow(
    totals: ListeningTotals,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SegmentedGroup(modifier) {
        SettingNavigationRow(
            title = stringResource(Res.string.history_your_listening),
            subtitle = totalsText(totals),
            icon = ListenUpIcons.History,
            onClick = onClick,
        )
    }
}
