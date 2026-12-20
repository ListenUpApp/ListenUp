package com.calypsan.listenup.core

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.security.keystore.BackendBusyException
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.concurrent.BrokenBarrierException
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.crypto.BadPaddingException
import javax.crypto.IllegalBlockSizeException

private const val MASTER_KEY = "listenup_master_key"
private const val PREFS = "listenup_secure_prefs"

/**
 * A Keystore outage must never look like a missing credential, nor cost one. Runs on Android 11, the oldest
 * supported release and the only one whose Keystore hides an outage behind "no such key", and on a Keystore2
 * release, which throws.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35])
class AndroidSecureStorageTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val keystore = FakeAndroidKeyStore()

    @Before
    fun installKeystore() {
        keystore.install()
    }

    @After
    fun uninstallKeystore() {
        keystore.uninstall()
    }

    private fun TestScope.storage() = AndroidSecureStorage(context, StandardTestDispatcher(testScheduler))

    private fun failing(
        call: KeystoreCall,
        times: Int = Int.MAX_VALUE,
        failure: () -> Exception,
    ) {
        var left = times
        keystore.onCall = { if (it == call && left-- > 0) throw failure() }
    }

    /** Android 11 with its Keystore daemon gone: lookups and listings come back empty, the rest throws. */
    private fun android11Outage() {
        keystore.answersEmpty = { true }
        keystore.onCall = { call ->
            if (call == KeystoreCall.Generate || call == KeystoreCall.InitCipher) {
                throw ProviderException("Keystore operation failed")
            }
        }
    }

    private fun recovered() {
        keystore.answersEmpty = { false }
        keystore.onCall = {}
    }

    @Test
    fun `a saved value reads back, from a new instance too`() =
        runTest {
            storage().save("refresh_token", "secret")

            storage().readCredential("refresh_token") shouldBe "secret"
            storage().readCredential("never_saved") shouldBe null
        }

    @Test
    fun `every outage the platform reports is unavailable, never absent, and the value survives it`() =
        runTest {
            val outages: List<Pair<KeystoreCall, () -> Exception>> =
                [
                    KeystoreCall.GetKey to { UnrecoverableKeyException("Failed to obtain information about key") },
                    KeystoreCall.GetKey to { KeyStoreException("daemon") },
                    KeystoreCall.InitCipher to { InvalidKeyException("Keystore operation failed") },
                    KeystoreCall.InitCipher to { BackendBusyException(50L) },
                    KeystoreCall.InitCipher to { ProviderException("Failed to communicate with keystore service") },
                    KeystoreCall.FinishCipher to { IllegalBlockSizeException("pruned") },
                    KeystoreCall.FinishCipher to { BadPaddingException("invalid argument") },
                ]
            storage().save("refresh_token", "secret")

            for ([call, failure] in outages) {
                withClue("$call: ${failure()}") {
                    failing(call, failure = failure)
                    shouldThrow<SecureStorageUnavailableException> { storage().readCredential("refresh_token") }
                    storage().read("refresh_token") shouldBe null

                    recovered()
                    storage().readCredential("refresh_token") shouldBe "secret"
                }
            }
        }

    @Test
    fun `the platform's own KeyStoreException, as a cause, is unavailable`() =
        runTest {
            storage().save("refresh_token", "secret")
            val systemError =
                Class
                    .forName("android.security.KeyStoreException")
                    .getConstructor(Int::class.javaPrimitiveType, String::class.java)
                    .newInstance(4, "System error") as Exception
            failing(KeystoreCall.GetKey) {
                UnrecoverableKeyException("Failed to obtain information about key").apply { initCause(systemError) }
            }

            shouldThrow<SecureStorageUnavailableException> { storage().readCredential("refresh_token") }
        }

    @Test
    fun `a momentary outage is retried and never surfaces`() =
        runTest {
            storage().save("refresh_token", "secret")

            failing(KeystoreCall.InitCipher, times = 2) { InvalidKeyException("busy") }
            storage().readCredential("refresh_token") shouldBe "secret"

            failing(KeystoreCall.InitCipher, times = 2) { InvalidKeyException("busy") }
            storage().save("refresh_token", "rotated")
            storage().readCredential("refresh_token") shouldBe "rotated"
        }

    @Test
    fun `an Android 11 outage during a read keeps the key and the value`() =
        runTest {
            storage().save("refresh_token", "secret")
            val key = keystore.keys.getValue(MASTER_KEY)

            android11Outage()
            shouldThrow<SecureStorageUnavailableException> { storage().readCredential("refresh_token") }

            recovered()
            keystore.keys[MASTER_KEY] shouldBeSameInstanceAs key
            storage().readCredential("refresh_token") shouldBe "secret"
        }

    @Test
    fun `an Android 11 outage that ends between two calls of one read never costs the key`() =
        runTest {
            // "No such key" first, then a healthy Keystore for everything after: the worst moment for a
            // reader that would create the key it was told is missing.
            storage().save("refresh_token", "secret")
            val key = keystore.keys.getValue(MASTER_KEY)
            var calls = 0
            keystore.answersEmpty = { calls++ == 0 }

            storage().readCredential("refresh_token") shouldBe "secret"
            keystore.keys[MASTER_KEY] shouldBeSameInstanceAs key
        }

    @Test
    fun `a write never replaces the key during an outage, whichever way the outage shows`() =
        runTest {
            storage().save("refresh_token", "secret")
            val key = keystore.keys.getValue(MASTER_KEY)
            val outages: List<Pair<String, () -> Unit>> =
                [
                    "Android 11" to ::android11Outage,
                    "lookup throws" to { failing(KeystoreCall.GetKey) { UnrecoverableKeyException("daemon") } },
                    "lookups empty, generation works" to { keystore.answersEmpty = { true } },
                    "one empty lookup" to {
                        var calls = 0
                        keystore.answersEmpty = { calls++ == 0 }
                    },
                ]

            for ([name, start] in outages) {
                withClue(name) {
                    start()
                    try {
                        storage().save("other", "value")
                    } catch (_: SecureStorageUnavailableException) {
                        // Refusing is fine, and so is a retry that got through: only the key must survive.
                    }

                    recovered()
                    keystore.keys[MASTER_KEY] shouldBeSameInstanceAs key
                    storage().readCredential("refresh_token") shouldBe "secret"
                }
            }
        }

    @Test
    fun `a write that fails keeps the value stored before it`() =
        runTest {
            storage().save("refresh_token", "secret")

            failing(KeystoreCall.FinishCipher) { IllegalBlockSizeException("pruned") }
            shouldThrow<SecureStorageUnavailableException> { storage().save("refresh_token", "rotated") }

            recovered()
            storage().readCredential("refresh_token") shouldBe "secret"
        }

    @Test
    fun `a key that is really gone reads as absent, and reading creates no replacement`() =
        runTest {
            storage().save("refresh_token", "secret")
            keystore.keys.clear()
            keystore.generated.clear()

            storage().readCredential("refresh_token") shouldBe null

            (MASTER_KEY in keystore.generated) shouldBe false
            prefs.contains("refresh_token") shouldBe true
        }

    @Test
    fun `someone whose key is really gone can sign in again`() =
        runTest {
            storage().save("refresh_token", "old phone")
            storage().save("user_id", "old phone")
            keystore.keys.clear()

            storage().save("refresh_token", "new phone")

            storage().readCredential("refresh_token") shouldBe "new phone"
            storage().readCredential("user_id") shouldBe null
        }

    @Test
    fun `a permanently invalidated key reads as absent and the next sign-in replaces it`() =
        runTest {
            storage().save("refresh_token", "secret")
            val invalidated = keystore.keys.getValue(MASTER_KEY)
            keystore.onCall = { call ->
                if (call == KeystoreCall.InitCipher && keystore.keys[MASTER_KEY] === invalidated) {
                    throw KeyPermanentlyInvalidatedException()
                }
            }

            storage().readCredential("refresh_token") shouldBe null

            storage().save("refresh_token", "signed in again")
            storage().readCredential("refresh_token") shouldBe "signed in again"
        }

    @Test
    fun `corrupt bytes read as absent`() =
        runTest {
            storage().save("refresh_token", "secret")
            val stored = Base64.decode(prefs.getString("refresh_token", null), Base64.NO_WRAP)
            val tampered = stored.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
            val wrongIvLength = stored.copyOf().also { it[0] = 99 }
            val corrupt =
                [
                    "***not base64***",
                    "",
                    Base64.encodeToString(byteArrayOf(12, 1, 2), Base64.NO_WRAP),
                    Base64.encodeToString(wrongIvLength, Base64.NO_WRAP),
                    Base64.encodeToString(tampered, Base64.NO_WRAP),
                ]

            for (value in corrupt) {
                withClue(value) {
                    prefs.edit().putString("refresh_token", value).commit()
                    storage().readCredential("refresh_token") shouldBe null
                }
            }
        }

    @Test
    fun `a first save on a fresh install creates only the master key`() =
        runTest {
            keystore.keys.keys.shouldBeEmpty()

            storage().save("server_url", "https://books.example")

            keystore.generated shouldContainExactly [MASTER_KEY]
        }

    @Test
    fun `reads and saves go on working in the same process after the Keystore daemon restarts`() =
        runTest {
            val storage = storage()
            storage.save("refresh_token", "secret")
            val key = keystore.keys.getValue(MASTER_KEY)

            keystore.restartDaemon()
            storage.readCredential("refresh_token") shouldBe "secret"

            keystore.restartDaemon()
            storage.save("refresh_token", "rotated")
            storage.readCredential("refresh_token") shouldBe "rotated"
            keystore.keys[MASTER_KEY] shouldBeSameInstanceAs key
        }

    @Test
    fun `two first saves at once share one key, so both can be read back`() =
        runTest {
            // Holds the first key lookup until a second one joins it, which only unserialized saves can do.
            val bothLookedUp = CyclicBarrier(2)
            keystore.onCall = { call ->
                if (call == KeystoreCall.GetKey) {
                    try {
                        val _ = bothLookedUp.await(1, TimeUnit.SECONDS)
                    } catch (_: TimeoutException) {
                        // Serialized: nobody else came.
                    } catch (_: BrokenBarrierException) {
                        // A later lookup, after the wait was given up.
                    }
                }
            }
            val storage = AndroidSecureStorage(context, Dispatchers.IO)

            [
                launch(Dispatchers.IO) { storage.save("refresh_token", "refresh") },
                launch(Dispatchers.IO) { storage.save("user_id", "user") },
            ].joinAll()

            keystore.onCall = {}
            keystore.generated shouldContainExactly [MASTER_KEY]
            storage.readCredential("refresh_token") shouldBe "refresh"
            storage.readCredential("user_id") shouldBe "user"
        }

    @Test
    fun `a save that doesn't reach disk fails, since the value would be gone after a restart`() =
        runTest {
            val fullDisk =
                object : ContextWrapper(context) {
                    override fun getSharedPreferences(
                        name: String,
                        mode: Int,
                    ): SharedPreferences =
                        object : SharedPreferences by prefs {
                            override fun edit(): SharedPreferences.Editor =
                                object : SharedPreferences.Editor by prefs.edit() {
                                    override fun putString(
                                        key: String,
                                        value: String?,
                                    ): SharedPreferences.Editor = this

                                    override fun commit() = false
                                }
                        }
                }
            val storage = AndroidSecureStorage(fullDisk, StandardTestDispatcher(testScheduler))

            shouldThrow<SecureStorageUnavailableException> { storage.save("refresh_token", "rotated") }
        }
}
