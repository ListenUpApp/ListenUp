package com.calypsan.listenup.client.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.calypsan.listenup.client.design.components.LocalAskServerAgain

/** Sets [content] that may hold a grayed option, for a test with no server to ask again. */
fun ComposeContentTestRule.setOptionContent(content: @Composable () -> Unit) {
    setContent { CompositionLocalProvider(LocalAskServerAgain provides {}, content = content) }
}
