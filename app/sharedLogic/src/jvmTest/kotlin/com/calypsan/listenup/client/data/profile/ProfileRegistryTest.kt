package com.calypsan.listenup.client.data.profile

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.writeString
import kotlin.uuid.Uuid

class ProfileRegistryTest :
    FunSpec({
        val ben = ProfileHome.Own(ProfileId("ben"))

        fun folder() = Path(SystemTemporaryDirectory, "registry-${Uuid.random()}").also { SystemFileSystem.createDirectories(it) }

        fun Path.holds(text: String) = SystemFileSystem.sink(Path(this, "profiles.json")).buffered().use { it.writeString(text) }

        test("a device from before profiles opens the original home, and nothing is written") {
            val dir = folder()

            ProfileRegistry(dir).open() shouldBe ProfileHome.Original
            ProfileRegistry(dir).homes() shouldContainExactly [ProfileHome.Original]
            SystemFileSystem.list(dir).isEmpty() shouldBe true
        }

        test("the open profile survives a restart") {
            val dir = folder()
            ProfileRegistry(dir).apply {
                add(ben)
                markOpen(ben)
            }

            ProfileRegistry(dir).open() shouldBe ben
            ProfileRegistry(dir).homes() shouldContainExactly [ProfileHome.Original, ben]
        }

        test("the first profile can be opened again") {
            val registry = ProfileRegistry(folder())
            registry.add(ben)
            registry.markOpen(ben)
            registry.markOpen(ProfileHome.Original)

            registry.open() shouldBe ProfileHome.Original
        }

        test("adding a profile twice lists it once") {
            val registry = ProfileRegistry(folder())
            registry.add(ben)
            registry.add(ben)

            registry.homes() shouldContainExactly [ProfileHome.Original, ben]
        }

        test("a profile that was never added can't be opened") {
            shouldThrow<IllegalArgumentException> { ProfileRegistry(folder()).markOpen(ben) }
        }

        test("removing the open profile falls back to the original home") {
            val registry = ProfileRegistry(folder())
            registry.add(ben)
            registry.markOpen(ben)
            registry.remove(ben)

            registry.open() shouldBe ProfileHome.Original
            registry.homes() shouldContainExactly [ProfileHome.Original]
        }

        test("an unreadable file opens the original home and is kept") {
            for (broken in ["{not json", "", """{"profiles":[{"id":"../up"}]}"""]) {
                val dir = folder()
                dir.holds(broken)

                ProfileRegistry(dir).open() shouldBe ProfileHome.Original
                SystemFileSystem.exists(Path(dir, "profiles.json.unreadable")) shouldBe true
            }
        }

        test("a file naming an open profile it doesn't list opens the original home") {
            val dir = folder()
            dir.holds("""{"open":"ben","profiles":[{"id":null}]}""")

            ProfileRegistry(dir).open() shouldBe ProfileHome.Original
        }

        test("a file from a newer version still opens") {
            val dir = folder()
            dir.holds("""{"open":"ben","profiles":[{"id":null},{"id":"ben","colour":"red"}],"later":1}""")

            ProfileRegistry(dir).open() shouldBe ben
        }
    })
