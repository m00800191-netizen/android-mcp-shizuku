package dev.mmcp.shizuku.tools

import dev.mmcp.shizuku.core.Content
import dev.mmcp.shizuku.core.ShellExecutor
import dev.mmcp.shizuku.core.ShellQuote
import dev.mmcp.shizuku.core.TextLimits
import dev.mmcp.shizuku.core.Tool
import dev.mmcp.shizuku.core.ToolRegistry
import dev.mmcp.shizuku.core.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory

/** Touch input, UI tree and screenshots. All of these need Shizuku. */
class InputTools(private val shell: ShellExecutor) {

    fun tools(): List<Tool> = listOf(
        Tool(
            name = "input_tap",
            description = "Tap once at screen coordinates (pixels, from the top-left corner).",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put("x", ToolRegistry.integer("X in pixels.", minimum = 0))
                    .put("y", ToolRegistry.integer("Y in pixels.", minimum = 0)),
                required = listOf("x", "y"),
            ),
        ) { args -> tap(args) },
        Tool(
            name = "input_swipe",
            description = "Swipe or drag from one point to another.",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put("x1", ToolRegistry.integer("Start X.", minimum = 0))
                    .put("y1", ToolRegistry.integer("Start Y.", minimum = 0))
                    .put("x2", ToolRegistry.integer("End X.", minimum = 0))
                    .put("y2", ToolRegistry.integer("End Y.", minimum = 0))
                    .put("duration_ms", ToolRegistry.integer("Swipe duration.", default = 300, minimum = 1, maximum = 10_000)),
                required = listOf("x1", "y1", "x2", "y2"),
            ),
        ) { args -> swipe(args) },
        Tool(
            name = "input_text",
            description = "Type text into the focused field. Spaces are handled; use key events for Enter.",
            inputSchema = ToolRegistry.schema(
                JSONObject().put("text", ToolRegistry.string("Text to type.")),
                required = listOf("text"),
            ),
        ) { args -> typeText(args) },
        Tool(
            name = "ui_dump",
            description = "Dump the current UI hierarchy (uiautomator). Returns a compact list of nodes with " +
                "text, content description, resource id and bounds, plus the raw XML when raw=true.",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put("raw", ToolRegistry.boolean("Include the raw uiautomator XML.", default = false))
                    .put("max_nodes", ToolRegistry.integer("Maximum nodes in the compact list.", default = 300, minimum = 1, maximum = 2000)),
                required = emptyList(),
            ),
        ) { args -> uiDump(args) },
        Tool(
            name = "screen_capture",
            description = "Take a screenshot and return it as a PNG image.",
            inputSchema = ToolRegistry.schema(
                JSONObject().put("save_to", ToolRegistry.string("Optional path to also save the PNG on the phone.")),
                required = emptyList(),
            ),
        ) { args -> screenCapture(args) },
    )

    private fun tap(args: JSONObject): ToolResult {
        if (!shell.isAvailable()) return ToolResult.error(shell.unavailableReason())
        val x = args.optInt("x", -1)
        val y = args.optInt("y", -1)
        if (x < 0 || y < 0) return ToolResult.error("x and y are required")
        val result = shell.exec("input tap $x $y", 10_000)
        return ToolResult.json(
            JSONObject()
                .put("tapped", result.exitCode == 0)
                .put("x", x)
                .put("y", y)
                .put("stderr", result.stderr.trim())
        )
    }

    private fun swipe(args: JSONObject): ToolResult {
        if (!shell.isAvailable()) return ToolResult.error(shell.unavailableReason())
        val x1 = args.optInt("x1", -1)
        val y1 = args.optInt("y1", -1)
        val x2 = args.optInt("x2", -1)
        val y2 = args.optInt("y2", -1)
        if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) return ToolResult.error("x1, y1, x2 and y2 are required")
        val duration = args.optInt("duration_ms", 300).coerceIn(1, 10_000)
        val result = shell.exec("input swipe $x1 $y1 $x2 $y2 $duration", 15_000)
        return ToolResult.json(
            JSONObject()
                .put("swiped", result.exitCode == 0)
                .put("duration_ms", duration)
                .put("stderr", result.stderr.trim())
        )
    }

    private fun typeText(args: JSONObject): ToolResult {
        if (!shell.isAvailable()) return ToolResult.error(shell.unavailableReason())
        val text = args.optString("text", "")
        if (text.isEmpty()) return ToolResult.error("text is required")
        val result = shell.exec("input text ${ShellQuote.inputText(text)}", 15_000)
        return ToolResult.json(
            JSONObject()
                .put("typed", result.exitCode == 0)
                .put("characters", text.length)
                .put("stderr", result.stderr.trim())
        )
    }

    private fun uiDump(args: JSONObject): ToolResult {
        if (!shell.isAvailable()) return ToolResult.error(shell.unavailableReason())
        val includeRaw = args.optBoolean("raw", false)
        val maxNodes = args.optInt("max_nodes", 300).coerceIn(1, 2000)
        val path = "/data/local/tmp/mcp_ui_dump.xml"
        val command = "uiautomator dump ${ShellQuote.single(path)} >/dev/null 2>&1 && cat ${ShellQuote.single(path)}"
        var result = shell.exec(command, 30_000)
        var xml = result.stdout.trim()
        if (xml.isEmpty()) {
            // uiautomator refuses to dump while the window is animating; one retry covers most cases.
            Thread.sleep(600)
            result = shell.exec(command, 30_000)
            xml = result.stdout.trim()
        }
        if (xml.isEmpty()) {
            return ToolResult.error("uiautomator dump returned nothing: ${result.stderr.trim().ifBlank { "exit ${result.exitCode}" }}")
        }
        val payload = JSONObject()
        val nodes = try {
            parseNodes(xml, maxNodes)
        } catch (t: Throwable) {
            JSONArray()
        }
        payload.put("node_count", nodes.length())
        payload.put("nodes", nodes)
        if (includeRaw) {
            payload.put("xml", TextLimits.truncate(xml, 400_000).text)
        }
        return ToolResult.json(payload)
    }

    private fun parseNodes(xml: String, maxNodes: Int): JSONArray {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        val builder = factory.newDocumentBuilder()
        val document = builder.parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val arr = JSONArray()
        val queue = ArrayDeque<Pair<Element, Int>>()
        val root = document.documentElement ?: return arr
        queue.add(root to 0)
        while (queue.isNotEmpty() && arr.length() < maxNodes) {
            val (element, depth) = queue.removeFirst()
            val text = element.getAttribute("text").trim()
            val desc = element.getAttribute("content-desc").trim()
            val id = element.getAttribute("resource-id").trim()
            val clickable = element.getAttribute("clickable") == "true"
            if (text.isNotEmpty() || desc.isNotEmpty() || id.isNotEmpty() || clickable) {
                arr.put(
                    JSONObject()
                        .put("class", element.getAttribute("class"))
                        .put("text", text)
                        .put("content_desc", desc)
                        .put("resource_id", id)
                        .put("bounds", element.getAttribute("bounds"))
                        .put("clickable", clickable)
                        .put("scrollable", element.getAttribute("scrollable") == "true")
                        .put("enabled", element.getAttribute("enabled") == "true")
                        .put("depth", depth)
                )
            }
            val children = element.childNodes
            for (index in 0 until children.length) {
                val child = children.item(index)
                if (child is Element) queue.add(child to depth + 1)
            }
        }
        return arr
    }

    private fun screenCapture(args: JSONObject): ToolResult {
        if (!shell.isAvailable()) return ToolResult.error(shell.unavailableReason())
        val bytes = shell.execBytes("screencap -p", 30_000)
        if (bytes.exitCode != 0 || bytes.stdout.isEmpty()) {
            return ToolResult.error("screencap failed: ${bytes.stderr.trim().ifBlank { "exit ${bytes.exitCode}" }}")
        }
        if (bytes.stdout.size < 8 || bytes.stdout[1] != 'P'.code.toByte()) {
            return ToolResult.error("screencap did not return a PNG")
        }
        val saveTo = args.optString("save_to", "").ifBlank { null }
        val note = JSONObject().put("bytes", bytes.stdout.size).put("mime_type", "image/png")
        if (saveTo != null) {
            val encoded = Base64.getEncoder().encodeToString(bytes.stdout)
            val write = shell.execWithStdin(
                "base64 -d > ${ShellQuote.single(saveTo)}",
                encoded.toByteArray(Charsets.UTF_8),
                30_000,
            )
            note.put("saved_to", saveTo).put("saved", write.exitCode == 0)
        }
        return ToolResult(
            listOf(
                Content.Image(Base64.getEncoder().encodeToString(bytes.stdout), "image/png"),
                Content.Text(note.toString(2)),
            )
        )
    }
}
