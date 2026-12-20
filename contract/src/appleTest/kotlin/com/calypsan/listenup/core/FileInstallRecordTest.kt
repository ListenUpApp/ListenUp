@file:OptIn(ExperimentalForeignApi::class)

package com.calypsan.listenup.core

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.posix.chmod
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite

/** Real files in a temporary directory. One with its permissions removed stands in for a protected file. */
class FileInstallRecordTest :
    FunSpec({

        class Container {
            val root = NSTemporaryDirectory().trimEnd('/') + "/install-record-${NSUUID().UUIDString}"
            val preferences = "$root/app.plist"
            var defaultsFlag = false
            val record =
                FileInstallRecord(
                    directory = "$root/Application Support",
                    preferencesFile = preferences,
                    defaultsFlag = { defaultsFlag },
                    setDefaultsFlag = { defaultsFlag = true },
                )
            val owedDeletions = FileOwedDeletions("$root/Application Support")

            init {
                NSFileManager.defaultManager.createDirectoryAtPath(
                    root,
                    withIntermediateDirectories = true,
                    attributes = null,
                    error = null,
                ) shouldBe true
            }

            fun writePreferences(flag: String) {
                val contents =
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <plist version="1.0"><dict><key>$flag</key><true/></dict></plist>
                    """.trimIndent().encodeToByteArray()
                val file = checkNotNull(fopen(preferences, "w")) { "Couldn't create $preferences" }
                contents.usePinned { fwrite(it.addressOf(0), 1.convert(), contents.size.convert(), file) } shouldBe
                    contents.size.convert()
                fclose(file) shouldBe 0
            }
        }

        fun inContainer(block: Container.() -> Unit) {
            val container = Container()
            try {
                container.block()
            } finally {
                NSFileManager.defaultManager.removeItemAtPath(container.root, error = null)
            }
        }

        test("the marker is absent until written, then present") {
            inContainer {
                record.marker() shouldBe Evidence.Absent
                record.writeMarker() shouldBe true
                record.marker() shouldBe Evidence.Present
            }
        }

        test("a marker that is there but can't be opened is unreadable, not absent") {
            inContainer {
                record.writeMarker() shouldBe true
                chmod("$root/Application Support/keychain-install-marker", 0.convert()) shouldBe 0

                record.marker() shouldBe Evidence.Unreadable
            }
        }

        test("a marker that can't be written says so") {
            inContainer {
                chmod(root, 0b101_000_000.convert()) shouldBe 0
                record.writeMarker() shouldBe false
                chmod(root, 0b111_000_000.convert()) shouldBe 0
            }
        }

        test("the older flag is found through the defaults") {
            inContainer {
                defaultsFlag = true
                record.legacyFlag() shouldBe Evidence.Present
            }
        }

        test("the older flag is found in the preferences file when the defaults read as empty") {
            inContainer {
                writePreferences(LEGACY_INSTALL_FLAG)
                record.legacyFlag() shouldBe Evidence.Present
            }
        }

        test("the older flag is absent without a preferences file, or in one that lacks it") {
            inContainer {
                record.legacyFlag() shouldBe Evidence.Absent
                writePreferences("something_else")
                record.legacyFlag() shouldBe Evidence.Absent
            }
        }

        test("a preferences file that can't be opened or parsed is unreadable") {
            inContainer {
                NSFileManager.defaultManager.createFileAtPath(preferences, contents = null, attributes = null) shouldBe true
                record.legacyFlag() shouldBe Evidence.Unreadable

                writePreferences(LEGACY_INSTALL_FLAG)
                chmod(preferences, 0.convert()) shouldBe 0
                record.legacyFlag() shouldBe Evidence.Unreadable
            }
        }

        test("the flag written for older versions is the one they look for") {
            inContainer {
                record.writeLegacyFlag()
                record.legacyFlag() shouldBe Evidence.Present
            }
        }

        test("owed deletions are none until stored, then read back, and can be emptied again") {
            inContainer {
                owedDeletions.load() shouldBe emptySet()
                owedDeletions.store(setOf("access_token", "refresh_token")) shouldBe true
                owedDeletions.load() shouldBe setOf("access_token", "refresh_token")
                owedDeletions.store(emptySet()) shouldBe true
                owedDeletions.load() shouldBe emptySet()
                evidenceOf("$root/Application Support/keychain-owed-deletions") shouldBe Evidence.Absent
                owedDeletions.store(emptySet()) shouldBe true
            }
        }

        test("a damaged record of owed deletions owes the whole sign-in") {
            val notUtf8 = byteArrayOf(0xC3.toByte(), 0x28)
            for (damage in [notUtf8, ByteArray(16), byteArrayOf()]) {
                inContainer {
                    owedDeletions.store(setOf("refresh_token")) shouldBe true
                    val file = checkNotNull(fopen("$root/Application Support/keychain-owed-deletions", "w"))
                    if (damage.isNotEmpty()) {
                        damage.usePinned { fwrite(it.addressOf(0), 1.convert(), damage.size.convert(), file) } shouldBe
                            damage.size.convert()
                    }
                    fclose(file) shouldBe 0

                    owedDeletions.load() shouldBe setOf("access_token", "refresh_token", "session_id", "user_id")
                }
            }
        }

        test("owed deletions that can't be read are unknown, not none") {
            inContainer {
                owedDeletions.store(setOf("refresh_token")) shouldBe true
                chmod("$root/Application Support/keychain-owed-deletions", 0.convert()) shouldBe 0
                owedDeletions.load() shouldBe null
            }
        }
    })
