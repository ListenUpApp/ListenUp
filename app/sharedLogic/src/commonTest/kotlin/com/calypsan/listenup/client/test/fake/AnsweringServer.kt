package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.VerifiedServer
import kotlinx.coroutines.CompletableDeferred

/** A server that says what a test makes it: when it answers, whether it does, and as which version. */
internal class AnsweringServer : InstanceRepository {
    var isUp = true
    var answersAfter: CompletableDeferred<Unit>? = null
    var instanceId = "server-1"
    var version = "0.9.20"
    var features: Set<String> = []
    val askedAt = mutableListOf<String>()

    override suspend fun verifyServer(baseUrl: String): AppResult<VerifiedServer> {
        askedAt += baseUrl
        val info =
            ServerInfo(
                name = "ListenUp",
                version = version,
                apiVersion = "v1",
                setupRequired = false,
                instanceId = instanceId,
                features = features,
            )
        answersAfter?.await()
        if (!isUp) return AppResult.Failure(TransportError.NetworkUnavailable(debugInfo = "down"))
        return AppResult.Success(VerifiedServer(serverInfo = info, verifiedUrl = baseUrl))
    }

    override suspend fun getServerInfo(forceRefresh: Boolean): AppResult<ServerInfo> =
        error("asks at the local address only")

    override suspend fun findReachableUrl(urls: List<String>): String? = error("not used")
}
