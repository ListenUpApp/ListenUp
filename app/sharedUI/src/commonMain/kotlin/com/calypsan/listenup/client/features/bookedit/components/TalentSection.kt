package com.calypsan.listenup.client.features.bookedit.components

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.input.clearText
import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import com.calypsan.listenup.client.design.compactTouchTarget
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.MIN_SEARCH_QUERY_LENGTH
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.AutocompleteEmptyResultsHint
import com.calypsan.listenup.client.design.components.AutocompleteResultItem
import com.calypsan.listenup.client.design.components.ListenUpAutocompleteField
import com.calypsan.listenup.client.design.components.ListenUpDestructiveDialog
import com.calypsan.listenup.client.domain.model.ContributorSearchResult
import com.calypsan.listenup.client.presentation.bookedit.ContributorRole
import com.calypsan.listenup.client.presentation.bookedit.EditableContributor
import com.calypsan.listenup.client.presentation.bookedit.displayName
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_remove
import listenup.composeapp.generated.resources.common_remove_name
import listenup.composeapp.generated.resources.book_edit_add_role
import listenup.composeapp.generated.resources.book_edit_remove_role_section
import listenup.composeapp.generated.resources.book_edit_role_plural
import listenup.composeapp.generated.resources.book_edit_add_trimmedquery
import listenup.composeapp.generated.resources.book_edit_from_this_book
import listenup.composeapp.generated.resources.book_edit_showing_offline_results
import listenup.composeapp.generated.resources.book_edit_this_will_remove_contributorstoremovecount
import listenup.composeapp.generated.resources.book_edit_add_role_placeholder
import listenup.composeapp.generated.resources.book_edit_remove_role_title
import com.calypsan.listenup.client.design.components.ChipRemoveButton

/**
 * Talent section for managing contributors by role.
 *
 * @param canClearRole Whether a role's section offers to remove everyone in it.
 * @param narratedByAi Whether an AI voice reads the book: its narrators are then gray, and none can be added.
 * @param narratorOptions What stands first under "Narrators", above the names it decides about.
 */
@Suppress("LongParameterList")
@Composable
fun TalentSection(
    visibleRoles: Set<ContributorRole>,
    availableRolesToAdd: List<ContributorRole>,
    contributorsForRole: (ContributorRole) -> List<EditableContributor>,
    roleSearchQueries: Map<ContributorRole, String>,
    roleSearchResults: Map<ContributorRole, List<ContributorSearchResult>>,
    roleSearchLoading: Map<ContributorRole, Boolean>,
    roleOfflineResults: Map<ContributorRole, Boolean>,
    onRoleSearchQueryChange: (ContributorRole, String) -> Unit,
    onContributorSelected: (ContributorRole, ContributorSearchResult) -> Unit,
    onContributorEntered: (ContributorRole, String) -> Unit,
    onRemoveContributor: (EditableContributor, ContributorRole) -> Unit,
    onAddRoleSection: (ContributorRole) -> Unit,
    onRemoveRoleSection: (ContributorRole) -> Unit,
    canClearRole: (ContributorRole) -> Boolean,
    narratedByAi: Boolean,
    narratorOptions: @Composable () -> Unit,
) {
    var roleToRemove by remember { mutableStateOf<ContributorRole?>(null) }
    var contributorsToRemoveCount by remember { mutableIntStateOf(0) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Show a section for each visible role
        visibleRoles.forEach { role ->
            val contributors = contributorsForRole(role)
            RoleContributorSection(
                role = role,
                contributors = contributors,
                enabled = role != ContributorRole.NARRATOR || !narratedByAi,
                canClear = canClearRole(role),
                options = narratorOptions.takeIf { role == ContributorRole.NARRATOR },
                searchQuery = roleSearchQueries[role].orEmpty(),
                searchResults = roleSearchResults[role].orEmpty(),
                isSearching = roleSearchLoading[role] == true,
                isOffline = roleOfflineResults[role] == true,
                onQueryChange = { query -> onRoleSearchQueryChange(role, query) },
                onResultSelected = { result -> onContributorSelected(role, result) },
                onNameEntered = { name -> onContributorEntered(role, name) },
                onRemoveContributor = { contributor -> onRemoveContributor(contributor, role) },
                onRemoveSection = {
                    if (contributors.size >= 2) {
                        roleToRemove = role
                        contributorsToRemoveCount = contributors.size
                    } else {
                        onRemoveRoleSection(role)
                    }
                },
            )
        }

        // Add Role button
        if (availableRolesToAdd.isNotEmpty()) {
            AddRoleButton(
                availableRoles = availableRolesToAdd,
                onRoleSelected = onAddRoleSection,
            )
        }
    }

    // Confirmation dialog
    roleToRemove?.let { role ->
        ListenUpDestructiveDialog(
            onDismissRequest = { roleToRemove = null },
            title = stringResource(Res.string.book_edit_remove_role_title, role.displayName),
            text =
                stringResource(
                    Res.string.book_edit_this_will_remove_contributorstoremovecount,
                    contributorsToRemoveCount,
                ) +
                    "${role.displayName.lowercase()}${if (contributorsToRemoveCount > 1) "s" else ""} " +
                    stringResource(Res.string.book_edit_from_this_book),
            confirmText = stringResource(Res.string.common_remove),
            onConfirm = {
                onRemoveRoleSection(role)
                roleToRemove = null
            },
            onDismiss = { roleToRemove = null },
        )
    }
}

@Suppress("LongParameterList", "CognitiveComplexMethod")
@Composable
private fun RoleContributorSection(
    role: ContributorRole,
    contributors: List<EditableContributor>,
    enabled: Boolean,
    canClear: Boolean,
    options: (@Composable () -> Unit)?,
    searchQuery: String,
    searchResults: List<ContributorSearchResult>,
    isSearching: Boolean,
    isOffline: Boolean,
    onQueryChange: (String) -> Unit,
    onResultSelected: (ContributorSearchResult) -> Unit,
    onNameEntered: (String) -> Unit,
    onRemoveContributor: (EditableContributor) -> Unit,
    onRemoveSection: () -> Unit,
) {
    val queryState = rememberForwardingTextFieldState(searchQuery, onEdited = onQueryChange)
    val pickResult: (ContributorSearchResult) -> Unit = { picked ->
        onResultSelected(picked)
        queryState.clearText()
    }
    val pickEntered: (String) -> Unit = { entered ->
        onNameEntered(entered)
        queryState.clearText()
    }
    val haptics = LocalHaptics.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Role header with remove button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.book_edit_role_plural, role.displayName),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
            )
            if (canClear) {
                IconButton(
                    onClick = {
                        haptics.press()
                        onRemoveSection()
                    },
                    modifier = Modifier.compactTouchTarget(footprint = 32.dp),
                ) {
                    Icon(
                        imageVector = ListenUpIcons.CloseFilled,
                        contentDescription = stringResource(Res.string.book_edit_remove_role_section, role.displayName),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        options?.invoke()

        // Contributor chips
        if (contributors.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                contributors.forEach { contributor ->
                    ContributorChip(
                        contributor = contributor,
                        enabled = enabled,
                        onRemove = { onRemoveContributor(contributor) },
                    )
                }
            }
        }

        // Offline indicator
        if (isOffline && searchResults.isNotEmpty()) {
            Text(
                text = stringResource(Res.string.book_edit_showing_offline_results),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Search field
        ListenUpAutocompleteField(
            state = queryState,
            enabled = enabled,
            results = searchResults,
            onResultSelected = pickResult,
            onSubmit = { query ->
                val trimmed = query.trim()
                if (trimmed.isNotEmpty()) {
                    val topResult = searchResults.firstOrNull()
                    if (topResult != null) {
                        pickResult(topResult)
                    } else if (trimmed.length >= MIN_SEARCH_QUERY_LENGTH) {
                        pickEntered(trimmed)
                    }
                }
            },
            resultContent = { result ->
                AutocompleteResultItem(
                    name = result.name,
                    subtitle =
                        ifOrNull(result.bookCount > 0) {
                            "${result.bookCount} ${if (result.bookCount == 1) "book" else "books"}"
                        },
                    // No haptic here: AutocompleteResultItem already ticks for the pick.
                    onClick = { pickResult(result) },
                )
            },
            placeholder = stringResource(Res.string.book_edit_add_role_placeholder, role.displayName.lowercase()),
            isLoading = isSearching,
            emptyResultsContent = { AutocompleteEmptyResultsHint(query = searchQuery) },
        )

        // Add new chip
        val trimmedQuery = searchQuery.trim()
        val hasExactMatch = searchResults.any { it.name.equals(trimmedQuery, ignoreCase = true) }
        if (enabled && trimmedQuery.length >= MIN_SEARCH_QUERY_LENGTH && !isSearching && !hasExactMatch) {
            AssistChip(
                onClick = {
                    haptics.press()
                    pickEntered(trimmedQuery)
                },
                label = { Text(stringResource(Res.string.book_edit_add_trimmedquery, trimmedQuery)) },
                leadingIcon = {
                    Icon(ListenUpIcons.AddFilled, null, Modifier.size(18.dp))
                },
            )
        }
    }
}

/** One credited person. One that isn't [enabled] is gray, dashed and has no ×: Save takes them off the book. */
@Composable
private fun ContributorChip(
    contributor: EditableContributor,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    InputChip(
        selected = false,
        enabled = enabled,
        onClick = { },
        label = { Text(contributor.name) },
        modifier = if (enabled) Modifier else Modifier.dashedOutline(MaterialTheme.colorScheme.outline),
        border = InputChipDefaults.inputChipBorder(enabled = true, selected = false).takeIf { enabled },
        colors =
            InputChipDefaults.inputChipColors(
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        leadingIcon = {
            Icon(
                imageVector = ListenUpIcons.PersonFilled,
                contentDescription = null,
                modifier = Modifier.size(InputChipDefaults.AvatarSize),
            )
        },
        trailingIcon =
            ifOrNull(enabled) {
                {
                    ChipRemoveButton(
                        contentDescription = stringResource(Res.string.common_remove_name, contributor.name),
                        onRemove = onRemove,
                    )
                }
            },
    )
}

/** A dashed line in [color] around a chip, at Material's 8dp chip corner. */
private fun Modifier.dashedOutline(color: Color): Modifier =
    drawBehind {
        // The chip is laid out inside a 48dp touch target; the line belongs around what is drawn.
        val height = InputChipDefaults.Height.toPx()
        val stroke = 1.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(stroke / 2, (size.height - height + stroke) / 2),
            size = Size(size.width - stroke, height - stroke),
            cornerRadius = CornerRadius(8.dp.toPx()),
            style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH * stroke, GAP * stroke))),
        )
    }

private const val DASH = 4f
private const val GAP = 3f

@Composable
private fun AddRoleButton(
    availableRoles: List<ContributorRole>,
    onRoleSelected: (ContributorRole) -> Unit,
) {
    val haptics = LocalHaptics.current
    var expanded by remember { mutableStateOf(false) }

    Box {
        AssistChip(
            onClick = {
                haptics.press()
                expanded = true
            },
            label = { Text(stringResource(Res.string.book_edit_add_role)) },
            leadingIcon = {
                Icon(ListenUpIcons.AddFilled, null, Modifier.size(18.dp))
            },
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            availableRoles.forEach { role ->
                DropdownMenuItem(
                    text = { Text(role.displayName) },
                    onClick = {
                        haptics.selectionTick()
                        expanded = false
                        onRoleSelected(role)
                    },
                )
            }
        }
    }
}
