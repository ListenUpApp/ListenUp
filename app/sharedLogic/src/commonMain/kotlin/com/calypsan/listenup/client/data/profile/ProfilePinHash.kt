package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.dto.profile.PinRecord
import org.kotlincrypto.hash.sha2.SHA256
import kotlin.uuid.Uuid

private const val PIN_DIGITS = 4

/** Kept with each PIN, so it can be raised without touching the ones already made. Aimed at under half a second on a TV. */
private const val ITERATIONS = 50_000

/** Whether [pin] is four digits. */
internal fun isPin(pin: String): Boolean = pin.length == PIN_DIGITS && pin.all { it in '0'..'9' }

/** What to keep of a new [pin]. The salt is random, so two people with one PIN have different records. */
internal fun newPinRecord(pin: String): PinRecord {
    require(isPin(pin)) { "A PIN is $PIN_DIGITS digits" }
    val salt = Uuid.random().toByteArray()
    return PinRecord(
        salt = salt.toHexString(),
        iterations = ITERATIONS,
        verifier = verifierOf(pbkdf2HmacSha256(pin.encodeToByteArray(), salt, ITERATIONS)),
    )
}

/** The key [pin] gives with this record's salt and rounds, in hex. It proves the PIN to the server, so it is never stored. */
internal fun PinRecord.keyFor(pin: String): String = derive(pin).toHexString()

/** Whether [pin] is the one this record was made from. */
internal fun PinRecord.matches(pin: String): Boolean = verifierOf(derive(pin)) == verifier

private fun PinRecord.derive(pin: String) = pbkdf2HmacSha256(pin.encodeToByteArray(), salt.hexToByteArray(), iterations)

private fun verifierOf(key: ByteArray): String = SHA256().digest(key).toHexString()
