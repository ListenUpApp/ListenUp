package com.calypsan.listenup.client.navigation

import com.calypsan.listenup.client.data.repository.ShortcutAction
import com.calypsan.listenup.client.features.admin.AdminFocus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * Which screen a notification tap, shade tap or launcher shortcut opens.
 *
 * `PushRoutingContractTest` and `NotificationTapRoutingTest` pin everything up to the
 * [ShortcutAction]; this pins the last hop, from the action to the screens it stacks on the shell.
 */
class ShortcutDestinationTest :
    FunSpec({
        test("a book shortcut opens that book") {
            ShortcutAction.NavigateToBook(bookId = "b-stormlight").screensAboveShell() shouldBe
                [BookDetail(bookId = "b-stormlight")]
        }

        test("an import shortcut opens the import flow, over Backups") {
            ShortcutAction.NavigateToAbsImport(importId = "imp-1").screensAboveShell() shouldBe
                [AdminBackups, ImportFlow]
        }

        test("a pending-approval shortcut opens Admin on its pending requests, where the decision is made") {
            ShortcutAction.NavigateToPendingApprovals(userId = "u-ada").screensAboveShell() shouldBe
                [Admin(focus = AdminFocus.PENDING_REGISTRATIONS)]
        }

        test("a Hardcover reconnect shortcut opens Settings, then Hardcover") {
            ShortcutAction.NavigateToHardcoverSettings.screensAboveShell() shouldBe [HardcoverSettings()]
        }

        test("an unusable API token shortcut opens Admin on the Hardcover token") {
            ShortcutAction.NavigateToAdminHardcoverToken.screensAboveShell() shouldBe
                [Admin(focus = AdminFocus.HARDCOVER_TOKEN)]
        }

        test("a profile shortcut opens that listener's profile") {
            ShortcutAction.NavigateToUserProfile(userId = "u-ada").screensAboveShell() shouldBe
                [UserProfile(userId = "u-ada")]
        }

        test("the actions that play rather than navigate open no screen") {
            [
                ShortcutAction.Resume,
                ShortcutAction.PlayBook(bookId = "b1"),
                ShortcutAction.Search(),
                ShortcutAction.SleepTimer(timerMinutes = 15),
                ShortcutAction.OpenLibrary,
            ].forEach { it.screensAboveShell().shouldBeEmpty() }
        }
    })
