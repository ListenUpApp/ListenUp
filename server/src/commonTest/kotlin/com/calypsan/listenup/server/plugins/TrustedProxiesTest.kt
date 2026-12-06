package com.calypsan.listenup.server.plugins

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class TrustedProxiesTest :
    FunSpec({
        val loopback = TrustedProxies.parse(TrustedProxies.LOOPBACK)

        context("a peer that is not a trusted proxy is the client") {
            test("its own address, whatever it forwards") {
                loopback.clientAddress("198.51.100.4", listOf("203.0.113.7")) shouldBe "198.51.100.4"
            }

            test("an empty list trusts no one, not even loopback") {
                TrustedProxies.parse("").clientAddress("127.0.0.1", listOf("203.0.113.7")) shouldBe "127.0.0.1"
            }

            test("a peer that is not an address at all is kept as it is") {
                loopback.clientAddress("localhost", listOf("203.0.113.7")) shouldBe "localhost"
            }
        }

        context("a trusted peer's forwarded-for names the client") {
            test("one hop") {
                loopback.clientAddress("127.0.0.1", listOf("203.0.113.7")) shouldBe "203.0.113.7"
            }

            // A client can only put addresses to the LEFT of the one its proxy appends: forging fails.
            test("a forged address in front of the real one is ignored") {
                loopback.clientAddress("127.0.0.1", listOf("1.1.1.1, 203.0.113.7")) shouldBe "203.0.113.7"
            }

            test("repeated headers read as one list, in order") {
                loopback.clientAddress("127.0.0.1", listOf("1.1.1.1", "203.0.113.7")) shouldBe "203.0.113.7"
            }

            test("trusted hops are skipped from the right") {
                val chain = TrustedProxies.parse("127.0.0.1/32, 10.0.0.0/8")
                chain.clientAddress("127.0.0.1", listOf("203.0.113.7, 10.0.0.5")) shouldBe "203.0.113.7"
            }

            test("when every hop is trusted, the left-most is the client") {
                val chain = TrustedProxies.parse("127.0.0.1/32, 10.0.0.0/8")
                chain.clientAddress("127.0.0.1", listOf("10.0.0.5, 10.0.0.6")) shouldBe "10.0.0.5"
            }

            test("an IPv4-mapped IPv6 peer counts as its IPv4 address") {
                loopback.clientAddress("::ffff:127.0.0.1", listOf("203.0.113.7")) shouldBe "203.0.113.7"
            }

            test("the JVM's long form of ::1 is loopback") {
                loopback.clientAddress("0:0:0:0:0:0:0:1", listOf("203.0.113.7")) shouldBe "203.0.113.7"
            }
        }

        context("a forwarded entry's form") {
            test("IPv6") {
                loopback.clientAddress("::1", listOf("2001:db8::1")) shouldBe "2001:db8::1"
            }

            test("bracketed IPv6 with a port") {
                loopback.clientAddress("::1", listOf("[2001:db8::1]:443")) shouldBe "2001:db8::1"
            }

            test("IPv4 with a port") {
                loopback.clientAddress("127.0.0.1", listOf("203.0.113.7:5555")) shouldBe "203.0.113.7"
            }

            test("IPv6 with a zone id") {
                loopback.clientAddress("::1", listOf("fe80::1%eth0")) shouldBe "fe80::1"
            }
        }

        context("anything doubtful falls back to the peer: a shared bucket, never a spoofable one") {
            test("no header") {
                loopback.clientAddress("127.0.0.1", emptyList()) shouldBe "127.0.0.1"
            }

            test("a blank header") {
                loopback.clientAddress("127.0.0.1", listOf(" ")) shouldBe "127.0.0.1"
            }

            test("a malformed entry where the client should be") {
                loopback.clientAddress("127.0.0.1", listOf("203.0.113.7, unknown")) shouldBe "127.0.0.1"
            }

            test("a malformed entry left of the client does not matter") {
                loopback.clientAddress("127.0.0.1", listOf("garbage, 203.0.113.7")) shouldBe "203.0.113.7"
            }

            test("an out-of-range octet is malformed") {
                loopback.clientAddress("127.0.0.1", listOf("203.0.113.256")) shouldBe "127.0.0.1"
            }
        }

        context("ranges") {
            test("an IPv4 CIDR holds exactly its block") {
                val lan = TrustedProxies.parse("192.168.1.0/24")
                lan.clientAddress("192.168.1.255", listOf("203.0.113.7")) shouldBe "203.0.113.7"
                lan.clientAddress("192.168.2.0", listOf("203.0.113.7")) shouldBe "192.168.2.0"
            }

            test("an IPv6 CIDR holds exactly its block") {
                val v6 = TrustedProxies.parse("2001:db8:1::/48")
                v6.clientAddress("2001:db8:1:ffff::9", listOf("203.0.113.7")) shouldBe "203.0.113.7"
                v6.clientAddress("2001:db8:2::9", listOf("203.0.113.7")) shouldBe "2001:db8:2::9"
            }

            test("a bare address is a single host") {
                val one = TrustedProxies.parse("172.17.0.1")
                one.clientAddress("172.17.0.1", listOf("203.0.113.7")) shouldBe "203.0.113.7"
                one.clientAddress("172.17.0.2", listOf("203.0.113.7")) shouldBe "172.17.0.2"
            }

            test("an IPv4 range never holds an IPv6 address") {
                TrustedProxies.parse("0.0.0.0/0").clientAddress("::1", listOf("203.0.113.7")) shouldBe "::1"
            }

            test("blank items and spaces in the list are ignored") {
                TrustedProxies.parse(" 127.0.0.1/32, ,::1 ").clientAddress("::1", listOf("203.0.113.7")) shouldBe
                    "203.0.113.7"
            }
        }

        context("a list that cannot be read stops the server, naming the entry") {
            listOf("10.0.0.0/33", "::1/129", "banana", "10.0.0.0/x", "1.2.3/24").forEach { bad ->
                test(bad) {
                    shouldThrow<IllegalArgumentException> { TrustedProxies.parse("127.0.0.1/32, $bad") }
                        .message shouldContain bad
                }
            }
        }
    })
