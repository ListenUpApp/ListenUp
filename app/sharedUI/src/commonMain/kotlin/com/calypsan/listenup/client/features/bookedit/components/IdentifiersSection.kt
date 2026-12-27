package com.calypsan.listenup.client.features.bookedit.components

import com.calypsan.listenup.client.design.components.CheckboxRow
import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ListenUpTextField
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_edit_abridged
import listenup.composeapp.generated.resources.book_edit_shortened_version_of_the_original
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import listenup.composeapp.generated.resources.book_edit_isbn
import listenup.composeapp.generated.resources.book_edit_asin

/**
 * Identifiers section: ISBN, ASIN, and the Abridged checkbox.
 */
@Composable
fun IdentifiersSection(
    isbn: String,
    asin: String,
    abridged: Boolean,
    onIsbnChange: (String) -> Unit,
    onAsinChange: (String) -> Unit,
    onAbridgedChange: (Boolean) -> Unit,
) {
    val isbnState = rememberForwardingTextFieldState(isbn, onEdited = onIsbnChange)
    val asinState = rememberForwardingTextFieldState(asin, onEdited = onAsinChange)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            ListenUpTextField(
                state = isbnState,
                label = stringResource(Res.string.book_edit_isbn),
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            )

            ListenUpTextField(
                state = asinState,
                label = stringResource(Res.string.book_edit_asin),
                modifier = Modifier.weight(1f),
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        capitalization = KeyboardCapitalization.Characters,
                    ),
            )
        }

        CheckboxRow(
            label = stringResource(Res.string.book_edit_abridged),
            checked = abridged,
            onCheckedChange = onAbridgedChange,
            supportingText = stringResource(Res.string.book_edit_shortened_version_of_the_original),
        )
    }
}
