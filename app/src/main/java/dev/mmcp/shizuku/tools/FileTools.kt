package dev.mmcp.shizuku.tools

import dev.mmcp.shizuku.core.ShellExecutor
import dev.mmcp.shizuku.core.ShellQuote
import dev.mmcp.shizuku.core.TextLimits
import dev.mmcp.shizuku.core.Tool
import dev.mmcp.shizuku.core.ToolRegistry
import dev.mmcp.shizuku.core.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Base64

/**
 * File access. Direct java.io is tried first (works inside the app sandbox and
 * for files the app owns); anything else goes through Shizuku's shell, which is
 * what makes paths like /data/local/tmp or other apps' directories reachable.
 */
class FileTools(private val shell: ShellExecutor) {

    fun tools(): List<Tool> = listOf(
        Tool(
            name = "file_read",
            description = "Read a file. Text by default; set encoding=base64 for binary files. " +
                "Falls back to Shizuku when the app itself cannot read the path.",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put("path", ToolRegistry.string("Absolute path on the phone."))
                    .put(
                        "encoding",
                        ToolRegistry.string("How to return the bytes.", default = "utf-8", enum = listOf("utf-8", "base64"))
                    )
                    .put(
                        "max_bytes",
                        ToolRegistry.integer("Read at most this many bytes.", default = 200_000, minimum = 1, maximum = 8_000_000)
                    ),
                required = listOf("path"),
            ),
        ) { args -> read(args) },
        Tool(
            name = "file_write",
            description = "Write or append to a file. Creates parent directories when mkdirs is true. " +
                "Falls back to Shizuku when the app itself cannot write the path.",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put("path", ToolRegistry.string("Absolute path on the phone."))
                    .put("content", ToolRegistry.string("File content. Base64 when encoding=base64."))
                    .put("encoding", ToolRegistry.string("How to decode content.", default = "utf-8", enum = listOf("utf-8", "base64")))
                    .put("append", ToolRegistry.boolean("Append instead of overwriting.", default = false))
                    .put("mkdirs", ToolRegistry.boolean("Create parent directories.", default = true)),
                required = listOf("path", "content"),
            ),
        ) { args -> write(args) },
        Tool(
            name = "file_list",
            description = "List a directory with names, sizes and modification times.",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put("path", ToolRegistry.string("Absolute directory path.", default = "/sdcard"))
                    .put("show_hidden", ToolRegistry.boolean("Include dot files.", default = true))
                    .put("limit", ToolRegistry.integer("Maximum entries.", default = 500, minimum = 1, maximum = 5000)),
                required = listOf("path"),
            ),
        ) { args -> list(args) },
    )

    private fun read(args: JSONObject): ToolResult {
        val path = args.optString("path", "")
        if (path.isBlank()) return ToolResult.error("path is required")
        val encoding = args.optString("encoding", "utf-8").lowercase()
        val maxBytes = args.optInt("max_bytes", 200_000).coerceIn(1, 8_000_000)
        val file = File(path)

        if (file.isFile && file.canRead()) {
            val bytes = file.inputStream().use { stream -> readLimited(stream, maxBytes) }
            return payload(path, bytes, encoding, file.length())
        }

        if (!shell.isAvailable()) {
            return ToolResult.error("Cannot read $path directly and Shizuku is unavailable: " + shell.unavailableReason())
        }
        if (encoding == "base64") {
            val result = shell.exec("base64 -w 0 ${ShellQuote.single(path)}", 20_000)
            if (result.exitCode != 0) return ToolResult.error("read failed: ${result.stderr.ifBlank { "exit ${result.exitCode}" }}")
            val raw = result.stdout.trim()
            return ToolResult.json(
                JSONObject()
                    .put("path", path)
                    .put("encoding", "base64")
                    .put("content", TextLimits.truncate(raw, maxBytes).text)
                    .put("truncated", raw.length > maxBytes)
            )
        }
        val result = shell.exec("cat ${ShellQuote.single(path)}", 20_000)
        if (result.exitCode != 0) return ToolResult.error("read failed: ${result.stderr.ifBlank { "exit ${result.exitCode}" }}")
        val truncated = TextLimits.truncate(result.stdout, maxBytes)
        return ToolResult.json(
            JSONObject()
                .put("path", path)
                .put("encoding", "utf-8")
                .put("content", truncated.text)
                .put("truncated", truncated.truncated)
        )
    }

    /** InputStream.readNBytes is API 33+; this works on every supported release. */
    private fun readLimited(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buffer, 0, minOf(buffer.size, maxBytes - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun payload(path: String, bytes: ByteArray, encoding: String, fileSize: Long): ToolResult {
        return if (encoding == "base64") {
            ToolResult.json(
                JSONObject()
                    .put("path", path)
                    .put("encoding", "base64")
                    .put("content", Base64.getEncoder().encodeToString(bytes))
                    .put("bytes_read", bytes.size)
                    .put("file_size", fileSize)
                    .put("truncated", fileSize > bytes.size)
            )
        } else {
            val text = String(bytes, Charsets.UTF_8)
            val truncated = TextLimits.truncate(text, bytes.size.coerceAtLeast(1))
            ToolResult.json(
                JSONObject()
                    .put("path", path)
                    .put("encoding", "utf-8")
                    .put("content", truncated.text)
                    .put("bytes_read", bytes.size)
                    .put("file_size", fileSize)
                    .put("truncated", fileSize > bytes.size)
            )
        }
    }

    private fun write(args: JSONObject): ToolResult {
        val path = args.optString("path", "")
        if (path.isBlank()) return ToolResult.error("path is required")
        val content = args.optString("content", "")
        val encoding = args.optString("encoding", "utf-8").lowercase()
        val append = args.optBoolean("append", false)
        val mkdirs = args.optBoolean("mkdirs", true)
        val bytes = if (encoding == "base64") {
            try {
                Base64.getMimeDecoder().decode(content)
            } catch (t: IllegalArgumentException) {
                return ToolResult.error("content is not valid base64: ${t.message}")
            }
        } else {
            content.toByteArray(Charsets.UTF_8)
        }

        val file = File(path)
        val directOk = try {
            if (mkdirs) file.parentFile?.mkdirs()
            FileOutputStream(file, append).use { it.write(bytes) }
            true
        } catch (t: Throwable) {
            false
        }

        if (!directOk) {
            if (!shell.isAvailable()) {
                return ToolResult.error("Cannot write $path directly and Shizuku is unavailable: " + shell.unavailableReason())
            }
            val parent = file.parent
            val redirect = if (append) ">>" else ">"
            val prefix = if (mkdirs && parent != null) "mkdir -p ${ShellQuote.single(parent)} && " else ""
            val command = if (encoding == "base64") {
                "$prefix base64 -d $redirect ${ShellQuote.single(path)}"
            } else {
                "$prefix cat $redirect ${ShellQuote.single(path)}"
            }
            val stdin = if (encoding == "base64") content.toByteArray(Charsets.UTF_8) else bytes
            val result = shell.execWithStdin(command, stdin, 30_000)
            if (result.exitCode != 0) {
                return ToolResult.error("write failed: ${result.stderr.ifBlank { "exit ${result.exitCode}" }}")
            }
        }

        val size = if (file.canRead()) file.length() else -1L
        return ToolResult.json(
            JSONObject()
                .put("path", path)
                .put("bytes_written", bytes.size)
                .put("append", append)
                .put("verified_size", size)
        )
    }

    private fun list(args: JSONObject): ToolResult {
        val path = args.optString("path", "/sdcard")
        val showHidden = args.optBoolean("show_hidden", true)
        val limit = args.optInt("limit", 500).coerceIn(1, 5000)
        val dir = File(path)

        if (dir.isDirectory && dir.canRead()) {
            val entries = dir.listFiles() ?: emptyArray()
            val visible = entries.filter { showHidden || !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase() }
            val arr = JSONArray()
            for (entry in visible.take(limit)) {
                arr.put(
                    JSONObject()
                        .put("name", entry.name)
                        .put("path", entry.absolutePath)
                        .put("directory", entry.isDirectory)
                        .put("size", if (entry.isFile) entry.length() else JSONObject.NULL)
                        .put("modified_ms", entry.lastModified())
                )
            }
            return ToolResult.json(
                JSONObject()
                    .put("path", path)
                    .put("count", visible.size)
                    .put("truncated", visible.size > limit)
                    .put("entries", arr)
            )
        }

        if (!shell.isAvailable()) {
            return ToolResult.error("Cannot list $path directly and Shizuku is unavailable: " + shell.unavailableReason())
        }
        val result = shell.exec("ls -la ${ShellQuote.single(path)}", 20_000)
        if (result.exitCode != 0) return ToolResult.error("list failed: ${result.stderr.ifBlank { "exit ${result.exitCode}" }}")
        val truncated = TextLimits.truncate(result.stdout, 100_000)
        return ToolResult.json(
            JSONObject()
                .put("path", path)
                .put("listing", truncated.text)
                .put("truncated", truncated.truncated)
        )
    }
}
