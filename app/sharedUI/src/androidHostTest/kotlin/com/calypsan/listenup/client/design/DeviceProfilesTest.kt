package com.calypsan.listenup.client.design

import com.calypsan.listenup.client.presentation.profiles.LeaveToAdd
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly

class DeviceProfilesTest :
    FunSpec({
        fun signOutCalls(profiles: (MutableList<String>) -> DeviceProfiles?): List<String> {
            val calls = mutableListOf<String>()
            profiles(calls).signOutOr { calls += "alone" }()
            return calls
        }

        fun device(
            isShared: Boolean,
            calls: MutableList<String>,
        ) = DeviceProfiles(
            isShared = isShared,
            firstName = "Ines",
            device = "TV",
            switchProfile = {},
            signOut = { calls += "off the list" },
            leaveToAdd = { LeaveToAdd.NOT_NOW },
        )

        test("signing out of a shared device takes the profile off its list, so that the others can be reached") {
            signOutCalls { device(isShared = true, calls = it) } shouldContainExactly ["off the list"]
        }

        test("signing out of a device of one's own only ends the session") {
            signOutCalls { device(isShared = false, calls = it) } shouldContainExactly ["alone"]
            signOutCalls { null } shouldContainExactly ["alone"]
        }
    })
