package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.client.data.local.images.StoragePaths
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.uuid.Uuid

class ProfileStoragePathsTest :
    FunSpec({
        fun device(): StoragePaths {
            val dir = Path(SystemTemporaryDirectory, "profile-paths-${Uuid.random()}")
            SystemFileSystem.createDirectories(dir)
            return object : StoragePaths {
                override val filesDir: Path = dir
            }
        }

        test("the original home is exactly where the app has always kept things") {
            val device = device()
            val paths = ProfileStoragePaths(device, ProfileHome.Original)

            paths.filesDir shouldBe device.filesDir
            paths.databasePath { "/today/listenup.db" } shouldBe "/today/listenup.db"
        }

        test("a profile's own home is a folder of its own, ready for its database") {
            val device = device()
            val paths = ProfileStoragePaths(device, ProfileHome.Own(ProfileId("p-1")))

            val expected = Path(device.filesDir, "profiles", "p-1")
            paths.filesDir shouldBe expected
            paths.databasePath { error("the original path is not this profile's") } shouldBe
                Path(expected, "listenup.db").toString()
            SystemFileSystem.exists(expected) shouldBe true
        }

        test("an id that could climb out of its folder is refused") {
            for (bad in ["", "..", "a/b", "a.b"]) {
                shouldThrow<IllegalArgumentException> { ProfileId(bad) }
            }
        }
    })
