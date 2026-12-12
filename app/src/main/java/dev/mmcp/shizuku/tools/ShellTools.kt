package dev.mmcp.shizuku.tools

import dev.mmcp.shizuku.core.ShellExecutor
import dev.mmcp.shizuku.core.TextLimits
import dev.mmcp.shizuku.core.Tool
import dev.mmcp.shizuku.core.ToolRegistry
import dev.mmcp.shizuku.core.ToolResult
import org.json.JSONObject

class ShellTools(private val shell: ShellExecutor) {

    fun tools(): List<Tool> = listOf(
        Tool(
            name = "shell_exec",
            description = "Run a shell command on the phone through Shizuku. The process runs as " +
                "uid 2000 (shell) or uid 0 (root) depending on how Shizuku was started, not as the app. " +
                "Returns exit code, stdout and stderr. Use the narrower tools when one fits.",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put("command", ToolRegistry.string("Command line passed to `sh -c`."))
                    .put(
                        "timeout_ms",
                        ToolRegistry.integer(
                            "Kill the command after this many milliseconds.",
                            default = 30_000, minimum = 1_000, maximum = 120_000,
                        )
                    )
                    .put("workdir", ToolRegistry.string("Optional working directory.")),
                required = listOf("command"),
            ),
        ) { args -> shellExec(args) },
    )

    private fun shellExec(args: JSONObject): ToolResult {
        if (!shell.isAvailable()) return ToolResult.error(shell.unavailableReason())
        val command = args.optString("command", "")
        if (command.isBlank()) return ToolResult.error("command is required")
        val timeout = args.optInt("timeout_ms", 30_000).coerceIn(1_000, 120_000).toLong()
        val workdir = args.optString("workdir", "").ifBlank { null }
        val result = shell.exec(command, timeout, workdir)
        val stdout = TextLimits.truncate(result.stdout, 200_000)
        val stderr = TextLimits.truncate(result.stderr, 20_000)
        val payload = JSONObject()
            .put("exit_code", result.exitCode)
            .put("stdout", stdout.text)
            .put("stdout_truncated", stdout.truncated)
            .put("stderr", stderr.text)
            .put("timed_out", result.timedOut)
        return ToolResult.json(payload)
    }
}
