package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.usecase.auth.AdoptServerUseCase
import com.calypsan.listenup.client.data.push.PushRegistrar
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.auth.CollectDeviceSignInUseCase
import com.calypsan.listenup.client.domain.repository.InviteRepository
import com.calypsan.listenup.client.domain.repository.LocalNetworkAccess
import com.calypsan.listenup.client.domain.repository.PasswordResetRepository
import com.calypsan.listenup.client.domain.repository.RegistrationStatusStream
import com.calypsan.listenup.client.domain.repository.ServerChoice
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ServerRepository
import com.calypsan.listenup.client.domain.usecase.auth.LoginUseCase
import com.calypsan.listenup.client.domain.usecase.auth.RegisterUseCase
import com.calypsan.listenup.client.domain.usecase.auth.SetupUseCase
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.CoroutineScope
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [authPresentationModule] — the largest presentation module (9 ViewModel
 * bindings), and the one a missing binding hurts most: every one of its screens sits on the
 * pre-login path, where a runtime DI crash locks the reader out of the app entirely.
 *
 * The whitelist enumerates dependencies [authPresentationModule] pulls in but other modules own:
 *
 *  - [ServerRepository] — owned by `connectionModule`.
 *  - [ServerConfig] — owned by `settingsModule`.
 *  - [InstanceRepository] — owned by `connectionModule`.
 *  - [LocalNetworkAccess] — owned by `platformDiscoveryModule` (one binding per platform).
 *  - [ErrorBus] — owned by `appCoreModule`.
 *  - [CoroutineScope] — the app-lifetime scope, owned by `appCoreModule` (qualifier `appScope`).
 *  - [SetupUseCase] — owned by `authModule`.
 *  - [AuthSession] — owned by `authModule`.
 *  - [LoginUseCase] — owned by `authModule`.
 *  - [RegisterUseCase] — owned by `authModule`.
 *  - [RegistrationStatusStream] — owned by `authModule`.
 *  - [PushRegistrar] — owned by the platform push module (nullable, defaulted).
 *  - [PasswordResetRepository] — owned by `authModule`.
 *  - [InviteRepository] — owned by `adminModule`.
 *  - [AdoptServerUseCase] — owned by `clientAuthModule`.
 *  - [RpcChannel] — constructed inline by `rpcChannel<LibraryAdminService>()`, not resolved by Koin.
 *  - [String] — `PendingApprovalViewModel` takes `userId`/`email` as runtime `parametersOf` args.
 *  - [DeviceSignInRepository], [CollectDeviceSignInUseCase] — owned by `authModule`.
 *  - [ProfilePinRepository], [ProfilePinLock], [UserRepository] — owned by `socialModule`.
 *  - [Function0], [Function1] — what the two device sign-in ViewModels ask of others, passed as function references.
 */
@OptIn(KoinExperimentalAPI::class)
class AuthPresentationModuleVerifyTest :
    FunSpec({

        test("authPresentationModule wires up against its declared external dependencies") {
            authPresentationModule.verify(
                extraTypes =
                    [
                        ServerRepository::class,
                        ServerChoice::class,
                        ServerConfig::class,
                        InstanceRepository::class,
                        LocalNetworkAccess::class,
                        ErrorBus::class,
                        CoroutineScope::class,
                        SetupUseCase::class,
                        AuthSession::class,
                        LoginUseCase::class,
                        RegisterUseCase::class,
                        RegistrationStatusStream::class,
                        PushRegistrar::class,
                        PasswordResetRepository::class,
                        InviteRepository::class,
                        AdoptServerUseCase::class,
                        RpcChannel::class,
                        String::class,
                        DeviceSignInRepository::class,
                        CollectDeviceSignInUseCase::class,
                        ProfilePinRepository::class,
                        ProfilePinLock::class,
                        UserRepository::class,
                        Function0::class,
                        Function1::class,
                    ],
            )
        }
    })
