package com.calypsan.listenup.client.data.remote

import com.calypsan.listenup.api.rpcNeeds
import com.calypsan.listenup.client.core.TypedAppErrorException
import com.calypsan.listenup.client.data.connection.ServerAbilities
import com.calypsan.listenup.client.data.connection.lacks
import com.calypsan.listenup.client.data.connection.unsupportedByServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.rpc.RpcCall
import kotlinx.rpc.RpcClient
import kotlinx.rpc.internal.utils.ExperimentalRpcApi

/**
 * Sends through [sender] only what the connected server knows, whoever makes the call.
 *
 * kotlinx.rpc never answers a call to a service it doesn't have, so to an older server such a call waits out its whole
 * bound, and then counts as the server being out of reach. A method it doesn't have fails as if the app were broken.
 * Both are refused here before anything is sent, with
 * [com.calypsan.listenup.api.error.TransportError.ServerTooOld].
 *
 * It goes by what the server says it supports ([serverAbilities]) and by [rpcNeeds], never by how a call failed, so a
 * fault on an up-to-date server can't pass for an old one. Until the server has said so, every call goes out.
 */
internal class KnownCallsRpcClient(
    private val sender: RpcClient,
    private val serverAbilities: () -> ServerAbilities?,
) : RpcClient {
    override suspend fun <T> call(call: RpcCall): T {
        refuseUnknown(call)
        return sender.call(call)
    }

    override fun <T> callServerStreaming(call: RpcCall): Flow<T> =
        flow {
            refuseUnknown(call)
            emitAll(sender.callServerStreaming<T>(call))
        }

    // The descriptor is the only place a call names its service.
    @OptIn(ExperimentalRpcApi::class)
    private fun refuseUnknown(call: RpcCall) {
        val service = call.descriptor.fqName.substringAfterLast('.')
        val needed = rpcNeeds(service, call.callableName) ?: return
        if (serverAbilities().lacks(needed)) throw TypedAppErrorException(unsupportedByServer(needed).error)
    }
}
