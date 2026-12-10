package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.remote.RpcDispatch
import com.calypsan.listenup.client.data.remote.RpcPolicy
import kotlin.reflect.KClass

/**
 * The [com.calypsan.listenup.client.data.remote.RpcChannel] constructor arguments that `rpcChannel()`
 * builds inline instead of resolving from the graph. Koin's `verify()` reads a class's constructor, not
 * the definition that calls it, so every module that declares a channel lists these as extra types.
 */
internal val RPC_CHANNEL_INLINE_ARGUMENTS: List<KClass<*>> = listOf(RpcDispatch::class, RpcPolicy::class)
