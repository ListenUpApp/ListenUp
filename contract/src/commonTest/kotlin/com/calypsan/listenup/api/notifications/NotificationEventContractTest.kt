package com.calypsan.listenup.api.notifications

import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.contractJson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class NotificationEventContractTest :
    FunSpec({
        val cases: List<NotificationEvent> =
            [
                NotificationEvent.CampfireInvite(campfireId = "cf-1", bookId = "b-1", inviterUserId = "u-1"),
                NotificationEvent.RegistrationDecision(userId = "u-7", approved = true),
                NotificationEvent.RegistrationApproval(userId = "u-9"),
                NotificationEvent.HardcoverReconnect(reason = HardcoverBrokenReason.CANNOT_DECRYPT),
                NotificationEvent.HardcoverApiTokenUnusable(unreadable = true),
            ]

        test("the fixture list covers every registered type") {
            cases.map { it.wireType }.toSet() shouldBe NotificationTypes.all.keys
        }

        test("every case round-trips through contractJson") {
            cases.forEach { event ->
                val json = contractJson.encodeToString(NotificationEvent.serializer(), event)
                val decoded = contractJson.decodeFromString(NotificationEvent.serializer(), json)
                decoded shouldBe event
            }
        }

        test("discriminators are wire-stable") {
            cases.map { event ->
                contractJson
                    .encodeToJsonElement(NotificationEvent.serializer(), event)
                    .jsonObject["type"]!!
                    .jsonPrimitive.content
            } shouldContainExactlyInAnyOrder [
                "campfire_invite",
                "registration_decision",
                "registration_approval",
                "hardcover_reconnect",
                "hardcover_api_token_unusable",
            ]
        }

        test("only the case's own fields and the discriminator cross the wire") {
            // Pins the getter-backed descriptor/target/wireType vals out of the JSON — a refactor
            // to initializer-backed vals would silently serialize them.
            contractJson
                .encodeToJsonElement(
                    NotificationEvent.serializer(),
                    NotificationEvent.CampfireInvite(campfireId = "cf-1", bookId = "b-1", inviterUserId = "u-1"),
                ).jsonObject.keys shouldBe setOf("type", "campfireId", "bookId", "inviterUserId")
        }

        test("wireType matches the serialized discriminator on every case") {
            cases.forEach { event ->
                val discriminator =
                    contractJson
                        .encodeToJsonElement(NotificationEvent.serializer(), event)
                        .jsonObject["type"]!!
                        .jsonPrimitive.content
                event.wireType shouldBe discriminator
            }
        }

        test("the NotificationTypes registry covers exactly the sealed cases") {
            // The sealed serializer's "value" element enumerates every subclass descriptor —
            // works in commonTest, no JVM reflection needed.
            val descriptor = NotificationEvent.serializer().descriptor
            val declared =
                descriptor
                    .getElementDescriptor(descriptor.getElementIndex("value"))
                    .elementDescriptors
                    .map { it.serialName }
                    .toSet()
            NotificationTypes.all.keys shouldBe declared
        }

        test("every case's descriptor is the registry's descriptor for its wireType") {
            cases.forEach { event ->
                NotificationTypes.all[event.wireType] shouldBe event.descriptor
            }
        }
    })
