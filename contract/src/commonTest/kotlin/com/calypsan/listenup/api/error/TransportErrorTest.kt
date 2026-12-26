package com.calypsan.listenup.api.error

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class TransportErrorTest :
    FunSpec({
        test("NetworkUnavailable is auto-retryable") {
            val err = TransportError.NetworkUnavailable()
            err.message.isNotBlank() shouldBe true
            err.code shouldBe "TRANSPORT_NETWORK_UNAVAILABLE"
            err.isRetryable shouldBe true
        }

        test("Timeout is auto-retryable") {
            val err = TransportError.Timeout()
            err.message.isNotBlank() shouldBe true
            err.code shouldBe "TRANSPORT_TIMEOUT"
            err.isRetryable shouldBe true
        }

        test("OutcomeUnknown is NOT auto-retryable — the mutation may have already committed") {
            val err = TransportError.OutcomeUnknown()
            err.message shouldBe "The request may not have completed. Check before retrying."
            err.code shouldBe "TRANSPORT_OUTCOME_UNKNOWN"
            err.isRetryable shouldBe false
        }

        test("Server5xx carries the status code and is auto-retryable") {
            val err = TransportError.Server5xx(statusCode = 503)
            err.statusCode shouldBe 503
            err.message.isNotBlank() shouldBe true
            err.code shouldBe "TRANSPORT_SERVER_5XX"
            err.isRetryable shouldBe true
        }

        test("Server4xx is not auto-retryable by default") {
            val err = TransportError.Server4xx(statusCode = 404)
            err.statusCode shouldBe 404
            err.message.isNotBlank() shouldBe true
            err.code shouldBe "TRANSPORT_SERVER_4XX"
            err.isRetryable shouldBe false
        }

        test("DataMalformed is not auto-retryable") {
            val err = TransportError.DataMalformed(detail = "JSON parse failed at offset 42")
            err.detail shouldBe "JSON parse failed at offset 42"
            err.message.isNotBlank() shouldBe true
            err.code shouldBe "TRANSPORT_DATA_MALFORMED"
            err.isRetryable shouldBe false
        }

        test("ImageNotUploaded says the save went through and the image was not taken") {
            val err = TransportError.ImageNotUploaded(debugInfo = "AUTH_PERMISSION_DENIED")
            err.message shouldBe "Saved. The new image couldn't be uploaded."
            err.code shouldBe "TRANSPORT_IMAGE_NOT_UPLOADED"
            err.isRetryable shouldBe false
            err.withCorrelationId("c-1") shouldBe err.copy(correlationId = "c-1")
        }

        test("ImageUploadQueued says the image will go up by itself") {
            val err = TransportError.ImageUploadQueued(debugInfo = "TRANSPORT_NETWORK_UNAVAILABLE")
            err.message shouldBe "Saved. The new image will upload when the server is reachable."
            err.code shouldBe "TRANSPORT_IMAGE_UPLOAD_QUEUED"
            err.isRetryable shouldBe false
            err.withCorrelationId("c-1") shouldBe err.copy(correlationId = "c-1")
        }

        test("PhotoPositionNotKept says the save went through, and what didn't stay") {
            val err = TransportError.PhotoPositionNotKept()
            err.message shouldBe "Saved. The photo position couldn't be kept."
            err.code shouldBe "TRANSPORT_PHOTO_POSITION_NOT_KEPT"
            err.isRetryable shouldBe false
        }

        test("ChapterTitlesNotKept says the save went through without the titles, and why") {
            val err = TransportError.ChapterTitlesNotKept()
            err.message shouldBe "Saved without the part and book titles. They need a newer ListenUp server."
            err.code shouldBe "TRANSPORT_CHAPTER_TITLES_NOT_KEPT"
            err.isRetryable shouldBe false
            err.withCorrelationId("c-1") shouldBe err.copy(correlationId = "c-1")
        }

        test("ServerNeverReached says to connect, and trying again before that is no use") {
            val err = TransportError.ServerNeverReached()
            err.message shouldBe "Connect to your server to change this."
            err.code shouldBe "TRANSPORT_SERVER_NEVER_REACHED"
            err.isRetryable shouldBe false
            err.withCorrelationId("c-1") shouldBe err.copy(correlationId = "c-1")
        }

        test("ServerTooOld says what is needed, and trying again is no use") {
            val err = TransportError.ServerTooOld()
            err.message shouldBe "This needs a newer ListenUp server."
            err.code shouldBe "TRANSPORT_SERVER_TOO_OLD"
            err.isRetryable shouldBe false
            err.withCorrelationId("c-1") shouldBe err.copy(correlationId = "c-1")
        }
    })
