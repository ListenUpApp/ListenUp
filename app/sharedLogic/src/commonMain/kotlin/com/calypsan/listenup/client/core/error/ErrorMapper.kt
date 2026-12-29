package com.calypsan.listenup.client.core.error

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.UnexpectedClientError
import com.calypsan.listenup.api.error.UnknownError
import com.calypsan.listenup.api.error.UploadError
import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.client.core.TypedAppErrorException
import com.calypsan.listenup.client.data.remote.RpcFailureClassifier
import com.calypsan.listenup.client.data.remote.ServerUrlNotConfiguredException
import com.calypsan.listenup.client.data.remote.ServerUrlSchemeUnsupportedException
import com.calypsan.listenup.client.data.remote.SessionLapsedException
import com.calypsan.listenup.client.data.remote.TransientAuthRefreshException
import com.calypsan.listenup.core.FileUnreadableException
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.plugins.websocket.WebSocketException
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException

/**
 * Map exceptions to unified [AppError] subtypes.
 *
 * Pure function over the exception hierarchy; produces wire-shaped errors
 * with `correlationId = null` (these are client-local mappings — server-issued
 * correlation ids arrive in deserialized [AppError] payloads from the RPC
 * exception interceptor, not via this mapper).
 *
 * Its one side effect is the log: an exception that falls through to the catch-all is one nobody
 * anticipated, and this is the last place that still holds the throwable — so it is logged at
 * ERROR with its stack trace (see [logUnanticipated]). Every typed arm is an outcome the app
 * already understands and stays quiet.
 */
internal object ErrorMapper {
    private const val LOGGER_NAME = "com.calypsan.listenup.client.core.error.ErrorMapper"

    private val TLS_CLASS_MARKERS = ["SSL", "TLS", "Certificate"]

    /** How far down a cause chain to look; bounds the walk, and with it any cycle. */
    private const val MAX_CAUSE_DEPTH = 10

    /** Refusals: the only replies whose body is read for the server's typed error. */
    private val CLIENT_ERROR_STATUSES = 400..499

    fun map(exception: Throwable): AppError {
        val unreadableFile = findUnreadableFile(exception)
        return when {
            // An error that was already typed before it was thrown stays exactly what it was.
            exception is TypedAppErrorException -> {
                exception.error
            }

            // A transient refresh failure during a 401-heal (C5): the refresh outcome was network /
            // timeout / 5xx, NOT a server-confirmed dead token. Surface a RETRYABLE transport error and
            // keep the session — a network blip must never log the user out. Checked FIRST so the
            // wrapped handshake-401 cause it carries can't be misread as SessionExpired below.
            // A server-confirmed dead refresh token during a handshake heal. Checked ahead of every
            // transport arm below, and typed rather than re-derived: on the browser the throwable it
            // wraps carries no status to read, which is exactly how an ended session used to be
            // reported as a dead network.
            exception is SessionLapsedException -> {
                AuthError.SessionExpired(debugInfo = exception.cause?.toString() ?: exception.message)
            }

            exception is TransientAuthRefreshException -> {
                TransportError.NetworkUnavailable(debugInfo = exception.message)
            }

            // A handshake-401 WebSocketException is a stale-session signal from the `/api/rpc/authed`
            // upgrade. After RpcProxyCache's one bounded token-refresh + retry, a SECOND 401 reaches
            // here — surface it typed as SessionExpired so the global auth observer drives to login,
            // instead of a generic UnexpectedClientError. Checked first: it is a WebSocketException, which the
            // arms below would otherwise fold into the UnexpectedClientError catch-all.
            RpcFailureClassifier.isWsHandshake401(exception) -> {
                AuthError.SessionExpired(debugInfo = exception.message)
            }

            exception is ConnectTimeoutException ||
                exception is SocketTimeoutException ||
                exception is HttpRequestTimeoutException -> {
                TransportError.Timeout(debugInfo = exception.message)
            }

            exception is ResponseException -> {
                forHttpStatus(exception.response.status.value, debugInfo = exception.message)
            }

            exception is SerializationException -> {
                TransportError.DataMalformed(
                    detail = exception.message ?: "deserialization failed",
                    debugInfo = exception.message,
                )
            }

            // A picked file that could not be read is the user's file, not the network. Ktor reports a
            // failed request body as a ClosedByteChannelException — an IOException — with the real
            // reason in its cause chain, so the chain is searched. Placed above the TLS and IOException
            // arms, which would otherwise call it "no internet connection" and retry it.
            unreadableFile != null -> {
                UploadError.FileUnreadable(debugInfo = unreadableFile.message)
            }

            // TLS/SSL handshake or certificate failure: the socket connected but the secure channel
            // couldn't be established — typically an https/wss URL pointed at a plaintext server, or
            // a self-signed cert. Typed so verification can branch on it (retry the alternate scheme)
            // WITHOUT substring-matching a message. Placed above the IOException arm because platform
            // SSL exceptions (SSLException/SSLHandshakeException) are IOExceptions. See [isTlsFailure]
            // for why WebSocketException is explicitly excluded.
            isTlsFailure(exception) -> {
                ServerConnectError.TlsFailure(debugInfo = exception.message)
            }

            exception is IOException -> {
                TransportError.NetworkUnavailable(debugInfo = exception.message)
            }

            // "No server configured yet" is an expected pre-connection state (fresh / signed-out
            // install), not a fault — type it as a transport-unavailable so the boundary folds it
            // quietly instead of surfacing a generic "something went wrong" error.
            exception is ServerUrlNotConfiguredException -> {
                TransportError.NetworkUnavailable(debugInfo = exception.message)
            }

            // A persisted URL whose scheme the RPC transport can't use is the user's URL being
            // wrong — not the network being down. Fold it to InvalidUrl so the message is
            // actionable ("That address doesn't look right") rather than a misleading "check your
            // connection".
            exception is ServerUrlSchemeUnsupportedException -> {
                ServerConnectError.InvalidUrl(reason = "malformed", debugInfo = exception.message)
            }

            // A dead/cancelled RpcClient ("RpcClient was cancelled") or a generic non-401 WebSocket
            // failure is a PRE-delivery transport fault: by the time it reaches here, RpcProxyCache has
            // already split out the post-delivery "outcome unknown" case (RpcOutcomeUnknownException),
            // so the frame never landed. Surface it as a retryable NetworkUnavailable — honest and
            // never-stranded — instead of a scary catch-all. Ordered AFTER the isWsHandshake401 arm
            // above so a 401 handshake still maps to SessionExpired.
            RpcFailureClassifier.isDeadRpcClient(exception) ||
                exception is WebSocketException -> {
                TransportError.NetworkUnavailable(debugInfo = exception.message)
            }

            exception is SecureStorageUnavailableException -> {
                AuthError.CredentialsUnavailable(debugInfo = exception.message)
            }

            // ONLY a dedicated client-validation exception earns the user-facing ValidationError.
            // A bare IllegalArgumentException (a library `require`, a mapper bug — message
            // "Failed requirement.") is an internal fault and must NOT be shown to the user as their
            // input problem; it falls through to the sanitized UnexpectedClientError below.
            exception is ClientValidationException -> {
                ValidationError(
                    message = exception.userMessage,
                    field = exception.field,
                    debugInfo = exception.message,
                )
            }

            // Thrown here, in the app: never "on the server". A genuine server fault arrives as an InternalError
            // value with a correlation id and never reaches this mapper.
            else -> {
                UnexpectedClientError(
                    debugInfo = listOfNotNull(exception::class.simpleName, exception.message).joinToString(": "),
                ).also { logUnanticipated(exception) }
            }
        }
    }

    /** The [FileUnreadableException] at or within [MAX_CAUSE_DEPTH] causes below [exception], if any. */
    private fun findUnreadableFile(exception: Throwable): FileUnreadableException? =
        generateSequence(exception) { it.cause?.takeUnless { cause -> cause === it } }
            .take(MAX_CAUSE_DEPTH)
            .filterIsInstance<FileUnreadableException>()
            .firstOrNull()

    /**
     * The typed error for a non-2xx reply: the server's own typed error when it sent one with a
     * refusal, otherwise [forHttpStatus]. The one reply mapping, shared by [forResponse] and by the
     * browser's XMLHttpRequest upload, so the two transports can never disagree.
     *
     * Only a 4xx [body] is read. A 401 always means the session ended, whatever the body says, so
     * the auth observer still drives the app to sign-in; and a 5xx stays a retryable server error,
     * so retries and the offline queue treat a server failure exactly as before.
     */
    fun forHttpResponse(
        status: Int,
        body: String?,
        debugInfo: String?,
    ): AppError =
        body
            ?.takeIf { status in CLIENT_ERROR_STATUSES && status != HttpStatusCode.Unauthorized.value }
            ?.let(::decodeTypedError)
            ?: forHttpStatus(status, debugInfo)

    /**
     * [forHttpResponse] for Ktor's [ResponseException]. Suspends because the reply body has to be
     * read; Ktor saves a failed reply for exactly this, so reading it does not touch the network.
     */
    suspend fun forResponse(exception: ResponseException): AppError {
        val status = exception.response.status.value
        val body =
            ifOrNull(status in CLIENT_ERROR_STATUSES && status != HttpStatusCode.Unauthorized.value) {
                try {
                    exception.response.bodyAsText()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    KotlinLogging
                        .logger(
                            LOGGER_NAME,
                        ).debug(e) { "Could not read the body of a $status reply; mapping it by status" }
                    null
                }
            }
        return forHttpResponse(status, body, debugInfo = exception.message)
    }

    /**
     * The [AppError] a reply [body] carries, or null when it is not one (HTML, other JSON). The
     * contract decodes any JSON object it cannot place as [UnknownError], for forward compatibility;
     * here that means the server did not explain, so the status says more.
     */
    private fun decodeTypedError(body: String): AppError? =
        try {
            contractJson.decodeFromString(AppError.serializer(), body).takeUnless { it is UnknownError }
        } catch (e: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException: the body is not a typed error.
            KotlinLogging.logger(LOGGER_NAME).debug(e) { "Reply body is not a typed error; mapping it by status" }
            null
        }

    /**
     * The typed error for a non-2xx HTTP [status] — the one status mapping, shared by Ktor's
     * [ResponseException] arm above and by a transport that reads a status without Ktor (the
     * browser's XMLHttpRequest upload), so the two can never disagree about what a status means.
     */
    fun forHttpStatus(
        status: Int,
        debugInfo: String?,
    ): AppError =
        when {
            // 401 means the session is stale/invalid — type it as an auth error at the
            // boundary so the global auth-failure observer drives the app back to login
            // instead of looping a generic "server error" snackbar. 403
            // (authenticated-but-forbidden) stays a plain 4xx — it is not a session failure.
            status == HttpStatusCode.Unauthorized.value -> {
                AuthError.SessionExpired(debugInfo = debugInfo)
            }

            status in 500..599 -> {
                TransportError.Server5xx(statusCode = status, debugInfo = debugInfo)
            }

            else -> {
                TransportError.Server4xx(statusCode = status, debugInfo = debugInfo)
            }
        }

    /**
     * Logs an exception that reached the catch-all arm. The returned error carries a sentence; the
     * stack trace exists only here, so without this line a bug report has nothing to go on.
     *
     * Cancellation is the exception: a scope ending mid-call is structured concurrency working, not
     * a fault, and an ERROR line per cancelled request would bury the real ones.
     */
    private fun logUnanticipated(exception: Throwable) {
        // Looked up per call rather than held: the catch-all is rare, and a logger captured when
        // this object first loads would miss a factory installed later (the iOS file tap, a spec).
        val logger = KotlinLogging.logger(LOGGER_NAME)
        if (exception is CancellationException) {
            logger.debug { "Cancelled before a result: ${exception.message.orEmpty()}" }
        } else {
            logger.error(exception) { "Unanticipated exception mapped to a generic error" }
        }
    }

    /**
     * True when [exception] (or a cause) is a TLS/SSL handshake or certificate failure.
     *
     * Detected by the raw platform exception's CLASS NAME (SSLException / SSLHandshakeException /
     * SSLPeerUnverifiedException on OkHttp, the Darwin secure-transport equivalents) rather than its
     * message. Matching a third-party exception TYPE is legitimate — the "never substring-match on
     * message" rule governs `AppError` bodies, not platform exceptions (see [RpcFailureClassifier]).
     *
     * A [WebSocketException] is explicitly excluded: it means TLS SUCCEEDED but the HTTP upgrade
     * returned a non-101 status (a proxy 500, etc.). Its message contains the word "Handshake", which
     * an earlier message-substring heuristic misread as an SSL error — the exact bug this replaces.
     */
    private fun isTlsFailure(exception: Throwable): Boolean {
        if (exception is WebSocketException) return false
        return generateSequence(exception) { it.cause }
            .mapNotNull { it::class.simpleName }
            .any { name -> TLS_CLASS_MARKERS.any { marker -> name.contains(marker, ignoreCase = true) } }
    }
}
