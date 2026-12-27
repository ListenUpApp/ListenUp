package com.calypsan.listenup.client.data.profile

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import platform.Foundation.NSUserDefaults
import kotlin.uuid.Uuid

class ProfileListDefaultsTest :
    FunSpec({
        val ben = ProfileHome.Own(ProfileId("ben"))

        fun defaults() = NSUserDefaults(suiteName = "profile-list-${Uuid.random()}")

        /** A folder that isn't there: the system has emptied it. */
        fun emptied() = Path(SystemTemporaryDirectory, "emptied-${Uuid.random()}")

        test("the people on this device are still listed after the system has emptied its folder") {
            val kept = defaults()
            ProfileRegistry(emptied(), ProfileListDefaults(kept)).apply {
                add(ben)
                markOpen(ben)
            }

            val afterwards = ProfileRegistry(emptied(), ProfileListDefaults(kept))
            afterwards.last() shouldBe ben
            afterwards.profiles().map { it.home } shouldContainExactly [ProfileHome.Original, ben]
        }

        test("a list that can't be read is set aside, and the device opens as new") {
            val kept = defaults()
            val list = ProfileListDefaults(kept)
            list.write("{not json")

            ProfileRegistry(emptied(), list).last() shouldBe ProfileHome.Original
            kept.stringForKey("profiles.unreadable") shouldBe "{not json"
        }
    })
