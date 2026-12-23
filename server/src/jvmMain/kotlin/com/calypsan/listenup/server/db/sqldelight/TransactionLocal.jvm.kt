package com.calypsan.listenup.server.db.sqldelight

import com.calypsan.listenup.server.db.RunningTransaction

private val jvmTransactionLocal = ThreadLocal<Any?>()

private val jvmRunningTransaction = ThreadLocal<RunningTransaction?>()

internal actual fun currentTransactionLocal(): Any? = jvmTransactionLocal.get()

internal actual fun setTransactionLocal(value: Any?) {
    jvmTransactionLocal.set(value)
}

internal actual fun currentRunningTransaction(): RunningTransaction? = jvmRunningTransaction.get()

internal actual fun setRunningTransaction(transaction: RunningTransaction?) {
    jvmRunningTransaction.set(transaction)
}
