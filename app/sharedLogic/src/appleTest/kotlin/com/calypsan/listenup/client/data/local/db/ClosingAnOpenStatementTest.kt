package com.calypsan.listenup.client.data.local.db

import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID

/**
 * Closing a connection closes its statements while it holds the connection's lock, which each statement takes again.
 * That lock is another one here than on the JVM, where `ClosingADatabaseInUseTest` covers the rest.
 */
class ClosingAnOpenStatementTest :
    FunSpec({
        test("a statement left open ends with its connection, and so does the transaction it was in") {
            val file = NSTemporaryDirectory().trimEnd('/') + "/notes-${NSUUID().UUIDString}.db"
            val driver = BundledSQLiteDriver().guardedWhileClosing()
            try {
                val connection = driver.open(file)
                connection.execSQL("CREATE TABLE note (text TEXT)")
                connection.execSQL("BEGIN IMMEDIATE")
                val statement = connection.prepare("INSERT INTO note VALUES ('unfinished') RETURNING text")
                statement.step() shouldBe true

                connection.close()

                shouldThrow<SQLiteException> { statement.step() }
                connection.inTransaction() shouldBe false
                val next = driver.open(file)
                next.execSQL("INSERT INTO note VALUES ('next')")
                next.prepare("SELECT count(*) FROM note").use { count ->
                    count.step() shouldBe true
                    count.getLong(0) shouldBe 1L
                }
                next.close()
            } finally {
                SystemFileSystem.delete(Path(file), mustExist = false)
            }
        }
    })
