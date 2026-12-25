package com.calypsan.listenup.client.profile

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.AskOpenProfilesServer
import com.calypsan.listenup.client.design.components.LocalAskServerAgain
import com.calypsan.listenup.client.domain.repository.ServerSupportRefresh
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner

/** A tap on a grayed option asks the server of whoever has the app open, also after a switch. */
@RunWith(RobolectricTestRunner::class)
class AskOpenProfilesServerTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val asked = mutableListOf<String>()

    /** Whose screens are showing, or null while a switch has put them away. */
    private var showing by mutableStateOf<String?>(null)

    @Before
    fun setUp() {
        stopKoin()
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `after a switch a tap asks the new profile's server`() {
        composeRule.setContent {
            showing?.let { name ->
                key(name) {
                    AskOpenProfilesServer {
                        TextButton(onClick = LocalAskServerAgain.current) { Text("Bedtime") }
                    }
                }
            }
        }

        open("anna")
        composeRule.onNodeWithText("Bedtime").performClick()
        showing = null
        composeRule.waitForIdle()
        stopKoin()
        open("ben")
        composeRule.onNodeWithText("Bedtime").performClick()

        asked shouldContainExactly ["anna", "ben"]
    }

    private fun open(name: String) {
        val refresh =
            object : ServerSupportRefresh {
                override fun askAgain() {
                    asked += name
                }
            }
        val _ = startKoin { modules(module { single<ServerSupportRefresh> { refresh } }) }
        showing = name
    }
}
