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

            ProfileRegistry(dir).last() shouldBe ProfileHome.Original
            ProfileRegistry(dir).profiles().map { it.home } shouldContainExactly [ProfileHome.Original]
            SystemFileSystem.list(dir).isEmpty() shouldBe true
        }

        test("the open profile survives a restart") {
            val dir = folder()
            ProfileRegistry(dir).apply {
                add(ben)
                markOpen(ben)
            }

            ProfileRegistry(dir).last() shouldBe ben
            ProfileRegistry(dir).profiles().map { it.home } shouldContainExactly [ProfileHome.Original, ben]
        }

        test("the first profile can be opened again") {
            val registry = ProfileRegistry(folder())
            registry.add(ben)
            registry.markOpen(ben)
            registry.markOpen(ProfileHome.Original)

            registry.last() shouldBe ProfileHome.Original
        }

        test("adding a profile twice lists it once") {
            val registry = ProfileRegistry(folder())
            registry.add(ben)
            registry.add(ben)

            registry.profiles().map { it.home } shouldContainExactly [ProfileHome.Original, ben]
        }

        test("a profile that was never added can't be opened") {
            shouldThrow<IllegalArgumentException> { ProfileRegistry(folder()).markOpen(ben) }
        }

        test("removing the open profile leaves the others") {
            val registry = ProfileRegistry(folder())
            registry.add(ben)
            registry.markOpen(ben)
            registry.remove(ben)

            registry.last() shouldBe ProfileHome.Original
            registry.profiles().map { it.home } shouldContainExactly [ProfileHome.Original]
        }

        test("the first profile can go like any other, but not the last one left") {
            val registry = ProfileRegistry(folder())
            registry.add(ben)
            registry.remove(ProfileHome.Original)

            registry.last() shouldBe ben
            shouldThrow<IllegalArgumentException> { registry.remove(ben) }
        }

        test("a device with one profile opens it, and one with more shows the list") {
            val registry = ProfileRegistry(folder())
            registry.atStart() shouldBe ProfileHome.Original

            registry.add(ben)
            registry.markOpen(ben)
            registry.atStart() shouldBe null
        }

        test("a list from before photos reads, and so does one whose photos make no sense") {
            val version = "a".repeat(64)
            val photos =
                mapOf(
                    """""" to null,
                    ""","photo":null""" to null,
                    ""","photo":"anna.jpg"""" to null,
                    ""","photo":{"version":7}""" to null,
                    ""","photo":{"version":"../../listenup.db"}""" to null,
                    ""","photo":{"version":"$version","frame":{"focusX":0.5}}""" to null,
                    ""","photo":{"version":"$version","frame":{"focusX":0.5,"focusY":9.0,"zoom":1.0}}""" to null,
                    ""","photo":{"version":"$version","shape":"star"}""" to KeptPhoto(version),
                )
            for ([photo, expected] in photos) {
                val dir = folder()
                dir.holds(
                    """{"profiles":[{"id":null,"person":{"userId":"u","name":"Anna","email":"a@example.com"}$photo},{"id":"ben"}]}""",
                )
                val [anna, other] = ProfileRegistry(dir).profiles()
                anna.person?.name shouldBe "Anna"
                anna.photo shouldBe expected
                other.home shouldBe ben
            }
        }

        test("one person left behind the list stays there until they have been let in") {
            val registry = ProfileRegistry(folder())
            registry.add(ben)
            registry.markOpen(ben)
            registry.remove(ProfileHome.Original)
            registry.atStart() shouldBe null

            registry.markOpen(ben)
            registry.atStart() shouldBe ben
        }

        test("a device that always asks who is listening does so once it knows of somebody") {
            val registry = ProfileRegistry(folder())
            registry.atStart(alwaysAsks = true) shouldBe ProfileHome.Original

            registry.describe(ProfileHome.Original, annaHerself)
            registry.atStart(alwaysAsks = true) shouldBe null
            registry.atStart() shouldBe ProfileHome.Original

            registry.describe(ProfileHome.Original, null)
            registry.atStart(alwaysAsks = true) shouldBe ProfileHome.Original
        }

        test("a damaged file puts everyone with a folder back on the list, behind their PINs") {
            val dir = folder()
            SystemFileSystem.createDirectories(profileFolder(dir, ben))
            dir.holds("{not json")

            ProfileRegistry(dir).profiles().map { it.home } shouldContainExactly [ProfileHome.Original, ben]
            ProfileRegistry(dir).atStart() shouldBe null
        }

        test("a list that is gone altogether doesn't open the first library past the others") {
            val dir = folder()
            SystemFileSystem.createDirectories(profileFolder(dir, ben))

            ProfileRegistry(dir).profiles().map { it.home } shouldContainExactly [ProfileHome.Original, ben]
            ProfileRegistry(dir).atStart() shouldBe null
        }

        test("an unreadable file opens the original home and is kept") {
            for (broken in ["{not json", "", """{"profiles":[{"id":"../up"}]}"""]) {
                val dir = folder()
                dir.holds(broken)

                ProfileRegistry(dir).last() shouldBe ProfileHome.Original
                SystemFileSystem.exists(Path(dir, "profiles.json.unreadable")) shouldBe true
            }
        }

        test("a file naming an open profile it doesn't list opens the original home") {
            val dir = folder()
            dir.holds("""{"open":"ben","profiles":[{"id":null}]}""")

            ProfileRegistry(dir).last() shouldBe ProfileHome.Original
        }

        test("a file from a newer version still opens") {
            val dir = folder()
            dir.holds("""{"open":"ben","profiles":[{"id":null},{"id":"ben","colour":"red"}],"later":1}""")

            ProfileRegistry(dir).last() shouldBe ben
        }
    })
