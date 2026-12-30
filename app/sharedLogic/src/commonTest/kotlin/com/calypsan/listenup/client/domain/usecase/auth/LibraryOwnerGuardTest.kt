package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.client.data.connection.ServerHere
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

/** In-memory [SecureStorage] standing in for the Keychain / Keystore. */
private class MemoryStorage : SecureStorage {
    val data = mutableMapOf<String, String>()

    override suspend fun save(
        key: String,
        value: String,
    ) {
        data[key] = value
    }

    override suspend fun read(key: String): String? = data[key]

    override suspend fun delete(key: String) {
        data.remove(key)
    }

    override suspend fun clear() {
        data.clear()
    }
}

private const val OWNER_KEY = "library_owner_user_id"

/**
 * The local library copy belongs to one person. A lapsed session keeps it so that person can sign
 * back in offline; anyone else signing in must start from a clean slate, or they inherit the first
 * person's positions and sync cursors.
 */
class LibraryOwnerGuardTest :
    FunSpec({
        class Rig(
            owner: String? = null,
            persistedUserId: String? = null,
            storedUserId: String? = null,
            signOutFails: Boolean = false,
            hasPin: Boolean = false,
            isOpen: Boolean = false,
            here: ServerHere = ServerHere.Own,
        ) {
            val calls = mutableListOf<String>()
            var drops = 0
                private set
            val storage = MemoryStorage().also { s -> owner?.let { s.data[OWNER_KEY] = it } }
            val guard =
                LibraryOwnerGuard(
                    secureStorage = storage,
                    persistedUserId = { persistedUserId },
                    storedUserId = { storedUserId },
                    localSignOut = {
                        if (signOutFails) error("x")
                        calls += "signOut"
                    },
                    deleteDeviceFiles = { calls += "deleteFiles" },
                    hasPin = { hasPin },
                    dropConnections = { drops++ },
                    isOpen = { isOpen },
                    serverHere = { here },
                    serverReplaced = { calls += "server $it" },
                )
        }

        test("a different person signing in wipes the local copy, then the device files, in that order") {
            runTest {
                val rig = Rig(owner = "alice")

                rig.guard.beforeSignIn("bob")

                rig.calls shouldBe ["signOut", "deleteFiles"]
            }
        }

        test("whoever signs in, nothing stays connected as the session before") {
            runTest {
                val first = Rig()
                first.guard.beforeSignIn("alice")
                first.drops shouldBe 1

                val refused = Rig(owner = "alice", hasPin = true)
                shouldThrow<NotYourProfileException> { refused.guard.beforeSignIn("bob") }
                refused.drops shouldBe 0
            }
        }

        test("the same person signing back in keeps everything") {
            runTest {
                val rig = Rig(owner = "alice")

                rig.guard.beforeSignIn("alice")

                rig.calls.shouldBeEmpty()
            }
        }

        test("a profile with a PIN is left alone, and stays its owner's") {
            runTest {
                val rig = Rig(owner = "alice", hasPin = true)

                shouldThrow<NotYourProfileException> { rig.guard.beforeSignIn("bob") }

                rig.calls.shouldBeEmpty()
                rig.storage.read(OWNER_KEY) shouldBe "alice"
                rig.guard.beforeSignIn("alice")
            }
        }

        test("while nobody says whose server it is, somebody new clears nothing, and the owner gets in") {
            runTest {
                val rig = Rig(owner = "alice", here = ServerHere.Unknown)

                val _ = shouldThrow<ServerUnclearException> { rig.guard.beforeSignIn("bob") }
                rig.guard.beforeSignIn("alice")

                rig.calls.shouldBeEmpty()
            }
        }

        test("another server doesn't get around the PIN") {
            runTest {
                for (whoever in ["alice", "mallory"]) {
                    val rig = Rig(owner = "alice", hasPin = true, isOpen = false, here = ServerHere.Another("server-b"))

                    val _ = shouldThrow<NotYourProfileException> { rig.guard.beforeSignIn(whoever) }

                    rig.calls.shouldBeEmpty()
                }
            }
        }

        test("on the library's own server an open library still belongs to its owner") {
            runTest {
                val rig = Rig(owner = "alice", hasPin = true, isOpen = true)

                val _ = shouldThrow<NotYourProfileException> { rig.guard.beforeSignIn("bob") }

                rig.calls.shouldBeEmpty()
            }
        }

        test("a new person on another server only labels their library") {
            runTest {
                val rig = Rig(here = ServerHere.Another("server-b"))

                rig.guard.beforeSignIn("alice")

                rig.calls shouldBe ["server server-b"]
            }
        }

        test("signing in to another server from their open library starts it afresh") {
            runTest {
                val rig = Rig(owner = "alice", hasPin = true, isOpen = true, here = ServerHere.Another("server-b"))

                rig.guard.beforeSignIn("alice-again")

                rig.calls shouldBe ["signOut", "deleteFiles", "server server-b"]
                rig.storage.read(OWNER_KEY) shouldBe "alice-again"
            }
        }

        test("a first sign-in on a clean install wipes nothing and records the owner") {
            runTest {
                val rig = Rig()

                rig.guard.beforeSignIn("bob")

                rig.calls.shouldBeEmpty()
                rig.storage.read(OWNER_KEY) shouldBe "bob"
            }
        }

        test("an install from before the owner was recorded falls back to the lapsed session's user id") {
            runTest {
                val rig = Rig(persistedUserId = "alice")

                rig.guard.beforeSignIn("bob")

                rig.calls shouldBe ["signOut", "deleteFiles"]
            }
        }

        test("with no persisted user id it falls back to the user row still in the database") {
            runTest {
                val rig = Rig(persistedUserId = null, storedUserId = "alice")

                rig.guard.beforeSignIn("bob")

                rig.calls shouldBe ["signOut", "deleteFiles"]
            }
        }

        test("the recorded owner wins over both fallbacks") {
            runTest {
                val rig = Rig(owner = "bob", persistedUserId = "alice", storedUserId = "alice")

                rig.guard.beforeSignIn("bob")

                rig.calls.shouldBeEmpty()
            }
        }

        test("the owner is recorded after a wipe, so the next same-person sign-in keeps the copy") {
            runTest {
                val rig = Rig(owner = "alice")

                rig.guard.beforeSignIn("bob")
                rig.guard.beforeSignIn("bob")

                rig.calls.count { it == "signOut" } shouldBe 1
            }
        }

        test("a failed wipe does not record the new owner") {
            runTest {
                val rig = Rig(owner = "alice", signOutFails = true)

                shouldThrow<IllegalStateException> { rig.guard.beforeSignIn("bob") }

                rig.storage.read(OWNER_KEY) shouldBe "alice"
            }
        }

        test("an owner that can't be read stops the sign-in before anything changes") {
            runTest {
                val disk = MemoryStorage().also { it.data[OWNER_KEY] = "alice" }
                val unreadable =
                    object : SecureStorage by disk {
                        override suspend fun read(key: String): String? = null

                        override suspend fun readCredential(key: String): String? = throw SecureStorageUnavailableException(key)
                    }
                val guard =
                    LibraryOwnerGuard(
                        secureStorage = unreadable,
                        persistedUserId = { null },
                        storedUserId = { null },
                        localSignOut = { error("wiped") },
                        deleteDeviceFiles = { error("wiped") },
                        hasPin = { false },
                        dropConnections = {},
                        isOpen = { false },
                        serverHere = { ServerHere.Own },
                        serverReplaced = {},
                    )

                shouldThrow<SecureStorageUnavailableException> { guard.beforeSignIn("bob") }

                disk.data[OWNER_KEY] shouldBe "alice"
            }
        }
    })
