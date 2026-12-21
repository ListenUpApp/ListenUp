package com.calypsan.listenup.client.features.admin

import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.presentation.admin.AdminSettingsUiState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** Which failures the Administration screen says itself: only the one nothing else reports. */
class AdminSettingsErrorsTest :
    FunSpec({
        val offline = TransportError.NetworkUnavailable()

        test("settings that didn't load are this screen's to say") {
            AdminSettingsUiState.Error(offline).unreportedError() shouldBe offline
        }

        test("a change that failed is left to the app-wide snackbar") {
            AdminSettingsUiState.Ready(error = offline).unreportedError().shouldBeNull()
        }
    })
