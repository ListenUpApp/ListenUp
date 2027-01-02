package com.calypsan.listenup.client.presentation.error

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.UnknownError
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What to tell the reader where only an error's [code] was kept: that error's own message. A code this app doesn't
 * know, or whose message needs details that weren't kept, gets a general sentence, so nobody is ever shown a code.
 */
internal fun errorWords(code: String): String = messages[code] ?: UnknownError().message

/** The message of every error that needs no details, by its code. The sealed hierarchy lists them all itself. */
@OptIn(ExperimentalSerializationApi::class)
private val messages: Map<String, String> by lazy {
    AppError
        .serializer()
        .descriptor
        .getElementDescriptor(SUBTYPES)
        .elementNames
        .mapNotNull(::withoutDetails)
        .associate { it.code to it.message }
}

/** Where a sealed type's descriptor has its subtypes, after the name of the one it holds. */
private const val SUBTYPES = 1

/** The error called [name], or null when it can't be made without details. */
private fun withoutDetails(name: String): AppError? =
    try {
        contractJson.decodeFromJsonElement(AppError.serializer(), buildJsonObject { put("type", name) })
    } catch (_: SerializationException) {
        null
    }
