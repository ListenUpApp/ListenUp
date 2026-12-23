package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.theme.Spacing

/**
 * A bottom sheet whose content brings its own heading, such as a book's cover and title. A panel that is named by a
 * title is an [AdaptiveSheet]. Its look is the same: `surfaceContainerLow`, 28dp top corners and a drag handle
 * (m3.material.io/components/bottom-sheets/guidelines), scrolling when it is taller than the screen.
 *
 * @param label what a screen reader says as the sheet opens.
 * @param onDismiss the scrim was tapped, the sheet was dragged down, or Back was pressed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContentSheet(
    label: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    CountAsOpenOverlay()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { paneTitle = label },
        sheetState =
            rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        shape = BottomSheetDefaults.ExpandedShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = Spacing.screenMargin, end = Spacing.screenMargin, bottom = Spacing.lg),
            content = content,
        )
    }
}
