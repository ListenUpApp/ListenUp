package com.calypsan.listenup.client.data.local.db

import androidx.sqlite.SQLiteDriver

internal actual fun SQLiteDriver.guardedWhileClosing(): SQLiteDriver = this
