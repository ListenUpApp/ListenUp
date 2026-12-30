package com.calypsan.listenup.client.navigation

import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.presentation.startup.LibraryReadiness
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class LibrarySetupStackTest :
    FunSpec({
        fun MutableList<NavKey>.after(readiness: LibraryReadiness) = apply { followLibrarySetup(readiness) }

        test("a server without a library shows setting one up, and nothing beneath it") {
            mutableListOf<NavKey>(Shell, Settings).after(LibraryReadiness.NeedsSetup) shouldBe [LibrarySetup]
        }

        test("a library made elsewhere lets them in, as soon as asking again finds it") {
            mutableListOf<NavKey>(LibrarySetup).after(LibraryReadiness.Ready) shouldBe [Shell]
            mutableListOf<NavKey>(LibrarySetup).after(LibraryReadiness.Populating(null)) shouldBe [Shell]
        }

        test("while nobody knows, everything stays where it is") {
            for (readiness in listOf(LibraryReadiness.Checking, LibraryReadiness.CheckFailed)) {
                mutableListOf<NavKey>(LibrarySetup).after(readiness) shouldBe [LibrarySetup]
                mutableListOf<NavKey>(Shell, Settings).after(readiness) shouldBe [Shell, Settings]
            }
        }

        test("a library that was there all along changes nothing") {
            mutableListOf<NavKey>(Shell, Settings).after(LibraryReadiness.Ready) shouldBe [Shell, Settings]
        }
    })
