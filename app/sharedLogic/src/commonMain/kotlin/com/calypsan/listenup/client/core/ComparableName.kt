package com.calypsan.listenup.client.core

/** A name with case, spacing and punctuation gone: "Andy  Weir." and "andy weir" compare equal. */
internal fun comparableName(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }
