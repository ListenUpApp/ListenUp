package com.calypsan.listenup.client.navigation.entries

import androidx.compose.runtime.getValue
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.api.metadata.MetadataLocale
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.features.admin.AdminScreen
import com.calypsan.listenup.client.features.admin.HardcoverSourceActions
import com.calypsan.listenup.client.features.admin.CreateInviteScreen
import com.calypsan.listenup.client.features.admin.backup.AdminBackupScreen
import com.calypsan.listenup.client.features.admin.import.ImportFlowScreen
import com.calypsan.listenup.client.features.admin.upload.UploadBooksScreen
import com.calypsan.listenup.client.features.admin.backup.CreateBackupScreen
import com.calypsan.listenup.client.features.admin.backup.RestoreBackupScreen
import com.calypsan.listenup.client.features.admin.backup.RestoreFromFileScreen
import com.calypsan.listenup.client.navigation.popFrom
import com.calypsan.listenup.client.navigation.MatchDetails
import com.calypsan.listenup.client.navigation.MatchSubject
import com.calypsan.listenup.client.navigation.ImportFlow
import com.calypsan.listenup.client.navigation.UploadBooks
import com.calypsan.listenup.client.navigation.Admin
import com.calypsan.listenup.client.navigation.AdminBackups
import com.calypsan.listenup.client.navigation.AdminCategories
import com.calypsan.listenup.client.navigation.AdminCollectionDetail
import com.calypsan.listenup.client.navigation.AdminCollections
import com.calypsan.listenup.client.navigation.AdminLibrarySettings
import com.calypsan.listenup.client.navigation.AdminOrganizeSettings
import com.calypsan.listenup.client.navigation.AdminUserDetail
import com.calypsan.listenup.client.navigation.AdminUserPermissions
import com.calypsan.listenup.client.navigation.BookDetail
import com.calypsan.listenup.client.navigation.BookEdit
import com.calypsan.listenup.client.navigation.CreateBackup
import com.calypsan.listenup.client.navigation.CreateInvite
import com.calypsan.listenup.client.navigation.RestoreBackup
import com.calypsan.listenup.client.navigation.RestoreFromFile
import com.calypsan.listenup.client.navigation.AdminInbox
import com.calypsan.listenup.client.presentation.admin.AdminCategoriesViewModel
import com.calypsan.listenup.client.presentation.admin.AdminInboxViewModel
import com.calypsan.listenup.client.presentation.admin.AdminSettingsUiState
import com.calypsan.listenup.client.presentation.admin.AdminSettingsViewModel
import com.calypsan.listenup.client.presentation.admin.AdminViewModel
import com.calypsan.listenup.client.presentation.admin.CreateInviteViewModel
import com.calypsan.listenup.client.presentation.admin.HardcoverTokenSave
import com.calypsan.listenup.client.presentation.error.localized
import org.koin.compose.viewmodel.koinViewModel
import androidx.compose.runtime.LaunchedEffect
import com.calypsan.listenup.client.features.admin.isSettled
import com.calypsan.listenup.client.features.admin.unreportedError

/** Admin navigation entries (main admin screens). */
internal fun EntryProviderScope<NavKey>.adminEntries(backStack: NavBackStack<NavKey>) {
    entry<Admin> { route ->
        val viewModel: AdminViewModel = koinViewModel()
        val settingsViewModel: AdminSettingsViewModel = koinViewModel()
        val settingsState by settingsViewModel.state.collectAsStateWithLifecycle()
        val readySettings = settingsState as? AdminSettingsUiState.Ready
        // The app-wide snackbar says why a change failed: here the failure is only cleared.
        LaunchedEffect(readySettings?.error) { if (readySettings?.error != null) settingsViewModel.clearError() }

        AdminScreen(
            viewModel = viewModel,
            focus = route.focus,
            landing = route.landing,
            onBackClick = {
                backStack.popFrom(route)
            },
            onInviteClick = {
                backStack.add(CreateInvite)
            },
            onCollectionsClick = {
                backStack.add(AdminCollections)
            },
            onCategoriesClick = {
                backStack.add(AdminCategories)
            },
            onBackupClick = {
                backStack.add(AdminBackups)
            },
            onImportClick = {
                backStack.add(ImportFlow)
            },
            onUploadBooksClick = {
                backStack.add(UploadBooks)
            },
            onInboxClick = {
                backStack.add(AdminInbox)
            },
            onLibrarySettingsClick = {
                backStack.add(AdminLibrarySettings)
            },
            onOrganizeClick = {
                backStack.add(AdminOrganizeSettings)
            },
            onUserClick = { userId ->
                backStack.add(AdminUserDetail(userId))
            },
            serverName = readySettings?.serverName.orEmpty(),
            onServerNameChange = { name -> settingsViewModel.setServerName(name) },
            remoteUrl = readySettings?.remoteUrl.orEmpty(),
            serverSettingsLoaded = readySettings != null,
            serverSettingsSettled = settingsState.isSettled(),
            onRemoteUrlChange = { url -> settingsViewModel.setRemoteUrl(url) },
            holdNewBooksForReview = readySettings?.holdNewBooksForReview == true,
            holdNewBooksAvailability = readySettings?.holdNewBooksAvailability ?: FeatureAvailability.Available,
            onHoldNewBooksForReviewChange = { hold -> settingsViewModel.setHoldNewBooksForReview(hold) },
            pushNotificationsEnabled = readySettings?.pushNotificationsEnabled != false,
            onPushNotificationsEnabledChange = { enabled -> settingsViewModel.setPushNotificationsEnabled(enabled) },
            ratingSources = readySettings?.ratingSources.orEmpty(),
            onRatingSourceEnabledChange = { source, enabled ->
                settingsViewModel.setRatingSourceEnabled(source, enabled)
            },
            metadataRegion = readySettings?.metadataRegion ?: MetadataLocale.DEFAULT.region,
            metadataRegionAvailability = readySettings?.metadataRegionAvailability ?: FeatureAvailability.Available,
            onMetadataRegionChange = { region -> settingsViewModel.setMetadataRegion(region) },
            hardcoverSource = readySettings?.hardcoverSource,
            hardcoverTokenSave = readySettings?.hardcoverTokenSave ?: HardcoverTokenSave.Idle,
            hardcoverActions =
                HardcoverSourceActions(
                    onSaveToken = settingsViewModel::saveHardcoverApiToken,
                    onRemoveToken = settingsViewModel::removeHardcoverApiToken,
                    onMetadataEnabledChange = settingsViewModel::setHardcoverMetadataEnabled,
                    onClearTokenError = settingsViewModel::clearHardcoverTokenError,
                ),
            isDirty = readySettings?.isDirty == true,
            onSave = { settingsViewModel.saveAll() },
            settingsError = settingsState.unreportedError()?.localized(),
            onClearSettingsError = { settingsViewModel.clearError() },
        )
    }
    entry<AdminInbox> {
        val viewModel: AdminInboxViewModel = koinViewModel()
        com.calypsan.listenup.client.features.admin.inbox.AdminInboxScreen(
            viewModel = viewModel,
            onBackClick = {
                backStack.popFrom(AdminInbox)
            },
            // Tapping a row opens the book's detail page: a held book's triage layout (spec §8),
            // where it is edited, matched and released.
            onBookClick = { bookId ->
                backStack.add(BookDetail(bookId))
            },
            // The row's edit button goes straight to book-edit to fix tags/collections.
            onEditClick = { bookId ->
                backStack.add(BookEdit(bookId))
            },
            // Per-row "Match details" — opens Match details for that book (iOS parity).
            onMatchClick = { bookId ->
                backStack.add(MatchDetails(MatchSubject.Book(bookId)))
            },
        )
    }
    entry<AdminCategories> {
        val viewModel: AdminCategoriesViewModel = koinViewModel()
        com.calypsan.listenup.client.features.admin.categories.AdminCategoriesScreen(
            viewModel = viewModel,
            onBackClick = {
                backStack.popFrom(AdminCategories)
            },
        )
    }
    entry<CreateInvite> {
        val viewModel: CreateInviteViewModel = koinViewModel()
        CreateInviteScreen(
            viewModel = viewModel,
            onBackClick = {
                backStack.popFrom(CreateInvite)
            },
            onSuccess = {
                backStack.popFrom(CreateInvite)
            },
        )
    }
    adminDetailEntries(backStack)
    adminMaintenanceEntries(backStack)
}

/** Admin collection + user + library detail entries. */
internal fun EntryProviderScope<NavKey>.adminDetailEntries(backStack: NavBackStack<NavKey>) {
    entry<AdminCollections> {
        val viewModel: com.calypsan.listenup.client.presentation.admin.AdminCollectionsViewModel =
            koinViewModel()
        com.calypsan.listenup.client.features.admin.collections.AdminCollectionsScreen(
            viewModel = viewModel,
            onBackClick = {
                backStack.popFrom(AdminCollections)
            },
            onCollectionClick = { collectionId ->
                backStack.add(AdminCollectionDetail(collectionId))
            },
        )
    }
    entry<AdminCollectionDetail> { args ->
        val viewModel:
            com.calypsan.listenup.client.presentation.admin.AdminCollectionDetailViewModel =
            koinViewModel {
                org.koin.core.parameter
                    .parametersOf(args.collectionId)
            }
        com.calypsan.listenup.client.features.admin.collections.AdminCollectionDetailScreen(
            viewModel = viewModel,
            onBackClick = {
                backStack.popFrom(args)
            },
        )
    }
    entry<AdminUserDetail> { args ->
        val viewModel:
            com.calypsan.listenup.client.presentation.admin.UserDetailViewModel =
            koinViewModel {
                org.koin.core.parameter
                    .parametersOf(args.userId)
            }
        com.calypsan.listenup.client.features.admin.UserDetailScreen(
            viewModel = viewModel,
            onBackClick = {
                backStack.popFrom(args)
            },
            onPermissionsClick = { backStack.add(AdminUserPermissions(args.userId)) },
        )
    }
    entry<AdminUserPermissions> { args ->
        val viewModel:
            com.calypsan.listenup.client.presentation.admin.UserPermissionsViewModel =
            koinViewModel {
                org.koin.core.parameter
                    .parametersOf(args.userId)
            }
        com.calypsan.listenup.client.features.admin.UserPermissionsScreen(
            viewModel = viewModel,
            onBackClick = { backStack.popFrom(args) },
        )
    }
    entry<AdminLibrarySettings> {
        val viewModel: com.calypsan.listenup.client.presentation.admin.LibrarySettingsViewModel =
            koinViewModel()
        com.calypsan.listenup.client.features.admin.LibrarySettingsScreen(
            viewModel = viewModel,
            onBackClick = {
                backStack.popFrom(AdminLibrarySettings)
            },
        )
    }
    entry<AdminOrganizeSettings> {
        val viewModel: com.calypsan.listenup.client.presentation.admin.OrganizeSettingsViewModel =
            koinViewModel()
        com.calypsan.listenup.client.features.admin.organize.OrganizeSettingsScreen(
            viewModel = viewModel,
            onBackClick = {
                backStack.popFrom(AdminOrganizeSettings)
            },
        )
    }
}

/** Admin maintenance navigation entries (backups, restores, ABS import). */
internal fun EntryProviderScope<NavKey>.adminMaintenanceEntries(backStack: NavBackStack<NavKey>) {
    entry<AdminBackups> {
        AdminBackupScreen(
            onBackClick = {
                backStack.popFrom(AdminBackups)
            },
            onCreateClick = {
                backStack.add(CreateBackup)
            },
            onRestoreClick = { backupId ->
                backStack.add(RestoreBackup(backupId))
            },
            onRestoreFromFileClick = {
                backStack.add(RestoreFromFile)
            },
            onABSImportHubClick = {
                // The persistent per-import detail editor is gone; the linear ImportFlow now owns
                // analyze→review→apply. Tapping a staged import resumes into that flow.
                backStack.add(ImportFlow)
            },
            onNewImportClick = {
                backStack.add(ImportFlow)
            },
        )
    }
    entry<CreateBackup> {
        CreateBackupScreen(
            onBackClick = { backStack.popFrom(CreateBackup) },
            onSuccess = {
                // Navigate back to backup list after successful creation
                backStack.popFrom(CreateBackup)
            },
        )
    }
    entry<RestoreBackup> { args ->
        RestoreBackupScreen(
            backupId = args.backupId,
            onBackClick = { backStack.popFrom(args) },
            onComplete = {
                // Navigate back to backup list after restore
                backStack.popFrom(args)
            },
        )
    }
    // The legacy ABSImport wizard and per-import detail hub were removed — the linear ImportFlow
    // is the single ABS import surface; the import list lives inline in AdminBackupScreen.
    entry<ImportFlow> {
        ImportFlowScreen(
            onNavigateBack = { backStack.popFrom(ImportFlow) },
        )
    }
    entry<UploadBooks> {
        UploadBooksScreen(
            onBackClick = { backStack.popFrom(UploadBooks) },
        )
    }
    entry<RestoreFromFile> {
        RestoreFromFileScreen(
            onBackClick = { backStack.popFrom(RestoreFromFile) },
            onUploaded = { backupId ->
                // Drop the upload step, continue into the existing restore-confirmation flow.
                backStack.popFrom(RestoreFromFile)
                backStack.add(RestoreBackup(backupId.value))
            },
        )
    }
}
