package com.calypsan.listenup.client.data.profile

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.DownloadState
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.buildConfigured
import com.calypsan.listenup.client.data.local.images.CommonImageStorage
import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import java.nio.file.Files

/** Two profiles on one device: what one has, the other cannot see, and closing one loses nothing. */
class ProfileIsolationTest :
    FunSpec({
        val root = Files.createTempDirectory("profile-isolation-").toFile()
        afterSpec { root.deleteRecursively() }

        val device =
            object : StoragePaths {
                override val filesDir: Path = Path(root.absolutePath)
            }

        fun open(home: ProfileHome): ListenUpDatabase =
            Room
                .databaseBuilder<ListenUpDatabase>(
                    name = ProfileStoragePaths(device, home).databasePath { "${root.absolutePath}/listenup.db" },
                ).buildConfigured(BundledSQLiteDriver())

        val download =
            DownloadEntity(
                audioFileId = "f1",
                bookId = "hidden",
                filename = "a.m4b",
                fileIndex = 0,
                state = DownloadState.COMPLETED,
                localPath = "audiobooks/hidden/f1_a.m4b",
                totalBytes = 1,
                downloadedBytes = 1,
                queuedAt = 0,
                startedAt = 0,
                completedAt = 0,
                errorMessage = null,
            )

        test("one profile's rows never appear in another's, and are there when it is opened again") {
            runTest {
                val original = open(ProfileHome.Original)
                original.downloadDao().insert(download)
                original.close()

                val anna = open(ProfileHome.Own(ProfileId("anna")))
                anna.downloadDao().getByAudioFileId("f1") shouldBe null
                anna.close()

                val again = open(ProfileHome.Original)
                again.downloadDao().getByAudioFileId("f1") shouldBe download
                again.close()
            }
        }

        test("the same book's cover is a different file for each profile") {
            fun cover(home: ProfileHome) = CommonImageStorage(ProfileStoragePaths(device, home)).getCoverPath(BookId("hidden"))

            cover(ProfileHome.Original) shouldNotBe cover(ProfileHome.Own(ProfileId("anna")))
        }
    })
