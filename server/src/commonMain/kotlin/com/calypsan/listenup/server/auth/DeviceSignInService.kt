package com.calypsan.listenup.server.auth

import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.DeviceSignInDetails
import com.calypsan.listenup.api.dto.auth.DeviceSignInEvent
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.server.db.UserStatusColumn
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlin.time.Clock

/** How long a device waits before asking again when too many requests are open. */
private const val ASK_AGAIN_AFTER_SECONDS = 60

/** Signs a device in as whoever approved the code it shows. The codes themselves are [DeviceSignInRequests]' concern. */
class DeviceSignInService(
    private val db: ListenUpDatabase,
    private val sessionIssuer: SessionIssuer,
    private val clock: Clock,
    private val requests: DeviceSignInRequests = DeviceSignInRequests(clock),
) {
    suspend fun request(
        device: DeviceInfo,
        hasOthers: Boolean,
    ): AppResult<DeviceSignInTicket> =
        requests.open(device, hasOthers)?.let { AppResult.Success(it) }
            ?: AppResult.Failure(AuthError.RateLimited(retryAfterSeconds = ASK_AGAIN_AFTER_SECONDS))

    fun observe(deviceSecret: String): Flow<DeviceSignInEvent> =
        requests.observe(deviceSecret).map { DeviceSignInEvent(it) }

    suspend fun find(userCode: String): AppResult<DeviceSignInDetails> =
        requests.find(userCode)?.let { AppResult.Success(it) } ?: notFound()

    suspend fun decide(
        userCode: String,
        userId: UserId,
        approve: Boolean,
    ): AppResult<Unit> = if (requests.decide(userCode, userId, approve)) AppResult.Success(Unit) else notFound()

    /** Makes the session here and not on approval, so that an account closed in between gets none. */
    suspend fun collect(
        deviceSecret: String,
        userAgent: String?,
    ): AppResult<AuthSession> {
        val approved = requests.collect(deviceSecret) ?: return notFound()
        val row =
            suspendTransaction(db) {
                db.usersQueries.selectById(approved.userId.value).executeAsOneOrNull()
            }
        val user = row?.toAuthUser() ?: return notFound()
        if (user.deletedAt != null || user.status != UserStatusColumn.ACTIVE) return notFound()

        markLastLogin(db = db, clock = clock, userId = user.id, timezone = row.timezone)
        return AppResult.Success(
            sessionIssuer.issue(user = user, label = null, deviceInfo = approved.device, userAgent = userAgent),
        )
    }

    private fun notFound() = AppResult.Failure(AuthError.DeviceSignInNotFound())
}
