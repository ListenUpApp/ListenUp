package com.calypsan.listenup.client.data.local.db

import androidx.sqlite.SQLiteDriver

/**
 * This driver, with its connections safe to close while somebody is using them. In the browser that is this very
 * driver: SQLite runs in a worker there, which takes one message at a time.
 */
internal expect fun SQLiteDriver.guardedWhileClosing(): SQLiteDriver
