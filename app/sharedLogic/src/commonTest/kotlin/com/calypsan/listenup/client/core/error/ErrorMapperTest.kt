package com.calypsan.listenup.client.core.error

import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.error.UploadError
import com.calypsan.listenup.api.error.UnexpectedClientError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.client.checkIs
import com.calypsan.listenup.client.data.remote.ServerUrlNotConfiguredException
import com.calypsan.listenup.core.FileUnreadableException
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.ktor.client.plugins.websocket.WebSocketException
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException

/**
 * Tests for ErrorMapper.
 *
 * Covers the unified-AppError contract: the mapper produces
 * `api.error.AppError` subtypes (`TransportError.*`, `ValidationError`, `UnexpectedClientError`)
 * with body-level `message`/`code`/`isRetryable` constants per subtype and per-instance
 * detail in `debugInfo`.
 *
 * Note: Ktor network exceptions (ConnectTimeoutException, SocketTimeoutException,
 * ResponseException, HttpRequestTimeoutException) have complex constructors that
 * make them difficult to instantiate in unit tests. Those mappings are verified
 * through HttpClientErrorHandlingTest.
 */
class ErrorMapperTest :
    FunSpec({
        // ========== SerializationException → TransportError.DataMalformed ==========

        test("map SerializationException returns DataMalformed") {
            val exception = SerializationException("Failed to parse JSON")
            val error = ErrorMapper.map(exception)

            val dataMalformed = error.shouldBeInstanceOf<TransportError.DataMalformed>()
            dataMalformed.message shouldBe "Server response was malformed."
            dataMalformed.code shouldBe "TRANSPORT_DATA_MALFORMED"
            dataMalformed.detail shouldBe "Failed to parse JSON"
        }

        test("DataMalformed is not retryable") {
            val exception = SerializationException("Parse error")
            val error = ErrorMapper.map(exception)

            val dataMalformed = error.shouldBeInstanceOf<TransportError.DataMalformed>()
            dataMalformed.isRetryable shouldBe false
        }

        test("map SerializationException includes debug info") {
            val exception = SerializationException("Unexpected JSON token")
            val error = ErrorMapper.map(exception)

            val dataMalformed = error.shouldBeInstanceOf<TransportError.DataMalformed>()
            dataMalformed.debugInfo shouldBe "Unexpected JSON token"
        }

        test("map SerializationException with null message uses fallback detail") {
            val exception = SerializationException(null as String?)
            val error = ErrorMapper.map(exception)

            val dataMalformed = error.shouldBeInstanceOf<TransportError.DataMalformed>()
            dataMalformed.detail shouldBe "deserialization failed"
        }

        // ========== IOException → TransportError.NetworkUnavailable ==========

        test("map IOException returns NetworkUnavailable") {
            val exception = IOException("Connection refused")
            val error = ErrorMapper.map(exception)

            val networkUnavailable = error.shouldBeInstanceOf<TransportError.NetworkUnavailable>()
            networkUnavailable.message shouldBe "No internet connection. Check your network."
            networkUnavailable.code shouldBe "TRANSPORT_NETWORK_UNAVAILABLE"
            networkUnavailable.debugInfo shouldBe "Connection refused"
        }

        test("NetworkUnavailable is retryable") {
            val exception = IOException("Network down")
            val error = ErrorMapper.map(exception)

            val networkUnavailable = error.shouldBeInstanceOf<TransportError.NetworkUnavailable>()
            networkUnavailable.isRetryable shouldBe true
        }

        // ========== FileUnreadableException → UploadError.FileUnreadable ==========

        // A failed request body reaches the mapper as a ClosedByteChannelException (an IOException)
        // with the real reason buried in its cause chain; reading only the outer type calls a
        // deleted file "no internet connection" and retries it.
        test("an IOException whose cause chain ends in FileUnreadableException is a file error") {
            val unreadable = FileUnreadableException("Could not read book.m4b")
            val exception = IOException("channel closed", IllegalStateException("writer failed", RuntimeException("wrapped", unreadable)))

            val error = ErrorMapper.map(exception).shouldBeInstanceOf<UploadError.FileUnreadable>()

            error.code shouldBe "UPLOAD_FILE_UNREADABLE"
            error.isRetryable shouldBe false
        }

        test("a FileUnreadableException thrown directly is a file error") {
            val error = ErrorMapper.map(FileUnreadableException("Could not read book.m4b"))

            error.shouldBeInstanceOf<UploadError.FileUnreadable>().debugInfo shouldBe "Could not read book.m4b"
        }

        test("an IOException with no unreadable file behind it is still the network") {
            ErrorMapper
                .map(IOException("channel closed", IllegalStateException("writer failed")))
                .shouldBeInstanceOf<TransportError.NetworkUnavailable>()
        }

        // The walk is bounded so a pathological chain (or a cycle, which common code cannot build)
        // cannot hang the mapper; a file error buried past the bound is not looked for.
        test("a file error buried absurdly deep in the cause chain is not searched for") {
            val deep =
                (1..50).fold(FileUnreadableException("Could not read book.m4b") as Throwable) { cause, depth ->
                    IOException("link $depth", cause)
                }

            ErrorMapper.map(deep).shouldBeInstanceOf<TransportError.NetworkUnavailable>()
        }

        // ========== ClientValidationException → ValidationError ==========

        test("map ClientValidationException returns ValidationError carrying userMessage + field") {
            val exception = ClientValidationException("Please enter a valid email address", field = "email")
            val error = ErrorMapper.map(exception)

            val validationError = error.shouldBeInstanceOf<ValidationError>()
            validationError.message shouldBe "Please enter a valid email address"
            validationError.field shouldBe "email"
            validationError.code shouldBe "VALIDATION_ERROR"
            validationError.isRetryable shouldBe false
        }

        test("map bare IllegalArgumentException does NOT leak its raw message as a user ValidationError") {
            // A library `require(...)` throws IllegalArgumentException("Failed requirement.") — an
            // internal fault. It must map to the sanitized app-side error, never a user-facing
            // ValidationError echoing the raw require text as if it were the user's input problem.
            val exception = IllegalArgumentException("Failed requirement.")
            val error = ErrorMapper.map(exception)

            error.shouldBeInstanceOf<UnexpectedClientError>()
            error.message shouldBe "Something went wrong in the app."
        }

        // ========== Unknown / catch-all → UnexpectedClientError ==========

        test("an unexpected exception in the app is the app's error, never the server's") {
            // The server's InternalError arrives as a value with a correlation id; anything ErrorMapper sees was
            // thrown here. Labelling it "on the server" once sent a 40-minute investigation to the wrong side.
            val error = ErrorMapper.map(IllegalStateException("Something went wrong"))

            val unexpected = error.shouldBeInstanceOf<UnexpectedClientError>()
            unexpected.message shouldBe "Something went wrong in the app."
            unexpected.code shouldBe "CLIENT_UNEXPECTED"
            unexpected.correlationId shouldBe null
            unexpected.debugInfo shouldBe "IllegalStateException: Something went wrong"
        }

        test("an unexpected app error is not retryable") {
            val error = ErrorMapper.map(RuntimeException("Random error"))

            error.shouldBeInstanceOf<UnexpectedClientError>().isRetryable shouldBe false
        }

        test("map unknown exception preserves throwable text in debug info") {
            val exception = RuntimeException("Custom error message")
            val error = ErrorMapper.map(exception)

            val unexpected = error.shouldBeInstanceOf<UnexpectedClientError>()
            (unexpected.debugInfo?.contains("Custom error message") == true) shouldBe true
            (unexpected.debugInfo?.contains("RuntimeException") == true) shouldBe true
        }

        test("map unknown exception with null message produces bare ClassName debug info") {
            val error = ErrorMapper.map(RuntimeException())

            error.shouldBeInstanceOf<UnexpectedClientError>().debugInfo shouldBe "RuntimeException"
        }

        test("map custom exception returns UnexpectedClientError") {
            class CustomException(
                message: String,
            ) : Exception(message)
            val exception = CustomException("Custom domain error")
            val error = ErrorMapper.map(exception)

            checkIs<UnexpectedClientError>(error)
        }

        // ========== ServerUrlNotConfiguredException → TransportError.NetworkUnavailable ==========

        test("map ServerUrlNotConfiguredException returns NetworkUnavailable, not InternalError") {
            // "No server configured yet" is an expected pre-connection state, not a bug — it must
            // map to a typed transport error (matching InstanceRepositoryImpl's precedent) so the
            // boundary can fold it quietly instead of surfacing a generic "server error".
            val error = ErrorMapper.map(ServerUrlNotConfiguredException())

            val networkUnavailable = error.shouldBeInstanceOf<TransportError.NetworkUnavailable>()
            (networkUnavailable.debugInfo?.contains("Server URL not configured") == true) shouldBe true
        }

        test("map NullPointerException returns UnexpectedClientError") {
            val exception = NullPointerException("null reference")
            val error = ErrorMapper.map(exception)

            checkIs<UnexpectedClientError>(error)
        }

        test("map IndexOutOfBoundsException returns UnexpectedClientError") {
            val exception = IndexOutOfBoundsException("index 5 out of bounds")
            val error = ErrorMapper.map(exception)

            checkIs<UnexpectedClientError>(error)
        }

        // ========== Dead RPC client → TransportError.NetworkUnavailable ==========

        test("map dead-client IllegalStateException returns NetworkUnavailable, not InternalError") {
            // A cancelled/torn-down RpcClient surfaces as an IllegalStateException whose message
            // contains "RpcClient was cancelled". By the time it reaches ErrorMapper the engine has
            // already split out the post-delivery "outcome unknown" case, so this is a pre-delivery
            // transport failure — type it as a retryable NetworkUnavailable, not a scary InternalError.
            val exception = IllegalStateException("RpcClient was cancelled: connection closed")
            val error = ErrorMapper.map(exception)

            val networkUnavailable = error.shouldBeInstanceOf<TransportError.NetworkUnavailable>()
            networkUnavailable.isRetryable shouldBe true
            (networkUnavailable.debugInfo?.contains("RpcClient was cancelled") == true) shouldBe true
        }

        // ========== Non-401 WebSocketException → TransportError.NetworkUnavailable ==========

        test("map non-401 WebSocketException returns NetworkUnavailable, not InternalError") {
            val exception = WebSocketException("Handshake exception, expected status code 101 but was 500")
            val error = ErrorMapper.map(exception)

            val networkUnavailable = error.shouldBeInstanceOf<TransportError.NetworkUnavailable>()
            networkUnavailable.isRetryable shouldBe true
        }

        test("map handshake-401 WebSocketException still returns SessionExpired") {
            // Regression guard: the new generic-WebSocketException arm must be ordered AFTER the
            // existing isWsHandshake401 arm, so a 401 handshake keeps mapping to SessionExpired
            // (drives the app back to login) rather than being folded into NetworkUnavailable.
            val exception = WebSocketException("Handshake exception, expected status code 101 but was 401")
            val error = ErrorMapper.map(exception)

            error.shouldBeInstanceOf<AuthError.SessionExpired>()
        }

        // ========== TLS/SSL failure → ServerConnectError.TlsFailure ==========

        test("map SSL handshake exception returns typed TlsFailure, not NetworkUnavailable") {
            // Classified by CLASS NAME (SSLHandshakeException) — not a message substring. A genuine
            // TLS failure means the https/wss scheme is wrong (plaintext server), so verification can
            // retry the http/ws candidate.
            val exception = SslHandshakeException("Unrecognized SSL message, plaintext connection?")
            val error = ErrorMapper.map(exception)

            val tls = error.shouldBeInstanceOf<ServerConnectError.TlsFailure>()
            tls.code shouldBe "SERVER_CONNECT_TLS_FAILURE"
            tls.debugInfo shouldBe "Unrecognized SSL message, plaintext connection?"
        }

        test("map SSL failure nested as a cause is still classified as TlsFailure") {
            val exception = RuntimeException("connect failed", SslHandshakeException("cert rejected"))
            val error = ErrorMapper.map(exception)

            error.shouldBeInstanceOf<ServerConnectError.TlsFailure>()
        }

        test("map non-101 WebSocketException (proxy 500) is NOT misread as TlsFailure") {
            // The message contains the word "Handshake", which the old substring heuristic misread as
            // an SSL error and skipped to the next URL candidate. WebSocketException means TLS SUCCEEDED
            // but the HTTP upgrade returned a non-101 status — it must stay NetworkUnavailable.
            val exception = WebSocketException("Handshake exception, expected status code 101 but was 500")
            val error = ErrorMapper.map(exception)

            error.shouldBeInstanceOf<TransportError.NetworkUnavailable>()
        }

        test("map a secure-storage outage returns CredentialsUnavailable, which never ends the session") {
            val error = ErrorMapper.map(SecureStorageUnavailableException("access_token"))

            error.shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
            error.isRetryable shouldBe true
        }
    })

/** A stand-in for the platform SSL/TLS exception whose simple class name carries the "SSL" marker. */
private class SslHandshakeException(
    message: String,
) : IOException(message)
