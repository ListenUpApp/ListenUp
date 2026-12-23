package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.connection.FallbackTrust
import com.calypsan.listenup.client.data.connection.ServerAbilitiesStore
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.data.repository.SyncedPlaybackPreferences
import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.LibraryPreferences
import com.calypsan.listenup.client.domain.repository.LibrarySync
import com.calypsan.listenup.client.domain.repository.LoadedBookStore
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.ServerConfig
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Settings domain wiring — [SettingsRepositoryImpl] and its four segregated interface
 * bindings ([ServerConfig], [LibrarySync], [LibraryPreferences], [LocalPreferences]), all
 * views of the same singleton instance, plus [PlaybackPreferences], which is a projection of
 * the server-synced [com.calypsan.listenup.client.domain.repository.UserPreferencesRepository]
 * rather than of device-local storage.
 */
internal val settingsModule: Module =
    module {
        // AuthSession (tokens + AuthState flow) is provided by clientAuthModule.
        // SettingsRepositoryImpl depends on AuthSession, but AuthSessionStore (the
        // AuthSession impl) depends on ServerConfig, which resolves back to
        // SettingsRepositoryImpl — a construction-time cycle. The cycle is broken by
        // injecting AuthSession as Lazy<AuthSession>: the lambda body runs only on
        // first suspend-method use, by which time SettingsRepositoryImpl is fully
        // constructed and registered in the Koin graph.

        // Settings repository — everything *non-auth*: server-URL plumbing, library identity,
        // library display preferences, device-local UI preferences.
        single {
            val scope = this
            SettingsRepositoryImpl(
                secureStorage = get(),
                authSession = lazy { scope.get<AuthSession>() },
                // Resolved on first use so Settings -> Instance -> Settings stays an acyclic construction.
                allowsFallback = { candidate, current -> scope.get<FallbackTrust>().allows(candidate, current) },
            )
        }

        // Bind the remaining segregated interfaces to the same SettingsRepositoryImpl instance.
        single<ServerConfig> { get<SettingsRepositoryImpl>() }
        single<LibrarySync> { get<SettingsRepositoryImpl>() }
        single<LibraryPreferences> { get<SettingsRepositoryImpl>() }
        single<LocalPreferences> { get<SettingsRepositoryImpl>() }
        single<ServerAbilitiesStore> { get<SettingsRepositoryImpl>() }
        single<LoadedBookStore> { get<SettingsRepositoryImpl>() }
        single<AssistantAccessPreference> { get<SettingsRepositoryImpl>() }

        // The player's defaults are a read-only projection of the server-synced preferences —
        // one store, so the player can never disagree with what Settings shows.
        single<PlaybackPreferences> { SyncedPlaybackPreferences(userPreferences = get()) }
    }
