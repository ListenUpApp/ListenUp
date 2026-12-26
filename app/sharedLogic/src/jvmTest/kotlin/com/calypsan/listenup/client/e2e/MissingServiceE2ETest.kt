package com.calypsan.listenup.client.e2e

import com.calypsan.listenup.api.BookRatingService
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.client.data.connection.ConnectionEvidence
import com.calypsan.listenup.client.data.remote.ApiClientFactory
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.RpcPolicy
import com.calypsan.listenup.client.data.remote.forServer
import com.calypsan.listenup.client.di.e2e.DiWiredClientFixture
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.fake.serverRunning
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

/**
 * What a client meets when it calls a whole service the server doesn't have, against the real `:server`.
 *
 * The public mount doesn't register [BookRatingService], so for the kRPC server behind it a call to that service is
 * exactly what a call to a service added after its release is to an older server.
 */
class MissingServiceE2ETest :
    FunSpec({

        test("a server never answers a call to a service it doesn't have, and it counts as out of reach") {
            runBlocking {
                val koin = autoClose(DiWiredClientFixture.start()).koin.koin
                val evidence = ConnectionEvidence()
                val channel =
                    RpcChannel.forServer<BookRatingService>(
                        apiClientFactory = koin.get<ApiClientFactory>(),
                        serverConfig = koin.get<ServerConfig>(),
                        policy = RpcPolicy.Public,
                        evidence = evidence,
                    )

                repeat(2) {
                    channel
                        .call(timeout = 2.seconds) { ratings -> ratings.clearRating(BookId("book-1")) }
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<TransportError.OutcomeUnknown>()
                }

                // The next call to anything is cut short, as if the server had gone.
                (evidence.boundFor(15.seconds) < 15.seconds) shouldBe true
            }
        }

        test("a server known to be too old for a service is not asked, and doesn't count as out of reach") {
            runBlocking {
                val koin = autoClose(DiWiredClientFixture.start()).koin.koin
                val evidence = ConnectionEvidence()
                val server = FakeServerSupport(serverRunning("0.9.5"))
                val channel =
                    RpcChannel.forServer<BookRatingService>(
                        apiClientFactory = koin.get<ApiClientFactory>(),
                        serverConfig = koin.get<ServerConfig>(),
                        policy = RpcPolicy.Public,
                        evidence = evidence,
                        server = server,
                    )

                repeat(2) {
                    channel
                        .call(timeout = 2.seconds) { ratings -> ratings.clearRating(BookId("book-1")) }
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<TransportError.ServerTooOld>()
                }
                channel
                    .stream { it.checkExternalRatings(BookId("book-1")) }
                    .toList()
                    .single()
                    .shouldBeInstanceOf<RpcEvent.Error>()
                    .error
                    .shouldBeInstanceOf<TransportError.ServerTooOld>()

                evidence.lastDownAt.value shouldBe null
                evidence.lastUpAt.value shouldBe null
            }
        }
    })
