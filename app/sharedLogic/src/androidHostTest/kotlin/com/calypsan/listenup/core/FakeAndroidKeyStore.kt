package com.calypsan.listenup.core

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import java.io.InputStream
import java.io.OutputStream
import java.security.AlgorithmParameters
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.Cipher
import javax.crypto.CipherSpi
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey

private const val KEYSTORE = "AndroidKeyStore"
private const val AES_GCM = "AES/GCM/NoPadding"

/** The Keystore calls a test can make fail, one per place the platform reports an outage. */
internal enum class KeystoreCall { GetKey, List, Generate, InitCipher, FinishCipher }

/**
 * An in-memory "AndroidKeyStore" provider: real AES-GCM under keys held by alias, with an outage a test
 * can switch on per call.
 *
 * Like the platform's, generating a key replaces whatever its alias held.
 */
internal class FakeAndroidKeyStore {
    val keys = sortedMapOf<String, SecretKey>()

    /** Every alias a key was generated under, in order. */
    val generated = mutableListOf<String>()

    /** Runs at the start of each call: throw to fail it. */
    var onCall: (KeystoreCall) -> Unit = {}

    /**
     * Android 11's `KeyStore` answers a dead daemon with "no such key" and an empty listing instead of an
     * exception; every other call still throws.
     */
    var answersEmpty: () -> Boolean = { false }

    /** Counts Keystore daemons: each KeyStore object belongs to the one that was running when it was loaded. */
    var daemon = 0
        private set

    fun restartDaemon() {
        daemon++
    }

    fun install() {
        installed = this
        check(Security.insertProviderAt(fakeProvider(), 1) == 1) { "$KEYSTORE is already installed" }
    }

    fun uninstall() {
        Security.removeProvider(KEYSTORE)
        installed = null
    }

    companion object {
        private var installed: FakeAndroidKeyStore? = null

        fun current(): FakeAndroidKeyStore = checkNotNull(installed) { "No fake Keystore is installed" }
    }
}

/** Like a platform key, it hands out no bytes, so no other cipher provider can step in when this one fails. */
private class OpaqueKey(
    val material: SecretKey,
) : SecretKey {
    override fun getAlgorithm(): String = "AES"

    override fun getFormat(): String? = null

    override fun getEncoded(): ByteArray? = null
}

/** The platform's own provider object, whose class differs by release, with every service replaced by a fake. */
private fun fakeProvider(): Provider {
    val keystorePackage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "keystore2" else "keystore"
    val provider =
        Class
            .forName("android.security.$keystorePackage.AndroidKeyStoreProvider")
            .getConstructor()
            .newInstance() as Provider
    check(provider.name == KEYSTORE) { "Unexpected provider ${provider.name}" }
    provider.clear()
    provider["KeyStore.$KEYSTORE"] = FakeKeyStoreSpi::class.java.name
    provider["KeyGenerator.AES"] = FakeKeyGeneratorSpi::class.java.name
    provider["Cipher.$AES_GCM"] = FakeCipherSpi::class.java.name
    return provider
}

internal class FakeKeyStoreSpi : KeyStoreSpi() {
    private val store = FakeAndroidKeyStore.current()
    private var loadedFrom = -1

    /** Android 11 never reconnects a loaded KeyStore to a new daemon; Keystore2, from Android 12, does. */
    private fun answersEmpty(): Boolean {
        val disconnected = Build.VERSION.SDK_INT < Build.VERSION_CODES.S && loadedFrom != store.daemon
        return disconnected || store.answersEmpty()
    }

    override fun engineGetKey(
        alias: String,
        password: CharArray?,
    ): Key? {
        store.onCall(KeystoreCall.GetKey)
        return if (answersEmpty()) null else store.keys[alias]
    }

    override fun engineAliases(): Enumeration<String> {
        store.onCall(KeystoreCall.List)
        return Collections.enumeration(if (answersEmpty()) emptyList() else store.keys.keys.toList())
    }

    override fun engineContainsAlias(alias: String) = alias in engineAliases().toList()

    override fun engineSize() = engineAliases().toList().size

    override fun engineIsKeyEntry(alias: String) = engineContainsAlias(alias)

    override fun engineDeleteEntry(alias: String) {
        store.keys.remove(alias)
    }

    override fun engineLoad(
        stream: InputStream?,
        password: CharArray?,
    ) {
        loadedFrom = store.daemon
    }

    override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null

    override fun engineGetCertificate(alias: String): Certificate? = null

    override fun engineGetCreationDate(alias: String): Date? = null

    override fun engineIsCertificateEntry(alias: String) = false

    override fun engineGetCertificateAlias(cert: Certificate?): String? = null

    override fun engineSetKeyEntry(
        alias: String,
        key: Key,
        password: CharArray?,
        chain: Array<out Certificate>?,
    ) = throw UnsupportedOperationException()

    override fun engineSetKeyEntry(
        alias: String,
        key: ByteArray,
        chain: Array<out Certificate>?,
    ) = throw UnsupportedOperationException()

    override fun engineSetCertificateEntry(
        alias: String,
        cert: Certificate,
    ) = throw UnsupportedOperationException()

    override fun engineStore(
        stream: OutputStream?,
        password: CharArray?,
    ) = throw UnsupportedOperationException()
}

internal class FakeKeyGeneratorSpi : KeyGeneratorSpi() {
    private val store = FakeAndroidKeyStore.current()
    private lateinit var alias: String

    override fun engineInit(
        params: AlgorithmParameterSpec,
        random: SecureRandom?,
    ) {
        alias = (params as KeyGenParameterSpec).keystoreAlias
    }

    override fun engineInit(random: SecureRandom?) = throw UnsupportedOperationException()

    override fun engineInit(
        keysize: Int,
        random: SecureRandom?,
    ) = throw UnsupportedOperationException()

    override fun engineGenerateKey(): SecretKey {
        store.onCall(KeystoreCall.Generate)
        val material =
            KeyGenerator
                .getInstance("AES", "SunJCE")
                .apply { init(256) }
                .generateKey()
        val key = OpaqueKey(material)
        store.keys[alias] = key
        store.generated += alias
        return key
    }
}

internal class FakeCipherSpi : CipherSpi() {
    private val store = FakeAndroidKeyStore.current()
    private val cipher = Cipher.getInstance(AES_GCM, "SunJCE")

    override fun engineInit(
        opmode: Int,
        key: Key,
        params: AlgorithmParameterSpec?,
        random: SecureRandom?,
    ) {
        store.onCall(KeystoreCall.InitCipher)
        cipher.init(opmode, (key as OpaqueKey).material, params)
    }

    override fun engineInit(
        opmode: Int,
        key: Key,
        random: SecureRandom?,
    ) = engineInit(opmode, key, null as AlgorithmParameterSpec?, random)

    override fun engineInit(
        opmode: Int,
        key: Key,
        params: AlgorithmParameters?,
        random: SecureRandom?,
    ) = throw UnsupportedOperationException()

    override fun engineDoFinal(
        input: ByteArray?,
        inputOffset: Int,
        inputLen: Int,
    ): ByteArray {
        store.onCall(KeystoreCall.FinishCipher)
        return cipher.doFinal(input, inputOffset, inputLen)
    }

    override fun engineDoFinal(
        input: ByteArray,
        inputOffset: Int,
        inputLen: Int,
        output: ByteArray,
        outputOffset: Int,
    ): Int = throw UnsupportedOperationException()

    override fun engineUpdate(
        input: ByteArray,
        inputOffset: Int,
        inputLen: Int,
    ): ByteArray = throw UnsupportedOperationException()

    override fun engineUpdate(
        input: ByteArray,
        inputOffset: Int,
        inputLen: Int,
        output: ByteArray,
        outputOffset: Int,
    ): Int = throw UnsupportedOperationException()

    override fun engineGetIV(): ByteArray? = cipher.iv

    override fun engineGetBlockSize(): Int = cipher.blockSize

    override fun engineGetOutputSize(inputLen: Int): Int = cipher.getOutputSize(inputLen)

    override fun engineGetParameters(): AlgorithmParameters? = cipher.parameters

    override fun engineSetMode(mode: String) = Unit

    override fun engineSetPadding(padding: String) = Unit
}
