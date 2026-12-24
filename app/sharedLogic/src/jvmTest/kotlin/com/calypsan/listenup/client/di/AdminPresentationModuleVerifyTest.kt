package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.AdminRepository
import com.calypsan.listenup.client.domain.repository.BackupRepository
import com.calypsan.listenup.client.domain.repository.BookVisibilityRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.EventStreamRepository
import com.calypsan.listenup.client.domain.repository.GenreRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.ImportRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.UploadRepository
import com.calypsan.listenup.client.domain.repository.OrganizeRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LibraryRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.admin.ApproveUserUseCase
import com.calypsan.listenup.client.domain.usecase.admin.CreateInviteUseCase
import com.calypsan.listenup.client.domain.usecase.admin.DecidePasswordResetUseCase
import com.calypsan.listenup.client.domain.usecase.admin.DeleteUserUseCase
import com.calypsan.listenup.client.domain.usecase.admin.DenyUserUseCase
import com.calypsan.listenup.client.domain.usecase.admin.GetRegistrationPolicyUseCase
import com.calypsan.listenup.client.domain.usecase.admin.LoadInvitesUseCase
import com.calypsan.listenup.client.domain.usecase.admin.LoadPasswordResetRequestsUseCase
import com.calypsan.listenup.client.domain.usecase.admin.LoadServerSettingsUseCase
import com.calypsan.listenup.client.domain.usecase.admin.RevokeInviteUseCase
import com.calypsan.listenup.client.domain.usecase.admin.SetRegistrationPolicyUseCase
import com.calypsan.listenup.client.domain.usecase.admin.UpdateServerSettingsUseCase
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [adminPresentationModule]. Per the architecture rubric every leaf Koin
 * module is covered by a `module.verify()` test in commonTest. The whitelist enumerates
 * dependencies that [adminPresentationModule] pulls in but other modules own:
 *
 *  - [GetRegistrationPolicyUseCase] — owned by `adminModule`.
 *  - [LoadInvitesUseCase] — owned by `adminModule`.
 *  - [DeleteUserUseCase] — owned by `adminModule`.
 *  - [RevokeInviteUseCase] — owned by `adminModule`.
 *  - [ApproveUserUseCase] — owned by `adminModule`.
 *  - [DenyUserUseCase] — owned by `adminModule`.
 *  - [SetRegistrationPolicyUseCase] — owned by `adminModule`.
 *  - [LoadPasswordResetRequestsUseCase] — owned by `adminModule`.
 *  - [DecidePasswordResetUseCase] — owned by `adminModule`.
 *  - [EventStreamRepository] — owned by `adminModule`.
 *  - [CreateInviteUseCase] — owned by `adminModule`.
 *  - [LoadServerSettingsUseCase] — owned by `adminModule`.
 *  - [UpdateServerSettingsUseCase] — owned by `adminModule`.
 *  - [ErrorBus] — owned by `appCoreModule`.
 *  - [InboxRepository] — owned by `collectionModule`.
 *  - [LibraryRepository] — owned by `libraryModule`.
 *  - [BookDao] — owned by `persistenceModule`.
 *  - [ImageStorage] — owned by `mediaModule`.
 *  - [CollectionRepository] — owned by `collectionModule`.
 *  - [GenreRepository] — owned by `genreTagModule` (pulled in by `AdminCategoriesViewModel`).
 *  - [PermissionsRepository] — owned by `socialModule` (pulled in by `AdminCategoriesViewModel`).
 *  - [AdminRepository] — owned by `adminModule`.
 *  - [UserRepository] — owned by `socialModule`.
 *  - [InstanceRepository] — owned by `connectionModule`.
 *  - [SearchRepository] — owned by `searchModule`.
 *  - [BackupRepository] — owned by `adminModule`.
 *  - [SyncRepository] — owned by `clientSyncModule`.
 *  - [ImportRepository] — owned by `adminModule`.
 *  - [OrganizeRepository] — owned by `adminModule`.
 *  - [BookVisibilityRepository] — owned by `collectionModule`.
 */
@OptIn(KoinExperimentalAPI::class)
class AdminPresentationModuleVerifyTest :
    FunSpec({

        test("adminPresentationModule wires up against its declared external dependencies") {
            adminPresentationModule.verify(
                extraTypes =
                    [
                        // Whether the server supports an option.
                        FeatureAvailabilities::class,
                        GetRegistrationPolicyUseCase::class,
                        LoadInvitesUseCase::class,
                        DeleteUserUseCase::class,
                        RevokeInviteUseCase::class,
                        ApproveUserUseCase::class,
                        DenyUserUseCase::class,
                        SetRegistrationPolicyUseCase::class,
                        LoadPasswordResetRequestsUseCase::class,
                        DecidePasswordResetUseCase::class,
                        EventStreamRepository::class,
                        CreateInviteUseCase::class,
                        LoadServerSettingsUseCase::class,
                        UpdateServerSettingsUseCase::class,
                        ErrorBus::class,
                        InboxRepository::class,
                        LibraryRepository::class,
                        BookDao::class,
                        ImageStorage::class,
                        CollectionRepository::class,
                        GenreRepository::class,
                        PermissionsRepository::class,
                        AdminRepository::class,
                        UserRepository::class,
                        SearchRepository::class,
                        BackupRepository::class,
                        SyncRepository::class,
                        ImportRepository::class,
                        UploadRepository::class,
                        OrganizeRepository::class,
                        BookVisibilityRepository::class,
                        InstanceRepository::class,
                    ],
            )
        }
    })
