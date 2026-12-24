package com.calypsan.listenup.client.domain.usecase.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.dto.auth.AccessToken
import com.calypsan.listenup.api.dto.auth.RefreshToken
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.data.repository.AuthSessionStore
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.LibraryResetHelper
import com.calypsan.listenup.client.domain.repository.RegistrationPolicyStream
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.playback.EnginePlaybackStateProvider
import com.calypsan.listenup.client.test.fake.FakeAssistantAccessPreference
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.client.test.fake.FakeProfilePinRepository
import com.calypsan.listenup.core.AndroidSecureStorage
import com.calypsan.listenup.core.CachingSecureStorage
import com.calypsan.listenup.core.FakeAndroidKeyStore
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.ProviderException

/** Signing out over the real Android storage, whose plain read answers an outage with "nothing stored". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35])
class LogoutDuringKeystoreOutageTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val keystore = FakeAndroidKeyStore()
    private var serverLogouts = 0

    @Before
    fun installKeystore() {
        keystore.install()
    }

    @After
    fun uninstallKeystore() {
        keystore.uninstall()
    }

    /** A new process: nothing is cached. */
    private fun TestScope.launchedSession() =
        AuthSessionStore(
            secureStorage = CachingSecureStorage(AndroidSecureStorage(context, StandardTestDispatcher(testScheduler))),
            serverConfig = mock(),
            instanceRepository = mock(),
            policyStream =
                lazyOf(
                    object : RegistrationPolicyStream {
                        override fun streamPolicy(): Flow<RegistrationPolicy> = emptyFlow()
                    },
                ),
            scope = backgroundScope,
        )

    private fun logout(session: AuthSessionStore) =
        LogoutUseCase(
            authRepository =
                mock<AuthRepository> {
                    everySuspend { logout() } calls {
                        serverLogouts++
                        AppResult.Success(Unit)
                    }
                },
            authSession = session,
            userRepository = mock<UserRepository> { everySuspend { clearUsers() } returns Unit },
            syncRepository = mock<SyncRepository> { everySuspend { disconnect() } returns Unit },
            rpcCacheInvalidator = mock<RpcCacheInvalidator> { everySuspend { invalidateAll() } returns Unit },
            libraryResetHelper = mock<LibraryResetHelper> { everySuspend { clearLibraryData(any()) } returns Unit },
            playbackStateProvider = EnginePlaybackStateProvider(FakePlayerEngine()),
            assistantAccess = FakeAssistantAccessPreference(),
            profilePin = FakeProfilePinRepository(),
        )

    @Test
    fun `the server is told of a sign-out whose stored tokens can't be read, and the tokens go`() =
        runTest {
            launchedSession().saveAuthTokens(AccessToken("access"), RefreshToken("refresh"), "session", "user")
            keystore.onCall = { throw ProviderException("Keystore operation failed") }

            logout(launchedSession())()

            serverLogouts shouldBe 1
            keystore.onCall = {}
            launchedSession().getRefreshToken() shouldBe null
        }

    @Test
    fun `an outage with nobody signed in asks nothing of the server`() =
        runTest {
            keystore.onCall = { throw ProviderException("Keystore operation failed") }

            logout(launchedSession())()

            serverLogouts shouldBe 0
        }
}
