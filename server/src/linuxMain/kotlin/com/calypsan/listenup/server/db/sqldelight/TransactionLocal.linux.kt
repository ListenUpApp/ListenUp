package com.calypsan.listenup.server.db.sqldelight

import com.calypsan.listenup.server.db.RunningTransaction
import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private var nativeTransactionLocal: Any? = null

@ThreadLocal
private var nativeRunningTransaction: RunningTransaction? = null

internal actual fun currentTransactionLocal(): Any? = nativeTransactionLocal

internal actual fun setTransactionLocal(value: Any?) {
    nativeTransactionLocal = value
}

internal actual fun currentRunningTransaction(): RunningTransaction? = nativeRunningTransaction

internal actual fun setRunningTransaction(transaction: RunningTransaction?) {
    nativeRunningTransaction = transaction
}
