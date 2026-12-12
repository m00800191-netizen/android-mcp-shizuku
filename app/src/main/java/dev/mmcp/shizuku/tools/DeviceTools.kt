package dev.mmcp.shizuku.tools

import android.app.KeyguardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import dev.mmcp.shizuku.core.ShellExecutor
import dev.mmcp.shizuku.core.Tool
import dev.mmcp.shizuku.core.ToolRegistry
import dev.mmcp.shizuku.core.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface

class DeviceTools(
    private val context: Context,
    private val shell: ShellExecutor,
    private val serverInfo: () -> JSONObject,
) {

    fun tools(): List<Tool> = listOf(
        Tool(
            name = "device_state",
            description = "Read device state: model and Android version, battery, screen lock state, network, " +
                "storage, uptime, Shizuku status and the MCP server's own status.",
            inputSchema = ToolRegistry.schema(JSONObject(), required = emptyList()),
        ) { deviceState() },
    )

    private fun deviceState(): ToolResult {
        val payload = JSONObject()

        payload.put(
            "device",
            JSONObject()
                .put("manufacturer", Build.MANUFACTURER)
                .put("brand", Build.BRAND)
                .put("model", Build.MODEL)
                .put("device", Build.DEVICE)
                .put("android_release", Build.VERSION.RELEASE)
                .put("sdk_int", Build.VERSION.SDK_INT)
                .put("security_patch", Build.VERSION.SECURITY_PATCH ?: JSONObject.NULL)
        )

        val battery = context.getSystemService(BatteryManager::class.java)
        if (battery != null) {
            payload.put(
                "battery",
                JSONObject()
                    .put("level_percent", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
                    .put("charging", battery.isCharging)
                    .put("status", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS))
                    .put("temperature_c", batteryTemperature())
            )
        }

        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        payload.put(
            "screen",
            JSONObject()
                .put("interactive", power?.isInteractive ?: JSONObject.NULL)
                .put("locked", keyguard?.isKeyguardLocked ?: JSONObject.NULL)
        )

        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val network = connectivity?.activeNetwork
        val capabilities = network?.let { connectivity.getNetworkCapabilities(it) }
        val transports = JSONArray()
        if (capabilities != null) {
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports.put("wifi")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.put("cellular")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.put("ethernet")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports.put("vpn")
        }
        payload.put(
            "network",
            JSONObject()
                .put("transports", transports)
                .put("addresses", addresses())
        )

        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        payload.put(
            "storage",
            JSONObject()
                .put("data_total_bytes", stat.totalBytes)
                .put("data_free_bytes", stat.availableBytes)
        )

        payload.put(
            "uptime",
            JSONObject()
                .put("device_uptime_ms", SystemClock.elapsedRealtime())
                .put("wall_clock_ms", System.currentTimeMillis())
        )

        val shizuku = JSONObject()
            .put("available", shell.isAvailable())
            .put("reason", if (shell.isAvailable()) "ready" else shell.unavailableReason())
        if (shell.isAvailable()) {
            val id = shell.exec("id", 5_000)
            if (id.exitCode == 0) shizuku.put("identity", id.stdout.trim())
        }
        payload.put("shizuku", shizuku)

        payload.put("server", serverInfo())
        return ToolResult.json(payload)
    }

    /** BatteryManager has no temperature property; it comes from the sticky broadcast. */
    private fun batteryTemperature(): Any {
        return try {
            val intent = context.registerReceiver(
                null,
                android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED),
            )
            val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (tenths < 0) JSONObject.NULL else tenths / 10.0
        } catch (t: Throwable) {
            JSONObject.NULL
        }
    }

    private fun addresses(): JSONArray {
        val arr = JSONArray()
        try {
            for (networkInterface in NetworkInterface.getNetworkInterfaces()) {
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                for (address in networkInterface.inetAddresses) {
                    if (address is Inet4Address) {
                        arr.put(
                            JSONObject()
                                .put("interface", networkInterface.name)
                                .put("address", address.hostAddress)
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            // Interface enumeration is best effort.
        }
        return arr
    }
}
