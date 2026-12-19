package com.calypsan.listenup.core

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/** What a Keychain read answered: its `OSStatus`, and the text when there was one. */
internal data class KeychainRead(
    val status: Int,
    val value: String? = null,
)

/**
 * One service's Keychain items, by account. Every call answers with the `OSStatus` the platform gave, so
 * the decisions taken on it live in [AppleSecureStorage] and [FreshInstallCheck] and can be tested.
 */
internal interface Keychain {
    /** `errSecSuccess` when an item of the service can be read now, `errSecItemNotFound` when it has none. */
    fun probe(): Int

    fun read(account: String): KeychainRead

    /** Replaces an existing item's value in place; `errSecItemNotFound` when there is none. */
    fun update(
        account: String,
        value: String,
    ): Int

    fun add(
        account: String,
        value: String,
    ): Int

    fun delete(account: String): Int

    fun deleteAll(): Int
}

/** [Keychain] over Keychain Services. Items are readable from the first unlock after a restart. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class SystemKeychain(
    private val service: String,
) : Keychain {
    override fun probe(): Int = copyOne(account = null).status

    override fun read(account: String): KeychainRead = copyOne(account)

    override fun update(
        account: String,
        value: String,
    ): Int =
        withItems(account) { query ->
            withDictionary { attributes ->
                attributes.setContent(value)
                SecItemUpdate(query, attributes)
            }
        }

    override fun add(
        account: String,
        value: String,
    ): Int =
        withItems(account) { item ->
            item.setContent(value)
            SecItemAdd(item, null)
        }

    override fun delete(account: String): Int = withItems(account) { SecItemDelete(it) }

    override fun deleteAll(): Int = withItems(account = null) { SecItemDelete(it) }

    /** Asks for the data itself: only that fails while the Keychain is locked, attributes alone don't. */
    private fun copyOne(account: String?): KeychainRead =
        withItems(account) { query ->
            CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionarySetValue(query, kSecMatchLimit, kSecMatchLimitOne)
            memScoped {
                val result = alloc<CFTypeRefVar>()
                val status = SecItemCopyMatching(query, result.ptr)
                val data = if (status == errSecSuccess) CFBridgingRelease(result.value) as? NSData else null
                KeychainRead(status, data?.let { NSString.create(it, NSUTF8StringEncoding)?.toString() })
            }
        }

    /** [block] with a dictionary naming the service's items, or only [account]'s. */
    private inline fun <T> withItems(
        account: String?,
        block: (CFMutableDictionaryRef) -> T,
    ): T =
        withDictionary { query ->
            CFDictionarySetValue(query, kSecClass, kSecClassGenericPassword)
            query.setObject(kSecAttrService, service)
            if (account != null) query.setObject(kSecAttrAccount, account)
            block(query)
        }

    private inline fun <T> withDictionary(block: (CFMutableDictionaryRef) -> T): T {
        val dictionary =
            checkNotNull(
                CFDictionaryCreateMutable(
                    null,
                    0,
                    kCFTypeDictionaryKeyCallBacks.ptr,
                    kCFTypeDictionaryValueCallBacks.ptr,
                ),
            ) { "Core Foundation could not allocate a dictionary" }
        return try {
            block(dictionary)
        } finally {
            CFRelease(dictionary)
        }
    }

    private fun CFMutableDictionaryRef.setContent(value: String) {
        setObject(kSecValueData, value.encodeToByteArray().toNSData())
        CFDictionarySetValue(this, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlock)
    }

    /** The dictionary keeps its own reference, so the one the bridge hands over is released here. */
    private fun CFMutableDictionaryRef.setObject(
        key: CFStringRef?,
        value: Any,
    ) {
        val reference = CFBridgingRetain(value)
        CFDictionarySetValue(this, key, reference)
        CFRelease(reference)
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
    }
}
