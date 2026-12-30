package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.dto.image.ImageFrame
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private val closeUp = ImageFrame(focusX = 0.4, focusY = 0.3, zoom = 2.0)

/** What the profile list has to draw people with while their libraries are closed. */
class ProfilePhotosTest :
    FunSpec({
        test("a photo is there as soon as the open library has it, though the app is killed") {
            runTest {
                val app = FakeDevice(this).shared()
                app.anna.photo.value = photo("anna", closeUp)
                eventually { app.drawn(annasHome) == "anna" }

                val restarted = app.restarted()
                restarted.drawn(annasHome) shouldBe "anna"
                restarted.listed(annasHome).photo?.frame shouldBe closeUp
                restarted.drawn(bensHome) shouldBe null
            }
        }

        test("a new photo, a new frame and a new name follow while the library is open") {
            runTest {
                val app = FakeDevice(this).shared()
                app.anna.photo.value = photo("before")
                eventually { app.drawn(annasHome) == "before" }
                val before = app.device.photoOf(app.listed(annasHome))

                app.anna.photo.value = photo("after")
                eventually { app.drawn(annasHome) == "after" }
                app.device.photoOf(app.listed(annasHome)) shouldNotBe before
                SystemFileSystem.list(Path(app.folder, FACE_FOLDER)) shouldHaveSize 1

                app.anna.photo.value = photo("after", closeUp)
                eventually { app.listed(annasHome).photo?.frame == closeUp }

                app.anna.signedIn = annaHerself.copy(name = "Anna Holm")
                eventually { app.listed(annasHome).person?.name == "Anna Holm" }
                app.drawn(annasHome) shouldBe "after"
            }
        }

        test("a photo that is being fetched again stays, and one taken away goes with its file") {
            runTest {
                val app = FakeDevice(this).shared()
                app.anna.photo.value = photo("anna")
                eventually { app.drawn(annasHome) == "anna" }

                app.anna.photo.value = LibraryPhoto.NotHere
                app.device.showList()
                app.drawn(annasHome) shouldBe "anna"

                app.device.open(annasHome, DEVICE_PIN)
                app.anna.photo.value = LibraryPhoto.None
                eventually { app.listed(annasHome).photo == null }
                eventually { SystemFileSystem.list(Path(app.folder, FACE_FOLDER)).isEmpty() }
            }
        }

        test("a profile from before photos has its own once it has been open") {
            runTest {
                val app = FakeDevice(this).shared()
                app.accounts
                    .getValue("ben")
                    .photo.value = photo("ben")
                app.device.showList()
                app.drawn(bensHome) shouldBe null

                app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                eventually { app.drawn(bensHome) == "ben" }
            }
        }

        test("someone alone on a phone is remembered with their photo when their library closes") {
            runTest {
                val app = FakeDevice(this)
                app.anna.photo.value = photo("anna")
                runCurrent()
                app.listed(annasHome).photo shouldBe null

                app.device.showList()
                app.drawn(annasHome) shouldBe "anna"
            }
        }

        test("the same person on two servers has two photos") {
            runTest {
                val app = FakeDevice(this).shared()
                app.accounts.getValue("ben").apply {
                    signedIn = annaHerself
                    photo.value = photo("on the other server")
                }
                app.anna.photo.value = photo("on this server")
                app.device.showList()
                app.device.open(bensHome, DEVICE_PIN)
                app.device.showList()

                app.drawn(annasHome) shouldBe "on this server"
                app.drawn(bensHome) shouldBe "on the other server"
            }
        }

        test("whoever comes to live in a home is not shown with the last one's photo") {
            runTest {
                val app = FakeDevice(this).shared()
                app.anna.photo.value = photo("anna")
                eventually { app.drawn(annasHome) == "anna" }

                app.registry.describe(annasHome, cat)
                app.drawn(annasHome) shouldBe null
            }
        }

        test("signing out and removing erase the copy") {
            runTest {
                val app = FakeDevice(this).shared()
                app.anna.photo.value = photo("anna")
                app.accounts
                    .getValue("ben")
                    .photo.value = photo("ben")
                eventually { app.drawn(annasHome) == "anna" }
                app.device.showList()
                app.device.open(bensHome, DEVICE_PIN)
                eventually { app.drawn(bensHome) == "ben" }

                app.device.signOut() shouldBe DeviceAnswer.Done
                SystemFileSystem.exists(profileFolder(app.folder, bensHome)) shouldBe false
                app.device.remove(annasHome) shouldBe DeviceAnswer.Done
                SystemFileSystem.exists(Path(app.folder, FACE_FOLDER)) shouldBe false
            }
        }

        test("a copy the system took away leaves the initials") {
            runTest {
                val app = FakeDevice(this).shared()
                app.anna.photo.value = photo("anna")
                app.device.showList()
                SystemFileSystem.delete(app.device.photoOf(app.listed(annasHome)).shouldNotBeNull())

                app.drawn(annasHome) shouldBe null
                app.registry.profiles() shouldHaveSize 2
            }
        }

        test("a file that vanishes before it is copied leaves the photo before it, and the list opens") {
            runTest {
                val app = FakeDevice(this).shared()
                app.anna.photo.value = photo("anna")
                eventually { app.drawn(annasHome) == "anna" }

                app.anna.photo.value = LibraryPhoto.Here(Path(app.folder, "gone.jpg"), frame = null)
                app.device.showList() shouldBe DeviceAnswer.Done
                app.drawn(annasHome) shouldBe "anna"
                app.uncaught.shouldBeEmpty()
            }
        }
    })

private val FakeDevice.anna get() = accounts.getValue("anna")

/** What the list would draw [home]'s person with. */
private fun FakeDevice.drawn(home: ProfileHome): String? =
    device.photoOf(listed(home))?.let { file -> SystemFileSystem.source(file).buffered().use { it.readString() } }

private fun photo(
    content: String,
    frame: ImageFrame? = null,
): LibraryPhoto {
    val file = Path(SystemTemporaryDirectory, "photo-${Uuid.random()}.jpg")
    SystemFileSystem.sink(file).buffered().use { it.writeString(content) }
    return LibraryPhoto.Here(file, frame)
}

/** The copying is done on real threads, which the test's own time doesn't wait for. */
private suspend fun TestScope.eventually(isSo: () -> Boolean) =
    withContext(Dispatchers.Default) {
        withTimeout(5.seconds) {
            while (true) {
                withContext(this@eventually.coroutineContext) { runCurrent() }
                if (isSo()) break
                delay(5.milliseconds)
            }
        }
    }
