@file:OptIn(ExperimentalForeignApi::class)

package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.client.download.excludeFromBackup
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.writeString
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUUID

/**
 * The profile list's photos come back from the server, like the avatars they are copies of, so they stay out of the
 * user's iCloud quota. The flag belongs to the folder, which goes with its person and is made again for the next.
 */
class ProfilePhotoBackupTest :
    FunSpec({
        fun isExcludedFromBackup(path: Path): Boolean =
            NSURL
                .fileURLWithPath(path.toString())
                .resourceValuesForKeys([NSURLIsExcludedFromBackupKey], error = null)
                ?.get(NSURLIsExcludedFromBackupKey) as? Boolean ?: false

        test("every profile's photo is kept out of backups, also after its folder was made again") {
            val root = Path(NSTemporaryDirectory().trimEnd('/'), "profile-photos-${NSUUID().UUIDString}")
            try {
                SystemFileSystem.createDirectories(root)
                val own = ProfileHome.Own(ProfileId("ben"))
                val registry = ProfileRegistry(root).apply { add(own) }
                val photos =
                    ProfilePhotos(
                        deviceDir = root,
                        registry = registry,
                        markServerRecoverable = { folder -> val _ = excludeFromBackup(folder.toString()) },
                    )
                val avatar = Path(root, "avatar.jpg")
                SystemFileSystem.sink(avatar).buffered().use { it.writeString("a photo") }

                val folders =
                    mapOf(
                        ProfileHome.Original to Path(root, FACE_FOLDER),
                        own to Path(profileFolder(root, own), FACE_FOLDER),
                    )

                for ([home, folder] in folders) {
                    photos.keep(home, LibraryPhoto.Here(avatar, frame = null))
                    isExcludedFromBackup(folder) shouldBe true

                    NSFileManager.defaultManager.removeItemAtPath(folder.toString(), error = null)
                    photos.keep(home, LibraryPhoto.Here(avatar, frame = null))
                    isExcludedFromBackup(folder) shouldBe true
                }
            } finally {
                NSFileManager.defaultManager.removeItemAtPath(root.toString(), error = null)
            }
        }
    })
