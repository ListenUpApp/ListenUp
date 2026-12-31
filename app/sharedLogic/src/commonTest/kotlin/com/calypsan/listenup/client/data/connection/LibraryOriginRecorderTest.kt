package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.test.fake.AnsweringServer
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private class Launch(
    private val scope: TestScope,
    storage: InMemorySecureStorage,
) {
    val server = AnsweringServer()
    val settings = SettingsRepositoryImpl(storage, lazyOf(FakeAuthSession()), allowsFallback = { _, _ -> true })
    private val engine = SyncEngineState()

    init {
        LibraryOriginRecorder(engine, settings, server, scope.backgroundScope).start()
        scope.runCurrent()
    }

    fun connect() {
        engine.setConnection(ConnectionState.Connected(lastEventId = null))
        scope.runCurrent()
    }
}

class LibraryOriginRecorderTest :
    FunSpec({
        test("a library is labelled with the device's server as soon as the app starts") {
            runTest {
                val storage = InMemorySecureStorage().apply { save("connected_server_id", "server-a") }

                Launch(this, storage).settings.getLibraryServerId() shouldBe "server-a"
            }
        }

        test("a label that is there stands, whatever the device is connected to") {
            runTest {
                val storage = InMemorySecureStorage()
                storage.save("server_url", "http://192.168.1.10:8080")
                storage.save("connected_server_id", "server-b")
                storage.save("library_server_id", "server-a")
                val launch = Launch(this, storage)

                launch.connect()

                launch.settings.getLibraryServerId() shouldBe "server-a"
            }
        }

        test("where nothing was ever noted, the server that accepts the session is") {
            runTest {
                val storage = InMemorySecureStorage().apply { save("server_url", "http://192.168.1.10:8080") }
                val launch = Launch(this, storage)
                launch.settings.getLibraryServerId() shouldBe null

                launch.connect()

                launch.settings.getLibraryServerId() shouldBe launch.server.instanceId
            }
        }
    })
