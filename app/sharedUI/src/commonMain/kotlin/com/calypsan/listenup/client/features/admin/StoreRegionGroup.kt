package com.calypsan.listenup.client.features.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.calypsan.listenup.api.metadata.MetadataLocale
import com.calypsan.listenup.client.design.components.UnavailableControl
import com.calypsan.listenup.client.design.components.landingInk
import com.calypsan.listenup.client.design.components.SectionGroup
import com.calypsan.listenup.client.design.components.SectionSegment
import com.calypsan.listenup.client.design.components.unavailableFieldColors
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.admin_store_region_hint
import listenup.composeapp.generated.resources.admin_store_region_title
import org.jetbrains.compose.resources.stringResource

/** Test tag for the store menu's anchor field. */
internal const val STORE_REGION_FIELD_TAG = "admin_store_region_field"

/**
 * Admin → Store region: the Audible store this library's match searches start in. One exposed dropdown
 * (an M3 menu anchored to a read-only field — one control, not ten pills), saved the moment a store is
 * chosen. Each search can still pick another store for itself.
 *
 * @param availability Whether the server can keep the store. While it can't, the field is grayed with the reason
 *   under it, and a tap explains.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoreRegionGroup(
    region: String,
    onRegionChange: (String) -> Unit,
    availability: FeatureAvailability = FeatureAvailability.Available,
) {
    val haptics = LocalHaptics.current
    var expanded by remember { mutableStateOf(false) }
    val selected = MetadataLocale.SUPPORTED.firstOrNull { it.region == region } ?: MetadataLocale(region)
    val title = stringResource(Res.string.admin_store_region_title)

    SectionGroup(label = title) {
        SectionSegment(anchor = SettingId.STORE_REGION, landingLabel = title) {
            if (!availability.isAvailable) {
                UnavailableStoreRegion(title = title, store = selected.displayName, availability = availability)
                return@SectionSegment
            }
            Column(
                modifier = Modifier.padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(
                        value = selected.displayName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(title) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                        shape = MaterialTheme.shapes.medium,
                        singleLine = true,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                                .testTag(STORE_REGION_FIELD_TAG),
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        MetadataLocale.SUPPORTED.forEach { locale ->
                            val isSelected = locale.region == selected.region
                            DropdownMenuItem(
                                text = { Text(locale.displayName) },
                                leadingIcon =
                                    if (isSelected) {
                                        { Icon(ListenUpIcons.CheckFilled, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                onClick = {
                                    haptics.selectionTick()
                                    expanded = false
                                    if (!isSelected) onRegionChange(locale.region)
                                },
                                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(Res.string.admin_store_region_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = landingInk(resting = MaterialTheme.colorScheme.onSurfaceVariant),
                )
            }
        }
    }
}

/** The store as the server has it, in a field that can't be opened, over the reason. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnavailableStoreRegion(
    title: String,
    store: String,
    availability: FeatureAvailability,
) {
    UnavailableControl(
        name = title,
        availability = availability,
        value = store,
        modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
    ) {
        OutlinedTextField(
            value = store,
            onValueChange = {},
            enabled = false,
            readOnly = true,
            label = { Text(title) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = false) },
            colors = unavailableFieldColors(),
            shape = MaterialTheme.shapes.medium,
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(STORE_REGION_FIELD_TAG),
        )
    }
}
