package com.calypsan.listenup.server.readingorder

import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.server.auth.JwtConfiguration
import com.calypsan.listenup.server.foundation.FoundationDeps
import com.calypsan.listenup.server.foundation.foundationServer
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.server.routing.routing
import kotlinx.rpc.krpc.ktor.client.installKrpc
import kotlinx.rpc.krpc.ktor.client.rpc
import kotlinx.rpc.krpc.ktor.client.rpcConfig
import kotlinx.rpc.krpc.ktor.server.rpc
import kotlinx.rpc.krpc.serialization.json.json
import kotlinx.rpc.registerService
import kotlinx.rpc.withService

private const val JWT_SECRET_LEN = 32

/**
 * Native (linuxX64) proof that the calls about parts of books survive kotlinx.rpc on the server `server.kexe` runs: a
 * parameter without a generated serializer fails there and nowhere else. The service is a stub; the transport is on trial.
 */
class ReadingOrderPartsNativeRpcTest :
    FunSpec({
        test("a part and a mark arrive as they were sent over native krpc") {
            val received = mutableListOf<List<Any?>>()
            val server =
                foundationServer(
                    port = 0,
                    deps =
                        FoundationDeps(
                            JwtConfiguration("x".repeat(JWT_SECRET_LEN), "listenup", "listenup-client"),
                            sessionLiveness = { _, _ -> true },
                        ),
                ) {
                    routing {
                        rpc("/api/rpc/public") {
                            rpcConfig { serialization { json(contractJson) } }
                            registerService<ReadingOrderService> { RecordingOrders(received) }
                        }
                    }
                }
            server.start(wait = false)
            try {
                val port =
                    server.engine
                        .resolvedConnectors()
                        .first()
                        .port
                val client =
                    HttpClient(ClientCIO) {
                        install(ClientWebSockets)
                        installKrpc()
                    }
                try {
                    val rpc =
                        client.rpc("ws://127.0.0.1:$port/api/rpc/public") {
                            rpcConfig { serialization { json(contractJson) } }
                        }
                    val service = rpc.withService<ReadingOrderService>()
                    val order = ReadingOrderId("ro")
                    val entry = ReadingOrderEntryId("p1")
                    val part =
                        ReadingOrderPart(
                            bookId = BookId("tales"),
                            name = "Glass Harbour",
                            first = ReadingOrderPartChapter(61, "Prologue", 1_000),
                            last = ReadingOrderPartChapter(82, "Epilogue", 9_000),
                        )

                    service.addReadingOrderPart(order, entry, part) shouldBe AppResult.Success(Unit)
                    service.changeReadingOrderPart(order, entry, part) shouldBe AppResult.Success(Unit)
                    service.restoreReadingOrderPart(order, entry) shouldBe AppResult.Success(Unit)
                    service.markReadingOrderPart(entry, finishedAt = 5, countsFrom = null) shouldBe AppResult.Success(Unit)

                    received shouldBe [[order, entry, part], [order, entry, part], [order, entry], [entry, 5L, null]]
                } finally {
                    client.close()
                }
            } finally {
                server.stop(0, 0)
            }
        }
    })

/** Records what each call about a part was given; nothing else is called. */
private class RecordingOrders(
    private val received: MutableList<List<Any?>>,
) : ReadingOrderService {
    override suspend fun addReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> = record(id, entryId, part)

    override suspend fun changeReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> = record(id, entryId, part)

    override suspend fun restoreReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> = record(id, entryId)

    override suspend fun markReadingOrderPart(
        entryId: ReadingOrderEntryId,
        finishedAt: Long?,
        countsFrom: Long?,
    ): AppResult<Unit> = record(entryId, finishedAt, countsFrom)

    override suspend fun createReadingOrder(
        id: ReadingOrderId,
        seriesId: SeriesId,
        name: String,
    ): AppResult<Unit> = unused()

    override suspend fun renameReadingOrder(
        id: ReadingOrderId,
        name: String,
    ): AppResult<Unit> = unused()

    override suspend fun deleteReadingOrder(id: ReadingOrderId): AppResult<Unit> = unused()

    override suspend fun addBookToReadingOrder(
        id: ReadingOrderId,
        bookId: BookId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> = unused()

    override suspend fun removeReadingOrderEntry(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> = unused()

    override suspend fun reorderReadingOrder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> = unused()

    override suspend fun chooseReadingOrder(
        seriesId: SeriesId,
        choice: ReadingOrderChoice,
    ): AppResult<Unit> = unused()

    override suspend fun clearReadingOrderChoice(seriesId: SeriesId): AppResult<Unit> = unused()

    override suspend fun followerCount(id: ReadingOrderId): AppResult<Int> = unused()

    private fun record(vararg sent: Any?): AppResult<Unit> {
        received += sent.toList()
        return AppResult.Success(Unit)
    }

    private fun unused(): Nothing = error("not part of this test")
}
