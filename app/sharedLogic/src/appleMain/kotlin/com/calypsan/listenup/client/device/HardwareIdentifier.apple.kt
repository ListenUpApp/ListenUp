package com.calypsan.listenup.client.device

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.posix.uname
import platform.posix.utsname

/** This iPhone's or iPad's hardware identifier (`iPhone18,1`), named by [appleModelName]. A simulator says `arm64`. */
@OptIn(ExperimentalForeignApi::class)
internal fun hardwareIdentifier(): String? =
    memScoped {
        val system = alloc<utsname>()
        if (uname(system.ptr) == 0) system.machine.toKString() else null
    }
