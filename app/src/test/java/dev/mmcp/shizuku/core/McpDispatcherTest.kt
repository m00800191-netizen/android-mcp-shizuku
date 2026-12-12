package dev.mmcp.shizuku.core

import dev.mmcp.shizuku.tools.FileTools
import dev.mmcp.shizuku.tools.ShellTools
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpDispatcherTest {

    private fun registry(shell: ShellExecutor = FakeShell()): ToolRegistry {
        val tools = ArrayList<Tool>()
        tools += ShellTools(shell).tools()
        tools += FileTools(shell).tools()
        return ToolRegistry(tools)
    }

    private fun dispatcher(shell: ShellExecutor = FakeShell()) =
        McpDispatcher(registry(shell), serverName = "test-server", serverVersion = "9.9.9")

    @Test
    fun initializeNegotiatesProtocolVersion() {
        val response = dispatcher().handlePayload(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}"""
        )
        val json = JSONObject(response!!)
        assertEquals("2.0", json.getString("jsonrpc"))
        assertEquals("2025-03-26", json.getJSONObject("result").getString("protocolVersion"))
        assertEquals("test-server", json.getJSONObject("result").getJSONObject("serverInfo").getString("name"))
        assertTrue(json.getJSONObject("result").getJSONObject("capabilities").has("tools"))
    }

    @Test
    fun initializeFallsBackToLatestForUnknownVersion() {
        val response = dispatcher().handlePayload(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}"""
        )
        assertEquals(
            McpDispatcher.LATEST_PROTOCOL_VERSION,
            JSONObject(response!!).getJSONObject("result").getString("protocolVersion"),
        )
    }

    @Test
    fun toolsListDescribesEveryTool() {
        val response = dispatcher().handlePayload("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        val tools = JSONObject(response!!).getJSONObject("result").getJSONArray("tools")
        assertTrue(tools.length() >= 6)
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
        assertTrue(names.contains("shell_exec"))
        assertTrue(names.contains("file_read"))
        assertTrue(names.contains("file_write"))
        assertTrue(names.contains("file_list"))
        for (index in 0 until tools.length()) {
            val tool = tools.getJSONObject(index)
            assertEquals("object", tool.getJSONObject("inputSchema").getString("type"))
            assertTrue(tool.getString("description").isNotEmpty())
        }
    }

    @Test
    fun toolsCallRunsShellExec() {
        val shell = FakeShell(result = ShellResult(0, "hello\n", ""))
        val response = dispatcher(shell).handlePayload(
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"shell_exec","arguments":{"command":"echo hello"}}}"""
        )
        val result = JSONObject(response!!).getJSONObject("result")
        assertEquals(false, result.getBoolean("isError"))
        val text = result.getJSONArray("content").getJSONObject(0).getString("text")
        val payload = JSONObject(text)
        assertEquals(0, payload.getInt("exit_code"))
        assertEquals("hello\n", payload.getString("stdout"))
        assertEquals(listOf("echo hello"), shell.commands)
    }

    @Test
    fun toolsCallReportsUnavailableShizuku() {
        val shell = FakeShell(available = false)
        val response = dispatcher(shell).handlePayload(
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"shell_exec","arguments":{"command":"id"}}}"""
        )
        val result = JSONObject(response!!).getJSONObject("result")
        assertTrue(result.getBoolean("isError"))
        assertTrue(result.getJSONArray("content").getJSONObject(0).getString("text").contains("Shizuku"))
    }

    @Test
    fun unknownToolIsInvalidParams() {
        val response = dispatcher().handlePayload(
            """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"nope","arguments":{}}}"""
        )
        assertEquals(McpDispatcher.INVALID_PARAMS, JSONObject(response!!).getJSONObject("error").getInt("code"))
    }

    @Test
    fun unknownMethodIsMethodNotFound() {
        val response = dispatcher().handlePayload("""{"jsonrpc":"2.0","id":6,"method":"does/not/exist"}""")
        assertEquals(McpDispatcher.METHOD_NOT_FOUND, JSONObject(response!!).getJSONObject("error").getInt("code"))
    }

    @Test
    fun notificationsGetNoResponse() {
        assertNull(dispatcher().handlePayload("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    }

    @Test
    fun malformedJsonIsParseError() {
        val response = dispatcher().handlePayload("{not json")
        assertEquals(McpDispatcher.PARSE_ERROR, JSONObject(response!!).getJSONObject("error").getInt("code"))
    }

    @Test
    fun batchRequestsReturnBatchResponse() {
        val response = dispatcher().handlePayload(
            """[{"jsonrpc":"2.0","id":7,"method":"ping"},{"jsonrpc":"2.0","id":8,"method":"ping"}]"""
        )
        assertNotNull(response)
        assertEquals(2, org.json.JSONArray(response).length())
    }
}
