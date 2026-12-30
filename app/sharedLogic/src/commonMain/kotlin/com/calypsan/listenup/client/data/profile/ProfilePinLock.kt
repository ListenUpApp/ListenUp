package com.calypsan.listenup.client.data.profile

import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import com.calypsan.listenup.api.dto.profile.PinRecord
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

private val logger = KotlinLogging.logger {}

/** After this many wrong tries only the account's password opens the profile. */
private const val MAX_WRONG_TRIES = 3

private const val KEY_PIN_RECORD = "pin_record"
private const val KEY_PIN_WRONG_TRIES = "pin_wrong_tries"

private val recordJson = Json { ignoreUnknownKeys = true }

/** What came of trying a PIN. */
internal sealed interface PinAnswer {
    /** It is the profile's PIN. */
    data object Right : PinAnswer

    /** It is not, and [triesLeft] more may be tried. */
    data class Wrong(
        val triesLeft: Int,
    ) : PinAnswer

    /** Too many wrong ones, or a record that makes no sense: the account's password is needed. */
    data object PasswordNeeded : PinAnswer

    /** This profile has no PIN on this device. */
    data object NoPin : PinAnswer

    /** Secure storage can't be read right now. The profile stays locked, and no try is used up. */
    data object CantTell : PinAnswer
}

/**
 * This device's copy of one profile's PIN, and how many wrong ones were tried.
 *
 * It needs only [storage], a [ProfileSecureStorage], so it can answer for a profile that isn't open, without a network.
 */
internal class ProfilePinLock(
    private val storage: SecureStorage,
    private val hashing: CoroutineDispatcher = Dispatchers.Default,
) {
    private val oneAtATime = Mutex()

    /** Moves each time the PIN here is kept or forgotten, for whoever shows whether there is one. */
    val changes: StateFlow<Int>
        field = MutableStateFlow(0)

    /** Tries [pin], four digits. */
    suspend fun tryPin(pin: String): PinAnswer {
        require(isPin(pin)) { "Not a PIN" }
        return oneAtATime.withLock {
            try {
                check(pin)
            } catch (e: SecureStorageUnavailableException) {
                logger.warn(e) { "Can't read the PIN right now; the profile stays locked" }
                PinAnswer.CantTell
            }
        }
    }

    private suspend fun check(pin: String): PinAnswer {
        val stored = storage.readCredential(KEY_PIN_RECORD) ?: return PinAnswer.NoPin
        val record = decode(stored) ?: return PinAnswer.PasswordNeeded
        val wrongBefore = wrongTries()
        if (wrongBefore >= MAX_WRONG_TRIES) return PinAnswer.PasswordNeeded

        // Written down before it is checked, so killing the app at the right moment doesn't win a free try.
        val wrongNow = wrongBefore + 1
        storage.save(KEY_PIN_WRONG_TRIES, wrongNow.toString())
        if (withContext(hashing) { record.matches(pin) }) {
            storage.delete(KEY_PIN_WRONG_TRIES)
            return PinAnswer.Right
        }
        return if (wrongNow >=
            MAX_WRONG_TRIES
        ) {
            PinAnswer.PasswordNeeded
        } else {
            PinAnswer.Wrong(MAX_WRONG_TRIES - wrongNow)
        }
    }

    private suspend fun wrongTries(): Int =
        storage.readCredential(KEY_PIN_WRONG_TRIES)?.let { it.toIntOrNull() ?: MAX_WRONG_TRIES } ?: 0

    /** Whether no PIN can open the profile any more, not even the right one. False without a PIN. Costs no try. */
    suspend fun needsPassword(): Boolean =
        oneAtATime.withLock {
            val stored = storage.readCredential(KEY_PIN_RECORD)
            stored != null && (decode(stored) == null || wrongTries() >= MAX_WRONG_TRIES)
        }

    /** Whether this device has a PIN for the profile, tried too often or not. */
    suspend fun isSet(): Boolean = storage.readCredential(KEY_PIN_RECORD) != null

    /** The PIN's record on this device, or null without one, to tell a changed PIN by. */
    suspend fun record(): PinRecord? = storage.readCredential(KEY_PIN_RECORD)?.let(::decode)

    /** Keeps [record] from now on. A new one starts with no wrong tries; the one already here changes nothing. */
    suspend fun keep(record: PinRecord) =
        oneAtATime.withLock {
            if (record() == record) return@withLock
            // Both or neither: a new PIN that kept the old one's wrong tries would stay locked.
            withContext(NonCancellable) {
                storage.save(KEY_PIN_RECORD, recordJson.encodeToString(record))
                storage.delete(KEY_PIN_WRONG_TRIES)
                changes.update { it + 1 }
            }
        }

    /** Removes the PIN from this device. */
    suspend fun forget() =
        oneAtATime.withLock {
            storage.delete(KEY_PIN_RECORD)
            storage.delete(KEY_PIN_WRONG_TRIES)
            changes.update { it + 1 }
        }

    private fun decode(stored: String): PinRecord? =
        try {
            recordJson.decodeFromString<PinRecord>(stored)
        } catch (e: IllegalArgumentException) {
            logger.error(e) { "The stored PIN makes no sense; asking for the password instead" }
            null
        }
}
