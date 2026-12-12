package dev.mmcp.shizuku.tools

import android.content.Context
import dev.mmcp.shizuku.core.ShellExecutor
import dev.mmcp.shizuku.core.ToolRegistry
import org.json.JSONObject

/** Builds the tool list this server exposes. Keep it explicit and documented. */
object Toolset {
    fun build(
        context: Context,
        shell: ShellExecutor,
        serverInfo: () -> JSONObject,
    ): ToolRegistry {
        val tools = ArrayList<dev.mmcp.shizuku.core.Tool>()
        tools += ShellTools(shell).tools()
        tools += FileTools(shell).tools()
        tools += AppTools(context, shell).tools()
        tools += InputTools(shell).tools()
        tools += DeviceTools(context, shell, serverInfo).tools()
        return ToolRegistry(tools)
    }
}
