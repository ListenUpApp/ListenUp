package com.calypsan.listenup.client.domain.repository

import kotlinx.coroutines.flow.Flow

/**
 * This device's "Let assistants use ListenUp" switch: whether assistants (Gemini, through Android's assistant
 * functions) may play the listener's books and read their library and progress here.
 *
 * Device-local and never synced: an assistant's provider may process what it is shown, so the choice is made per
 * device. Off until a listener turns it on, and it belongs to that listener: it reads on only while they are the one
 * signed in, so anyone else who signs in on the device, by whatever path the last listener left, finds assistants
 * shut out. Sign-out also turns it off.
 */
interface AssistantAccessPreference {
    /**
     * Whether assistants may act for whoever is signed in now: true only while the listener who turned the switch
     * on is signed in. Nothing is emitted until storage has been read and startup has settled who is signed in, so
     * the first value is never a default standing in for the answer.
     */
    val assistantAccessEnabled: Flow<Boolean>

    /** Turn the switch on for the listener signed in now (off if nobody is), or off. */
    suspend fun setAssistantAccessEnabled(enabled: Boolean)
}
