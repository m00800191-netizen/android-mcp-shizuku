package dev.mmcp.shizuku.core

import dev.mmcp.shizuku.tools.FileTools
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.Base64

class FileToolsTest {

    private val tools = FileTools(FakeShell()).tools().associateBy { it.name }

    @Test
    fun writeThenReadText() {
        val dir = Files.createTempDirectory("mcptest").toFile()
        val path = "${dir.absolutePath}/notes.txt"

        val write = tools.getValue("file_write").handler(
            JSONObject().put("path", path).put("content", "hello world")
        )
        assertEquals(false, write.isError)

        val read = tools.getValue("file_read").handler(JSONObject().put("path", path))
        assertEquals(false, read.isError)
        val payload = JSONObject((read.content.first() as Content.Text).text)
        assertEquals("hello world", payload.getString("content"))
    }

    @Test
    fun writeAndReadBase64RoundTrip() {
        val dir = Files.createTempDirectory("mcptest").toFile()
        val path = "${dir.absolutePath}/blob.bin"
        val raw = byteArrayOf(0, 1, 2, 3, 127, -1)
        val encoded = Base64.getEncoder().encodeToString(raw)

        tools.getValue("file_write").handler(
            JSONObject().put("path", path).put("content", encoded).put("encoding", "base64")
        )
        val read = tools.getValue("file_read").handler(
            JSONObject().put("path", path).put("encoding", "base64")
        )
        val payload = JSONObject((read.content.first() as Content.Text).text)
        assertEquals(encoded, payload.getString("content"))
    }

    @Test
    fun listReturnsEntries() {
        val dir = Files.createTempDirectory("mcptest").toFile()
        dir.resolve("a.txt").writeText("a")
        val result = tools.getValue("file_list").handler(JSONObject().put("path", dir.absolutePath))
        val payload = JSONObject((result.content.first() as Content.Text).text)
        assertTrue(payload.getInt("count") >= 1)
    }

    @Test
    fun readMissingPathWithoutShizukuIsAnError() {
        val noShell = FileTools(FakeShell(available = false)).tools().associateBy { it.name }
        val result = noShell.getValue("file_read").handler(JSONObject().put("path", "/does/not/exist"))
        assertTrue(result.isError)
    }
}
