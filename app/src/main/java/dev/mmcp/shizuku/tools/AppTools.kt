package dev.mmcp.shizuku.tools

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import dev.mmcp.shizuku.core.ShellExecutor
import dev.mmcp.shizuku.core.ShellQuote
import dev.mmcp.shizuku.core.Tool
import dev.mmcp.shizuku.core.ToolRegistry
import dev.mmcp.shizuku.core.ToolResult
import org.json.JSONArray
import org.json.JSONObject

class AppTools(
    private val context: Context,
    private val shell: ShellExecutor,
) {

    fun tools(): List<Tool> = listOf(
        Tool(
            name = "app_list",
            description = "List installed apps with package name, label, version and whether it is launchable.",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put(
                        "filter",
                        ToolRegistry.string("Which apps to include.", default = "user", enum = listOf("user", "system", "all"))
                    )
                    .put("query", ToolRegistry.string("Case-insensitive filter on package name or label."))
                    .put("limit", ToolRegistry.integer("Maximum entries returned.", default = 200, minimum = 1, maximum = 2000)),
                required = emptyList(),
            ),
        ) { args -> list(args) },
        Tool(
            name = "app_launch",
            description = "Launch an app by package name, optionally a specific activity. Uses Shizuku (am start) " +
                "when available so it works while the screen is elsewhere; otherwise starts the launch intent from the app.",
            inputSchema = ToolRegistry.schema(
                JSONObject()
                    .put("package", ToolRegistry.string("Package name, e.g. com.android.settings."))
                    .put("activity", ToolRegistry.string("Optional activity class, e.g. .Settings"))
                    .put("force_stop_first", ToolRegistry.boolean("Run am force-stop before starting.", default = false)),
                required = listOf("package"),
            ),
        ) { args -> launch(args) },
    )

    private fun list(args: JSONObject): ToolResult {
        val filter = args.optString("filter", "user").lowercase()
        val query = args.optString("query", "").lowercase()
        val limit = args.optInt("limit", 200).coerceIn(1, 2000)
        val pm = context.packageManager
        val packages = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val items = ArrayList<JSONObject>()

        for (info in packages) {
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (filter == "user" && isSystem) continue
            if (filter == "system" && !isSystem) continue
            val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName)
            if (query.isNotEmpty() &&
                !info.packageName.lowercase().contains(query) &&
                !label.lowercase().contains(query)
            ) {
                continue
            }
            val launchIntent = pm.getLaunchIntentForPackage(info.packageName)
            items.add(
                JSONObject()
                    .put("package", info.packageName)
                    .put("label", label)
                    .put("system", isSystem)
                    .put("launchable", launchIntent != null)
                    .put("version_name", runCatching { pm.getPackageInfo(info.packageName, 0).versionName }.getOrNull() ?: JSONObject.NULL)
            )
        }
        items.sortBy { it.optString("label").lowercase() }

        val arr = JSONArray()
        for (item in items.take(limit)) arr.put(item)
        return ToolResult.json(
            JSONObject()
                .put("count", items.size)
                .put("truncated", items.size > limit)
                .put("apps", arr)
        )
    }

    private fun launch(args: JSONObject): ToolResult {
        val pkg = args.optString("package", "")
        if (pkg.isBlank()) return ToolResult.error("package is required")
        val activity = args.optString("activity", "")
        val forceStop = args.optBoolean("force_stop_first", false)

        if (shell.isAvailable()) {
            val component = if (activity.isBlank()) pkg else "$pkg/${if (activity.startsWith(".")) "$pkg$activity" else activity}"
            val command = buildString {
                if (forceStop) append("am force-stop ${ShellQuote.single(pkg)} && ")
                if (activity.isBlank()) {
                    append("monkey -p ${ShellQuote.single(pkg)} -c android.intent.category.LAUNCHER 1")
                } else {
                    append("am start -W -n ${ShellQuote.single(component)}")
                }
            }
            val result = shell.exec(command, 20_000)
            val ok = result.exitCode == 0 && !result.stdout.contains("No activities found")
            return ToolResult.json(
                JSONObject()
                    .put("launched", ok)
                    .put("via", "shizuku")
                    .put("exit_code", result.exitCode)
                    .put("output", (result.stdout + result.stderr).trim())
            )
        }

        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return ToolResult.error("$pkg has no launcher activity, and Shizuku is unavailable: " + shell.unavailableReason())
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            ToolResult.json(JSONObject().put("launched", true).put("via", "app").put("note", "Background activity starts may be blocked on Android 10+; enable Shizuku for reliable launches."))
        } catch (t: Throwable) {
            ToolResult.error("Launch failed: ${t.message}. Shizuku is unavailable: " + shell.unavailableReason())
        }
    }
}
