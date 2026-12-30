package com.calypsan.listenup.client.navigation

import androidx.navigation3.runtime.NavKey
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * The player's navigation events land on the same screens wherever a player raises them — the mini-player and Now
 * Playing, or the PDF reader's strip and listening pane.
 */
class PlayerNavigationTest :
    FunSpec({
        val reader = DocumentViewer(localPath = "/cache/doc.pdf", title = "The Salt Roads")

        test("Sign in from the reader opens sign-in above it") {
            val stack = mutableListOf<NavKey>(Shell, BookDetail("b1"), reader)
            stack.playerNavigation(isLeanback = false).onOpenSignIn()
            stack shouldBe [Shell, BookDetail("b1"), reader, Login]
        }

        test("Sign in is not pushed twice") {
            val stack = mutableListOf<NavKey>(Shell, reader, Login)
            stack.playerNavigation(isLeanback = false).onOpenSignIn()
            stack shouldBe [Shell, reader, Login]
        }

        test("Sign in on a television opens the code for a phone, not the form") {
            val stack = mutableListOf<NavKey>(Shell)
            stack.playerNavigation(isLeanback = true).onOpenSignIn()
            stack shouldBe [Shell, DeviceCode]
            stack.playerNavigation(isLeanback = true).onOpenSignIn()
            stack shouldBe [Shell, DeviceCode]
        }

        test("signed in again, the page they left is back, however they signed in") {
            for (signIn in listOf(listOf<NavKey>(Login), listOf(DeviceCode), listOf(DeviceCode, Login))) {
                val stack = mutableListOf<NavKey>(Shell, BookDetail("b1")).apply { addAll(signIn) }
                stack.closeSignIn()
                stack shouldBe [Shell, BookDetail("b1")]
            }
        }

        test("there is nothing to close when nobody was signing in") {
            val stack = mutableListOf<NavKey>(Shell, BookDetail("b1"))
            stack.closeSignIn()
            stack shouldBe [Shell, BookDetail("b1")]
        }

        test("Go to book opens the book's page") {
            val stack = mutableListOf<NavKey>(Shell, reader)
            stack.playerNavigation(isLeanback = false).onNavigateToBook("b2")
            stack shouldBe [Shell, reader, BookDetail("b2")]
        }

        test("the inbox opens the admin inbox") {
            val stack = mutableListOf<NavKey>(Shell, reader)
            stack.playerNavigation(isLeanback = false).onOpenInbox()
            stack shouldBe [Shell, reader, AdminInbox]
        }

        test("a document opens the reader, remembering whether Now Playing opened it") {
            val stack = mutableListOf<NavKey>(Shell)
            stack.playerNavigation(isLeanback = false).onNavigateToDocument("/cache/doc.pdf", "The Salt Roads", true)
            stack shouldBe
                [Shell, DocumentViewer("/cache/doc.pdf", title = "The Salt Roads", opensFromNowPlaying = true)]
        }

        test("the reader is titled with the book's name, as iOS titles it, not the file's id") {
            val stack = mutableListOf<NavKey>(Shell)
            stack.playerNavigation(isLeanback = false).onNavigateToDocument("/cache/752953c7.pdf", "The Salt Roads", false)
            (stack.last() as DocumentViewer).title shouldBe "The Salt Roads"
        }
    })
