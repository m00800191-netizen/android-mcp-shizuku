package dev.mmcp.shizuku.android

import dev.mmcp.shizuku.core.BearerAuth
import dev.mmcp.shizuku.core.FailureLimiter
import dev.mmcp.shizuku.core.HostPolicy
import dev.mmcp.shizuku.core.McpDispatcher
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Method
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * MCP Streamable HTTP transport, one endpoint: POST /mcp.
 *
 * Every request must carry `Authorization: Bearer <token>`; the Host header must
 * name this device or loopback; GET /mcp answers 405 as the spec allows.
 */
class McpHttpServer(
    hostname: String,
    port: Int,
    private val prefs: Prefs,
    private val dispatcher: McpDispatcher,
    private val hostPolicy: HostPolicy,
    private val logger: (String) -> Unit = {},
) : NanoHTTPD(hostname, port) {

    private val limiter = FailureLimiter()
    private val sessionId = UUID.randomUUID().toString()
    val requests = AtomicLong(0)
    val startedAt = System.currentTimeMillis()

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri ?: "/"
        val method = session.method

        if (method == Method.OPTIONS) {
            return withCommonHeaders(newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_JSON, ""))
        }
        if (uri == "/health") {
            val body = JSONObject()
                .put("status", "ok")
                .put("requests", requests.get())
                .toString()
            return withCommonHeaders(newFixedLengthResponse(Response.Status.OK, MIME_JSON, body))
        }
        if (uri != "/mcp" && uri != "/mcp/") {
            return json(Response.Status.NOT_FOUND, errorBody("Not found. The MCP endpoint is POST /mcp."))
        }

        if (!hostPolicy.isAllowed(session.headers["host"])) {
            logger("rejected Host header: ${session.headers["host"]}")
            return json(Response.Status.FORBIDDEN, errorBody("Host header not allowed."))
        }

        val clientKey = "all"
        if (limiter.isBlocked(clientKey)) {
            return json(
                Response.Status.TOO_MANY_REQUESTS,
                errorBody("Too many failed authentication attempts."),
            ).also { it.addHeader("Retry-After", limiter.retryAfterSeconds(clientKey).toString()) }
        }

        if (!BearerAuth(prefs.token).isAuthorized(session.headers["authorization"])) {
            limiter.recordFailure(clientKey)
            logger("rejected request without a valid token")
            return json(Response.Status.UNAUTHORIZED, errorBody("Missing or invalid bearer token."))
                .also { it.addHeader("WWW-Authenticate", "Bearer realm=\"mcp\"") }
        }
        limiter.reset(clientKey)

        return when (method) {
            Method.POST -> handlePost(session)
            Method.GET -> json(
                Response.Status.METHOD_NOT_ALLOWED,
                errorBody("This server does not stream server-initiated messages; POST JSON-RPC to /mcp."),
            ).also { it.addHeader("Allow", "POST, DELETE, OPTIONS") }
            Method.DELETE -> {
                val body = JSONObject().put("status", "session_closed").toString()
                withCommonHeaders(newFixedLengthResponse(Response.Status.OK, MIME_JSON, body))
            }
            else -> json(
                Response.Status.METHOD_NOT_ALLOWED,
                errorBody("Unsupported method."),
            ).also { it.addHeader("Allow", "POST, DELETE, OPTIONS") }
        }
    }

    private fun handlePost(session: IHTTPSession): Response {
        val body = try {
            readBody(session)
        } catch (t: Throwable) {
            return json(Response.Status.BAD_REQUEST, errorBody("Could not read request body: ${t.message}"))
        }
        if (body.isBlank()) {
            return json(Response.Status.BAD_REQUEST, errorBody("Empty request body."))
        }

        val isInitialize = body.contains("\"initialize\"")
        val response = try {
            dispatcher.handlePayload(body)
        } catch (t: Throwable) {
            logger("dispatch failed: ${t.message}")
            return json(Response.Status.INTERNAL_ERROR, errorBody("Dispatch failed: ${t.message}"))
        }
        requests.incrementAndGet()

        if (response == null) {
            // Notification: 202 with no body, per the streamable HTTP transport.
            return withCommonHeaders(newFixedLengthResponse(Response.Status.ACCEPTED, MIME_JSON, ""))
        }
        val httpResponse = withCommonHeaders(newFixedLengthResponse(Response.Status.OK, MIME_JSON, response))
        if (isInitialize) {
            httpResponse.addHeader("Mcp-Session-Id", sessionId)
        }
        return httpResponse
    }

    private fun readBody(session: IHTTPSession): String {
        val length = session.headers["content-length"]?.toLongOrNull() ?: 0L
        if (length <= 0L) return ""
        val input = session.inputStream ?: return ""
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (total < length) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), length - total).toInt())
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toString("UTF-8")
    }

    private fun withCommonHeaders(response: Response): Response {
        response.addHeader("Cache-Control", "no-store")
        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Headers", "Authorization, Content-Type, Mcp-Session-Id, Accept")
        response.addHeader("Access-Control-Expose-Headers", "Mcp-Session-Id")
        response.addHeader("Access-Control-Allow-Methods", "POST, GET, DELETE, OPTIONS")
        return response
    }

    private fun json(status: Response.Status, body: String): Response =
        withCommonHeaders(newFixedLengthResponse(status, MIME_JSON, body))

    private fun errorBody(message: String): String =
        JSONObject()
            .put(
                "error",
                JSONObject().put("code", -32000).put("message", message),
            )
            .toString()

    companion object {
        private const val MIME_JSON = "application/json; charset=utf-8"
    }
}
