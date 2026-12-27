package com.calypsan.listenup.client.device

import com.calypsan.listenup.api.dto.auth.DEVICE_FIELD_MAX
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

private const val FIREFOX_LINUX = "Mozilla/5.0 (X11; Linux x86_64; rv:145.0) Gecko/20100101 Firefox/145.0"
private const val WEBKIT = "AppleWebKit/537.36 (KHTML, like Gecko)"

class DeviceNamingTest :
    FunSpec({
        context("one order for a device's name") {
            test("a name the listener gave it beats everything") {
                deviceDisplayName("Kitchen", "Ada's iPhone", "iPhone18,1", FIREFOX_LINUX, "iOS") shouldBe "Kitchen"
            }

            test("then the name the device really has") {
                deviceDisplayName(null, "Ada's iPhone", "iPhone18,1", null, "iOS") shouldBe "Ada's iPhone"
            }

            test("then its model, which a generic iPhone or iPad does not beat") {
                deviceDisplayName(null, "iPhone", "iPhone18,1", null, "iOS") shouldBe "iPhone 17 Pro"
                deviceDisplayName(null, "iPad", "iPad16,8", null, "iOS") shouldBe "iPad Air 11-inch (M4)"
                deviceDisplayName(null, null, "Pixel 10", null, "Android") shouldBe "Pixel 10"
            }

            test("then the browser in words") {
                deviceDisplayName(null, null, null, FIREFOX_LINUX, "Web") shouldBe "Firefox on Linux"
                deviceDisplayName(null, FIREFOX_LINUX, null, null, "Web") shouldBe "Firefox on Linux"
            }

            test("then the platform") {
                deviceDisplayName(null, " ", "", null, "Android") shouldBe "Android"
            }

            test("a generic name is still better than the platform") {
                deviceDisplayName(null, "iPad", null, "ListenUp/1 CFNetwork/3860 Darwin/26.0", "iOS") shouldBe "iPad"
            }

            test("nothing known is no name") {
                deviceDisplayName(null, null, null, null, null).shouldBeNull()
            }
        }

        context("Apple hardware identifiers") {
            [
                "iPhone12,1" to "iPhone 11",
                "iPhone14,6" to "iPhone SE (3rd generation)",
                "iPhone18,4" to "iPhone Air",
                "iPhone19,3" to "iPhone 18 Pro Max",
                "iPhone19,7" to "iPhone 18 Pro Max",
                "iPhone19,4" to "iPhone Duo",
                "iPad8,1" to "iPad Pro 11-inch (1st generation)",
                "iPad13,16" to "iPad Air (5th generation)",
                "iPad19,2" to "iPad mini (A20 Pro)",
                "iPhone99,1" to "iPhone",
                "iPad99,1" to "iPad",
                "AppleTV14,1" to "Apple TV",
            ].forEach { [id, name] -> test("$id is $name") { appleModelName(id) shouldBe name } }

            test("anything else is not an identifier") {
                appleModelName("arm64").shouldBeNull()
                appleModelName("Pixel 10").shouldBeNull()
                appleModelName("iPhone 17 Pro").shouldBeNull()
            }
        }

        context("a browser in words, from a whole user agent and from one cut to 128 characters") {
            [
                FIREFOX_LINUX to "Firefox on Linux",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) $WEBKIT Chrome/142.0.0.0 Safari/537.36" to "Chrome on Windows",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) $WEBKIT Chrome/142.0.0.0 Safari/537.36 Edg/142.0.0.0" to
                    "Edge on Windows",
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) " +
                    "Version/26.0 Safari/605.1.15" to "Safari on Mac",
                "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) " +
                    "Version/26.0 Mobile/15E148 Safari/604.1" to "Safari on iPhone",
                "Mozilla/5.0 (Linux; Android 10; K) $WEBKIT Chrome/142.0.0.0 Mobile Safari/537.36" to
                    "Chrome on Android",
                "Mozilla/5.0 (X11; CrOS x86_64 14541.0.0) $WEBKIT Chrome/142.0.0.0 Safari/537.36" to
                    "Chrome on ChromeOS",
            ].forEach { [agent, words] ->
                test(words) {
                    browserInWords(agent) shouldBe words
                    browserInWords(agent.take(DEVICE_FIELD_MAX)) shouldBe words
                }
            }

            test("an unknown browser still says what it runs on") {
                browserInWords("Mozilla/5.0 (X11; Linux x86_64) Something/1") shouldBe "Browser on Linux"
            }

            test("a name is not a user agent") {
                browserInWords("Firefox/145 fan's phone").shouldBeNull()
            }
        }

        context("naming another device next to a listen") {
            val iphone = DeviceInfo(platform = "iOS", deviceName = "iPhone", deviceModel = "iPhone18,1")

            test("this device is not named") {
                otherDeviceName("iPhone 17 Pro", iphone).shouldBeNull()
                otherDeviceName(null, iphone).shouldBeNull()
            }

            test("an old row that only says iPhone is not called another device on an iPhone") {
                otherDeviceName("iPhone", iphone).shouldBeNull()
                otherDeviceName("iPhone", DeviceInfo(deviceName = "Pixel 10")) shouldBe "iPhone"
            }

            test("another device is named, an old browser row in words") {
                otherDeviceName("iPad", iphone) shouldBe "iPad"
                otherDeviceName("iPhone 16e", iphone) shouldBe "iPhone 16e"
                otherDeviceName(FIREFOX_LINUX, iphone) shouldBe "Firefox on Linux"
            }

            test("an old browser row is this browser") {
                otherDeviceName(FIREFOX_LINUX, DeviceInfo(deviceName = "Firefox on Linux")).shouldBeNull()
            }
        }
    })
