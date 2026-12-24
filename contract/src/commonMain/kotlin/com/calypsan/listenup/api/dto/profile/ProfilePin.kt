package com.calypsan.listenup.api.dto.profile

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val hexDigits = ('0'..'9') + ('a'..'f')

private fun String.isHex(length: Int) = this.length == length && all { it in hexDigits }

/**
 * What is kept of an account's PIN, so its owner's devices can check one offline. Never the PIN.
 *
 * A device turns the PIN and [salt] into a key with [iterations] rounds of PBKDF2-HMAC-SHA256; [verifier] is the SHA-256
 * of that key. Reading the record is therefore not enough to prove the PIN ([PinProof.CurrentPin] sends the key). The
 * PIN has only four digits, so whoever holds the record can still guess it: it goes to its owner's sessions only.
 *
 * [salt] and [verifier] are lowercase hex. [iterations] has a ceiling so a record can't hang the device that checks it.
 */
@Serializable
@SerialName("PinRecord")
data class PinRecord(
    @SerialName("salt") val salt: String,
    @SerialName("iterations") val iterations: Int,
    @SerialName("verifier") val verifier: String,
) {
    init {
        require(salt.isHex(SALT_BYTES * 2)) { "salt must be $SALT_BYTES bytes of lowercase hex" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "iterations out of range" }
        require(verifier.isHex(KEY_BYTES * 2)) { "verifier must be $KEY_BYTES bytes of lowercase hex" }
    }

    companion object {
        /** Length of the salt. */
        const val SALT_BYTES = 16

        /** Length of the key, and of its hash. */
        const val KEY_BYTES = 32

        /** The fewest rounds a server accepts. */
        const val MIN_ITERATIONS = 10_000

        /** The most rounds a device will do. */
        const val MAX_ITERATIONS = 1_000_000
    }
}

/** Shows that whoever sets a PIN is the account's owner, not someone holding a device that was left open. */
@Serializable
sealed interface PinProof {
    /** The account's password. The only proof there is for a first PIN. */
    @Serializable
    @SerialName("PinProof.AccountPassword")
    data class AccountPassword(
        @SerialName("password") val password: String,
    ) : PinProof

    /** The key the current PIN gives with the stored salt and rounds, in lowercase hex; see [PinRecord]. */
    @Serializable
    @SerialName("PinProof.CurrentPin")
    data class CurrentPin(
        @SerialName("key") val key: String,
    ) : PinProof {
        init {
            require(key.isHex(PinRecord.KEY_BYTES * 2)) { "key must be ${PinRecord.KEY_BYTES} bytes of lowercase hex" }
        }
    }
}

/** Sets or changes the caller's PIN to [pin], given [proof]. */
@Serializable
@SerialName("SetPinRequest")
data class SetPinRequest(
    @SerialName("pin") val pin: PinRecord,
    @SerialName("proof") val proof: PinProof,
)
