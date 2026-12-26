package com.calypsan.listenup.server.auth

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.DeviceSignInDetails
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.dto.auth.UserId
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** A device that [userId] has agreed to sign in. */
data class ApprovedDevice(
    val userId: UserId,
    val device: DeviceInfo,
)

/**
 * The devices waiting for somebody to sign them in from another one, as in the OAuth device grant (RFC 8628).
 *
 * Each has two secrets. The **user code** is on its screen: with it a signed-in person finds the request and answers
 * it. The **device secret** stays on the device, and only that collects the session. So whoever reads the code over
 * somebody's shoulder can sign the device in to their own account, but can't get into anybody else's.
 *
 * In memory, like [SocketTicketStore]: a restart costs the device a new code.
 */
class DeviceSignInRequests(
    private val clock: Clock,
    private val codes: ReadableCodeGenerator = ReadableCodeGenerator(),
    private val maxOpen: Int = MAX_OPEN,
) {
    private data class Entry(
        val userCode: String,
        val device: DeviceInfo,
        val hasOthers: Boolean,
        val expiresAt: Instant,
        val approvedBy: UserId? = null,
        val status: MutableStateFlow<DeviceSignInStatus> = MutableStateFlow(DeviceSignInStatus.WAITING),
    )

    private val mutex = Mutex()
    private val bySecret = mutableMapOf<String, Entry>()

    /** Opens a request for [device], or returns null while too many are open. */
    suspend fun open(
        device: DeviceInfo,
        hasOthers: Boolean,
    ): DeviceSignInTicket? =
        locked {
            if (bySecret.size >= maxOpen) return@locked null
            val taken = bySecret.values.mapTo(mutableSetOf()) { it.userCode }
            val userCode = generateSequence { codes.generate() }.first { it !in taken }
            val secret = URL_NO_PAD.encode(CryptographyRandom.nextBytes(SECRET_BYTES))
            val expiresAt = clock.now() + ANSWER_WITHIN
            bySecret[secret] = Entry(userCode = userCode, device = device, hasOthers = hasOthers, expiresAt = expiresAt)
            DeviceSignInTicket(userCode, secret, expiresAt.toEpochMilliseconds())
        }

    /** The request that [userCode] names, while nobody has answered it. */
    suspend fun find(userCode: String): DeviceSignInDetails? =
        locked {
            val entry = waiting(userCode)?.value ?: return@locked null
            DeviceSignInDetails(entry.device, entry.hasOthers, entry.expiresAt.toEpochMilliseconds())
        }

    /** Answers the request that [userCode] names for [userId]. False when there is none still waiting for an answer. */
    suspend fun decide(
        userCode: String,
        userId: UserId,
        approve: Boolean,
    ): Boolean =
        locked {
            val found = waiting(userCode) ?: return@locked false
            val entry = found.value
            if (approve) {
                bySecret[found.key] = entry.copy(approvedBy = userId, expiresAt = clock.now() + COLLECT_WITHIN)
            }
            entry.status.value = if (approve) DeviceSignInStatus.APPROVED else DeviceSignInStatus.DECLINED
            true
        }

    /** Hands over the approval behind [deviceSecret], once. */
    suspend fun collect(deviceSecret: String): ApprovedDevice? =
        locked {
            val entry = bySecret[deviceSecret]
            entry?.approvedBy?.let { userId ->
                bySecret.remove(deviceSecret)
                ApprovedDevice(userId, entry.device)
            }
        }

    /** Where the request behind [deviceSecret] has got to, until it gets its answer or runs out. */
    fun observe(deviceSecret: String): Flow<DeviceSignInStatus> =
        flow {
            val entry = locked { bySecret[deviceSecret] }
            if (entry == null) {
                emit(DeviceSignInStatus.EXPIRED)
                return@flow
            }
            if (entry.status.value == DeviceSignInStatus.WAITING) emit(DeviceSignInStatus.WAITING)
            val answer =
                withTimeoutOrNull(entry.expiresAt - clock.now()) {
                    entry.status.first { it != DeviceSignInStatus.WAITING }
                }
            emit(answer ?: DeviceSignInStatus.EXPIRED)
        }

    /** The request that [userCode] names and that nobody has answered, by its secret. */
    private fun waiting(userCode: String): Map.Entry<String, Entry>? {
        val code = ReadableCodeGenerator.normalize(userCode)
        return bySecret.entries.firstOrNull {
            it.value.userCode == code && it.value.status.value == DeviceSignInStatus.WAITING
        }
    }

    /** Runs [work] alone, on only those requests that haven't run out. */
    private suspend fun <T> locked(work: () -> T): T =
        mutex.withLock {
            val now = clock.now()
            bySecret.values.removeAll { it.expiresAt <= now }
            work()
        }

    companion object {
        /** Long enough to find a phone and install the app on it. */
        private val ANSWER_WITHIN = 10.minutes

        /** The device is waiting for the answer, so this only has to outlast a dropped connection. */
        private val COLLECT_WITHIN = 1.minutes

        /** Far more than any household has, and few enough that strangers can't fill the server's memory. */
        private const val MAX_OPEN = 500

        private const val SECRET_BYTES = 32
        private val URL_NO_PAD = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    }
}
