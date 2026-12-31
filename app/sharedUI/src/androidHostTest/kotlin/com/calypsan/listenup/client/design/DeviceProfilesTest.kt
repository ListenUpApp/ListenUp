package com.calypsan.listenup.client.design

import com.calypsan.listenup.client.presentation.auth.SignOut
import com.calypsan.listenup.client.presentation.profiles.LeaveToAdd
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job

class DeviceProfilesTest :
    FunSpec({
        val scope = CoroutineScope(Job())
        val alone = SignOut(scope) { true }
        val offTheList = SignOut(scope) { true }

        fun device(isShared: Boolean) =
            DeviceProfiles(
                isShared = isShared,
                firstName = "Ines",
                device = "TV",
                switchProfile = {},
                signingOut = offTheList,
                leaveToAdd = { LeaveToAdd.NOT_NOW },
            )

        test("signing out of a shared device takes the profile off its list, so that the others can be reached") {
            device(isShared = true).signingOutOr(alone) shouldBeSameInstanceAs offTheList
        }

        test("signing out of a device of one's own only ends the session") {
            device(isShared = false).signingOutOr(alone) shouldBeSameInstanceAs alone
            null.signingOutOr(alone) shouldBeSameInstanceAs alone
        }
    })
