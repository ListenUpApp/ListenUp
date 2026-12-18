package com.calypsan.listenup.client.domain.repository

import kotlinx.coroutines.flow.Flow

/**
 * This device's "Let assistants use ListenUp" switch: whether assistants (Gemini, through Android's assistant
 * functions) may play the listener's books and read their library and progress here.
 *
 * Device-local and never synced: an assistant's provider may process what it is shown, so the choice is made per
 * device. Off until the listener turns it on, and off again after sign-out, so whoever signs in next starts with
 * assistants shut out.
 */
interface AssistantAccessPreference {
    /** The switch. Its first value is the stored choice, read from storage, never a default standing in for it. */
    val assistantAccessEnabled: Flow<Boolean>

    /** Turn the switch on or off. */
    suspend fun setAssistantAccessEnabled(enabled: Boolean)
}
