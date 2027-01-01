package com.calypsan.listenup.client.di.e2e

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** An address of its own, where one server or another answers, or nobody, as somebody's address at home. */
internal class OneAddress : AutoCloseable {
    private val door = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val calls = CopyOnWriteArrayList<Socket>()

    @Volatile
    private var answeringPort: Int? = null

    @Volatile
    private var isFrozen = false

    val url = "http://127.0.0.1:${door.localPort}"

    init {
        val _ = thread(isDaemon = true) { untilClosed { while (true) take(door.accept()) } }
    }

    /** From now on the server at [url] answers here, or nobody does. Whoever was connected is cut off. */
    fun answersWith(url: String?) {
        answeringPort = url?.let { URI(it).port }
        isFrozen = false
        hangUp()
    }

    /** From now on calls are taken here and nothing is ever answered. Whoever was connected stays so, and hears nothing. */
    fun freezes() {
        isFrozen = true
    }

    override fun close() {
        door.close()
        hangUp()
    }

    private fun take(caller: Socket) {
        if (isFrozen) {
            calls += caller
            return
        }
        val port = answeringPort ?: return caller.close()
        val server =
            try {
                Socket(InetAddress.getLoopbackAddress(), port)
            } catch (_: IOException) {
                return caller.close()
            }
        calls += caller
        calls += server
        pass(caller, server)
        pass(server, caller)
    }

    private fun pass(
        from: Socket,
        to: Socket,
    ) {
        val _ =
            thread(isDaemon = true) {
                untilClosed {
                    val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = from.getInputStream().read(bytes)
                        if (count < 0) break
                        if (!isFrozen) to.getOutputStream().write(bytes, 0, count)
                    }
                }
                from.close()
                to.close()
            }
    }

    private fun hangUp() {
        calls.forEach { it.close() }
        calls.clear()
    }

    /** A closed socket ends whatever was waiting on it with an [IOException], which is how [work] is told to stop. */
    private fun untilClosed(work: () -> Unit) {
        try {
            work()
        } catch (_: IOException) {
            return
        }
    }
}
