package com.calypsan.listenup.client.data.profile

import org.kotlincrypto.hash.sha2.SHA256
import kotlin.experimental.xor

private const val BLOCK_BYTES = 64
private const val HASH_BYTES = 32
private const val INNER_PAD: Byte = 0x36
private const val OUTER_PAD: Byte = 0x5c

/**
 * PBKDF2 with HMAC-SHA256 (RFC 8018), one block: 32 bytes out.
 *
 * Written in common code so a PIN made on one platform opens on every other. The browser's own version is missing on a
 * server reached over plain http.
 */
internal fun pbkdf2HmacSha256(
    password: ByteArray,
    salt: ByteArray,
    iterations: Int,
): ByteArray {
    require(iterations > 0) { "PBKDF2 needs at least one iteration" }
    val key = if (password.size > BLOCK_BYTES) SHA256().digest(password) else password
    // Both halves of the HMAC start with the padded key, so that part is hashed once and copied from then on.
    val inner = SHA256().apply { update(key.padded(INNER_PAD)) }
    val outer = SHA256().apply { update(key.padded(OUTER_PAD)) }

    val block = ByteArray(HASH_BYTES)

    fun hmacIntoBlock(message: ByteArray) {
        inner.copy().apply { update(message) }.digestInto(block, 0)
        outer.copy().apply { update(block) }.digestInto(block, 0)
    }

    hmacIntoBlock(salt + byteArrayOf(0, 0, 0, 1))
    val result = block.copyOf()
    repeat(iterations - 1) {
        hmacIntoBlock(block)
        for (i in result.indices) result[i] = result[i] xor block[i]
    }
    return result
}

private fun ByteArray.padded(pad: Byte) = ByteArray(BLOCK_BYTES) { i -> (if (i < size) this[i] else 0) xor pad }
