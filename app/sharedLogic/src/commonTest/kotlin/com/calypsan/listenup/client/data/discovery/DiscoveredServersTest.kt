package com.calypsan.listenup.client.data.discovery

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.flow.first

/**
 * Unit tests for [DiscoveredServers] — the list every platform's mDNS browser keeps, where a
 * service is known by its service name and a server by its id and address.
 */
class DiscoveredServersTest :
    FunSpec({
        fun server(
            id: String,
            host: String = "192.168.1.10",
            port: Int = 8080,
            name: String = "ListenUp",
            additionalHosts: List<String> = [],
        ) = DiscoveredServer(
            id = id,
            name = name,
            host = host,
            port = port,
            apiVersion = "v1",
            serverVersion = "1.0.0",
            additionalHosts = additionalHosts,
        )

        fun DiscoveredServers.found(
            serviceName: String,
            server: DiscoveredServer,
        ) {
            val _ = resolved(appeared(serviceName), server)
        }

        suspend fun DiscoveredServers.ids() = observe().first().map { it.id }

        test("a server whose display name differs from its service name leaves when the service does") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("a", name = "Family Library"))

            servers.lost("bookshelf")

            servers.ids() shouldBe []
        }

        test("losing a service leaves a server that is only displayed under that name") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("a", name = "attic"))

            servers.lost("attic")

            servers.ids() shouldBe ["a"]
        }

        test("a service that comes back with another id replaces its earlier self") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("old"))
            servers.found("bookshelf", server("new"))

            servers.ids() shouldBe ["new"]
        }

        test("the newer of two services at one address and port is the one listed") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("old", additionalHosts = ["10.0.0.5"]))
            servers.found("bookshelf-2", server("new", host = "10.0.0.5", additionalHosts = ["192.168.1.10"]))

            servers.ids() shouldBe ["new"]
        }

        test("when the newer of two services at one address goes, the one still announced is listed again") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("a"))
            servers.found("bookshelf-2", server("b"))

            servers.lost("bookshelf-2")

            servers.ids() shouldBe ["a"]
        }

        test("one server announced under two service names is listed once, until both are gone") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("a", host = "192.168.1.10"))
            servers.found("bookshelf-2", server("a", host = "192.168.1.11"))
            servers.observe().first().map { it.host } shouldBe ["192.168.1.11"]

            servers.lost("bookshelf-2")
            servers.observe().first().map { it.host } shouldBe ["192.168.1.10"]

            servers.lost("bookshelf")
            servers.ids() shouldBe []
        }

        test("two servers with the same display name both stay") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("a", host = "192.168.1.10"))
            servers.found("attic", server("b", host = "192.168.1.11"))

            servers.ids() shouldBe ["a", "b"]
        }

        test("two servers on one machine, on different ports, both stay") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("a", port = 8080))
            servers.found("attic", server("b", port = 8081))

            servers.ids() shouldBe ["a", "b"]
        }

        test("two machines that merely share a docker bridge address both stay") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("a", host = "172.17.0.1", additionalHosts = ["192.168.1.10"]))
            servers.found("attic", server("b", host = "172.17.0.1", additionalHosts = ["192.168.1.11"]))

            servers.ids() shouldBe ["a", "b"]
        }

        test("a resolve that finishes after its service was lost adds nothing") {
            val servers = DiscoveredServers()
            val sighting = servers.appeared("bookshelf")
            servers.lost("bookshelf")

            servers.resolved(sighting, server("a")) shouldBe false

            servers.ids() shouldBe []
        }

        test("a late resolve from before a service was lost cannot overwrite its return") {
            val servers = DiscoveredServers()
            val before = servers.appeared("bookshelf")
            servers.lost("bookshelf")
            servers.found("bookshelf", server("new"))

            servers.resolved(before, server("old")) shouldBe false

            servers.ids() shouldBe ["new"]
        }

        test("a service reported twice is still one sighting, so either resolve counts") {
            val servers = DiscoveredServers()
            val first = servers.appeared("bookshelf")
            servers.appeared("bookshelf") shouldBeSameInstanceAs first

            servers.resolved(first, server("a")) shouldBe true
        }

        test("clearing forgets every server and every resolve still running") {
            val servers = DiscoveredServers()
            servers.found("bookshelf", server("a"))
            val pending = servers.appeared("attic")

            servers.clear()
            servers.resolved(pending, server("b", host = "192.168.1.11")) shouldBe false

            servers.ids() shouldBe []
        }
    })
