package com.calypsan.listenup.client.data.discovery

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

private class RecordingBrowser : ServerDiscoveryService {
    val calls = mutableListOf<String>()

    override fun discover(): Flow<List<DiscoveredServer>> = emptyFlow()

    override fun observeLocalNetworkDenied(): Flow<Boolean> = flowOf(false)

    override fun startDiscovery() {
        calls += "start"
    }

    override fun stopDiscovery() {
        calls += "stop"
    }
}

class SharedDiscoveryTest :
    FunSpec({
        test("a search that ends doesn't empty the list somebody is choosing from") {
            val browser = RecordingBrowser()
            val discovery = SharedDiscovery(browser)
            val list = discovery.user()
            val search = discovery.user()

            search.startDiscovery()
            list.startDiscovery()
            search.stopDiscovery()
            browser.calls shouldContainExactly ["start", "start"]

            list.stopDiscovery()
            browser.calls shouldContainExactly ["start", "start", "stop"]
        }

        test("someone who started twice stops once") {
            val browser = RecordingBrowser()
            val list = SharedDiscovery(browser).user()

            repeat(2) { list.startDiscovery() }
            list.stopDiscovery()

            browser.calls.last() shouldBe "stop"
        }
    })
