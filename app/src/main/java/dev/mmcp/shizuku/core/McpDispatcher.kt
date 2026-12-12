package dev.mmcp.shizuku.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * The JSON-RPC half of MCP. Transport (HTTP) lives in McpHttpServer; this class
 * is pure Kotlin so it can be unit tested on the JVM.
 */
class McpDispatcher(
    private val registry: ToolRegistry,
    private val serverName: String = "android-mcp-shizuku",
    private val serverVersion: String = "1.0.0",
    private val instructions: String = DEFAULT_INSTRUCTIONS,
) {

    fun handlePayload(body: String): String? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) {
            return errorResponse(null, PARSE_ERROR, "Parse error: empty body").toString()
        }
        return try {
            if (trimmed.startsWith("[")) {
                val batch = JSONArray(trimmed)
                val out = JSONArray()
                for (index in 0 until batch.length()) {
                    val message = batch.optJSONObject(index) ?: continue
                    handleMessage(message)?.let { out.put(it) }
                }
                if (out.length() == 0) null else out.toString()
            } else {
                handleMessage(JSONObject(trimmed))?.toString()
            }
        } catch (t: Throwable) {
            errorResponse(null, PARSE_ERROR, "Parse error: ${t.message ?: "invalid JSON"}").toString()
        }
    }

    /** Returns null for notifications, which get no JSON-RPC response. */
    fun handleMessage(message: JSONObject): JSONObject? {
        val hasId = message.has("id") && !message.isNull("id")
        val id = if (hasId) message.get("id") else null
        val method = message.optString("method", "")
        if (message.optString("jsonrpc") != "2.0" || method.isEmpty()) {
            return if (hasId) errorResponse(id, INVALID_REQUEST, "Invalid Request") else null
        }
        if (!hasId) return null

        return try {
            when (method) {
                "initialize" -> result(id, initializeResult(message.optJSONObject("params")))
                "ping" -> result(id, JSONObject())
                "tools/list" -> result(id, JSONObject().put("tools", registry.asJson()))
                "tools/call" -> toolsCall(id, message.optJSONObject("params"))
                "resources/list" -> result(id, JSONObject().put("resources", JSONArray()))
                "resources/templates/list" -> result(id, JSONObject().put("resourceTemplates", JSONArray()))
                "prompts/list" -> result(id, JSONObject().put("prompts", JSONArray()))
                "logging/setLevel" -> result(id, JSONObject())
                else -> errorResponse(id, METHOD_NOT_FOUND, "Method not found: $method")
            }
        } catch (t: Throwable) {
            errorResponse(id, INTERNAL_ERROR, "Internal error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun initializeResult(params: JSONObject?): JSONObject {
        val requested = params?.optString("protocolVersion", "") ?: ""
        val negotiated = if (SUPPORTED_PROTOCOL_VERSIONS.contains(requested)) {
            requested
        } else {
            LATEST_PROTOCOL_VERSION
        }
        return JSONObject()
            .put("protocolVersion", negotiated)
            .put(
                "capabilities",
                JSONObject().put("tools", JSONObject().put("listChanged", false))
            )
            .put(
                "serverInfo",
                JSONObject().put("name", serverName).put("version", serverVersion)
            )
            .put("instructions", instructions)
    }

    private fun toolsCall(id: Any?, params: JSONObject?): JSONObject {
        if (params == null) return errorResponse(id, INVALID_PARAMS, "Missing params")
        val name = params.optString("name", "")
        if (name.isEmpty()) return errorResponse(id, INVALID_PARAMS, "Missing tool name")
        val tool = registry.get(name)
            ?: return errorResponse(id, INVALID_PARAMS, "Unknown tool: $name")
        val arguments = params.optJSONObject("arguments") ?: JSONObject()
        val toolResult = try {
            tool.handler(arguments)
        } catch (t: Throwable) {
            ToolResult.error("Tool '$name' failed: ${t.message ?: t.javaClass.simpleName}")
        }
        return result(id, toolResult.toJson())
    }

    private fun result(id: Any?, value: JSONObject): JSONObject =
        JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL).put("result", value)

    private fun errorResponse(id: Any?, code: Int, message: String): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id ?: JSONObject.NULL)
            .put("error", JSONObject().put("code", code).put("message", message))

    companion object {
        const val LATEST_PROTOCOL_VERSION = "2025-06-18"
        val SUPPORTED_PROTOCOL_VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")

        const val PARSE_ERROR = -32700
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
        const val INTERNAL_ERROR = -32603

        const val DEFAULT_INSTRUCTIONS =
            "This server runs on an Android phone and controls it through Shizuku. " +
                "Every tool is listed by tools/list with its own schema. " +
                "shell_exec, input_*, ui_dump and screen_capture need Shizuku to be running " +
                "and the permission granted; when it is not, they return an error explaining that. " +
                "Prefer the narrow tools (file_*, app_*, input_*, ui_dump) over shell_exec when one fits."
    }
}
