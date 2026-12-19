package com.calypsan.listenup.core

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import platform.Security.errSecAuthFailed
import platform.Security.errSecDuplicateItem
import platform.Security.errSecInteractionNotAllowed
import platform.Security.errSecInternalComponent
import platform.Security.errSecItemNotFound
import platform.Security.errSecNotAvailable
import platform.Security.errSecSuccess

/** A Keychain in memory. While [locked], its items exist but nothing about them can be read or written. */
private class FakeKeychain(
    val calls: MutableList<String>,
) : Keychain {
    val items = mutableMapOf<String, String>()
    var locked = false
    var probeStatus: Int? = null
    var deleteAllStatus: Int? = null

    /** Accounts holding an item that can be neither read nor updated, but still blocks an add. */
    val corrupt = mutableSetOf<String>()

    private fun answer(account: String): Int =
        when {
            account !in items -> errSecItemNotFound
            locked -> errSecInteractionNotAllowed
            else -> errSecSuccess
        }

    override fun probe(): Int {
        calls += "probe"
        return probeStatus ?: if (items.isEmpty()) errSecItemNotFound else answer(items.keys.first())
    }

    override fun read(account: String): KeychainRead {
        calls += "read"
        val status = answer(account)
        return KeychainRead(status, items[account].takeIf { status == errSecSuccess })
    }

    override fun update(
        account: String,
        value: String,
    ): Int {
        calls += "update"
        val status = answer(account)
        if (status == errSecSuccess) items[account] = value
        return status
    }

    override fun add(
        account: String,
        value: String,
    ): Int {
        calls += "add"
        if (locked) return errSecInteractionNotAllowed
        if (account in items || account in corrupt) return errSecDuplicateItem
        items[account] = value
        return errSecSuccess
    }

    // Deleting needs no decryption, so a locked Keychain lets it through: what made the old order fatal.
    override fun delete(account: String): Int {
        calls += "delete"
        val wasCorrupt = corrupt.remove(account)
        val wasStored = items.remove(account) != null
        return if (wasCorrupt || wasStored) errSecSuccess else errSecItemNotFound
    }

    override fun deleteAll(): Int {
        calls += "deleteAll"
        deleteAllStatus?.let { return it }
        items.clear()
        return errSecSuccess
    }
}

private class FakeInstallRecord(
    val calls: MutableList<String>,
) : InstallRecord {
    var marker = Evidence.Absent
    var legacyFlag = Evidence.Absent
    var writable = true

    override fun marker(): Evidence {
        calls += "marker"
        return marker
    }

    override fun legacyFlag(): Evidence {
        calls += "legacyFlag"
        return legacyFlag
    }

    override fun writeMarker(): Boolean {
        calls += "writeMarker"
        if (writable) marker = Evidence.Present
        return writable
    }
}

/** One phone: its Keychain and app container, and a process that can be relaunched over them. */
private class Phone {
    val calls = mutableListOf<String>()
    val keychain = FakeKeychain(calls)
    val record = FakeInstallRecord(calls)
    var app = AppleSecureStorage(keychain, record)

    fun relaunch() {
        app = AppleSecureStorage(keychain, record)
    }

    fun reinstall() {
        record.marker = Evidence.Absent
        record.legacyFlag = Evidence.Absent
        relaunch()
    }

    /** Before the first unlock: protected files can't be opened or created either. */
    fun restartLocked() {
        keychain.locked = true
        if (record.marker == Evidence.Present) record.marker = Evidence.Unreadable
        record.writable = false
        relaunch()
    }

    fun unlock() {
        keychain.locked = false
        if (record.marker == Evidence.Unreadable) record.marker = Evidence.Present
        record.writable = true
    }
}

class AppleSecureStorageTest :
    FunSpec({

        test("a saved value reads back, and an account never saved is absent") {
            val phone = Phone()
            phone.app.save("refresh_token", "secret")

            phone.app.read("refresh_token") shouldBe "secret"
            phone.app.read("never_saved") shouldBe null
        }

        test("a reinstall starts signed out, deleting before it marks, and only once") {
            val phone = Phone()
            phone.keychain.items["refresh_token"] = "previous install"

            phone.app.read("refresh_token") shouldBe null
            phone.calls shouldBe ["probe", "marker", "legacyFlag", "deleteAll", "writeMarker", "read"]

            phone.app.save("refresh_token", "new sign-in")
            phone.relaunch()
            phone.app.read("refresh_token") shouldBe "new sign-in"
            phone.calls.count { it == "deleteAll" } shouldBe 1
        }

        test("an upgrade from a version that only set the flag keeps its sign-in and gains the marker") {
            val phone = Phone()
            phone.keychain.items["refresh_token"] = "secret"
            phone.record.legacyFlag = Evidence.Present

            phone.app.read("refresh_token") shouldBe "secret"
            phone.record.marker shouldBe Evidence.Present
        }

        test("an upgrade whose marker can't be written still reads its sign-in") {
            val phone = Phone()
            phone.keychain.items["refresh_token"] = "secret"
            phone.record.legacyFlag = Evidence.Present
            phone.record.writable = false

            phone.app.read("refresh_token") shouldBe "secret"
        }

        test("a signed-in listener launched before first unlock keeps the sign-in, in the same process and the next") {
            val phone = Phone()
            phone.app.save("refresh_token", "secret")

            phone.restartLocked()
            shouldThrow<SecureStorageUnavailableException> { phone.app.read("refresh_token") }
            shouldThrow<SecureStorageUnavailableException> { phone.app.read("refresh_token") }

            phone.unlock()
            phone.app.read("refresh_token") shouldBe "secret"
            phone.relaunch()
            phone.app.read("refresh_token") shouldBe "secret"
            phone.calls shouldNotContain "deleteAll"
        }

        test("a reinstall first launched locked is settled before its first successful read") {
            val phone = Phone()
            phone.app.save("refresh_token", "previous install")
            phone.reinstall()
            phone.restartLocked()

            shouldThrow<SecureStorageUnavailableException> { phone.app.read("refresh_token") }
            phone.keychain.items shouldBe mapOf("refresh_token" to "previous install")

            phone.unlock()
            phone.app.read("refresh_token") shouldBe null

            phone.app.save("refresh_token", "new sign-in")
            phone.relaunch()
            phone.app.read("refresh_token") shouldBe "new sign-in"
        }

        test("only a Keychain that answers is ever wiped or marked") {
            val answers = [errSecSuccess, errSecItemNotFound]
            val refusals =
                [errSecInteractionNotAllowed, errSecNotAvailable, errSecAuthFailed, errSecInternalComponent, -34018, -1]

            for (status in answers + refusals) {
                val phone = Phone()
                phone.keychain.probeStatus = status
                if (status in answers) {
                    phone.app.read("refresh_token") shouldBe null
                    phone.record.marker shouldBe Evidence.Present
                } else {
                    shouldThrow<SecureStorageUnavailableException> { phone.app.read("refresh_token") }
                    phone.calls shouldBe ["probe"]
                }
            }
        }

        test("an unreadable marker is never taken for a missing one") {
            val phone = Phone()
            phone.keychain.items["refresh_token"] = "secret"
            phone.record.marker = Evidence.Unreadable

            shouldThrow<SecureStorageUnavailableException> { phone.app.read("refresh_token") }
            phone.calls shouldBe ["probe", "marker"]
        }

        test("an older flag that can't be read keeps the sign-in, once protected files are available") {
            val phone = Phone()
            phone.keychain.items["refresh_token"] = "secret"
            phone.record.legacyFlag = Evidence.Unreadable
            phone.record.writable = false
            shouldThrow<SecureStorageUnavailableException> { phone.app.read("refresh_token") }

            phone.record.writable = true
            phone.app.read("refresh_token") shouldBe "secret"
        }

        test("a wipe that fails leaves no marker and is tried again") {
            val phone = Phone()
            phone.keychain.items["refresh_token"] = "previous install"
            phone.keychain.deleteAllStatus = errSecInteractionNotAllowed

            shouldThrow<SecureStorageUnavailableException> { phone.app.read("refresh_token") }
            phone.record.marker shouldBe Evidence.Absent

            phone.keychain.deleteAllStatus = errSecItemNotFound
            phone.keychain.items.clear()
            phone.app.read("refresh_token") shouldBe null
            phone.record.marker shouldBe Evidence.Present
        }

        test("a sign-in is refused while the marker can't be written, since the next launch would delete it") {
            val phone = Phone()
            phone.record.writable = false

            shouldThrow<SecureStorageUnavailableException> { phone.app.save("refresh_token", "secret") }
            phone.keychain.items.shouldBeEmpty()
        }

        test("a save the Keychain refuses keeps the value stored before it") {
            val phone = Phone()
            phone.app.save("refresh_token", "secret")
            phone.keychain.locked = true

            shouldThrow<SecureStorageUnavailableException> { phone.app.save("refresh_token", "rotated") }

            phone.keychain.locked = false
            phone.app.read("refresh_token") shouldBe "secret"
        }

        test("an unreadable leftover item doesn't block a new sign-in") {
            val phone = Phone()
            phone.keychain.corrupt += "refresh_token"

            phone.app.save("refresh_token", "secret")
            phone.app.read("refresh_token") shouldBe "secret"
        }
    })
