package com.calypsan.listenup.domain

/**
 * How ListenUp recognises a book that AI reads. The server uses it on what a scan or a match names, and the apps on
 * the contributor an older server made of that name, so both always mean the same thing.
 */
object AiNarration {
    /** The narrator Audible credits for its own AI voice, in every store. */
    const val VIRTUAL_VOICE: String = "Virtual Voice"

    /**
     * Whether [name] is [VIRTUAL_VOICE], whatever its capitals and the spaces around it. Nothing looser: "AI" and
     * "Voice" can be part of a real person's name.
     */
    fun isVirtualVoice(name: String): Boolean = name.trim().equals(VIRTUAL_VOICE, ignoreCase = true)
}
