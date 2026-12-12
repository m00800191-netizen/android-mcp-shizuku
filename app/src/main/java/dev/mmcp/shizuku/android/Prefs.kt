package dev.mmcp.shizuku.android

import android.content.Context
import dev.mmcp.shizuku.core.Tokens

/** Settings live in the app's private SharedPreferences. */
class Prefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("mcp_server", Context.MODE_PRIVATE)

    var token: String
        get() {
            val existing = prefs.getString(KEY_TOKEN, null)
            if (existing != null && existing.isNotEmpty()) return existing
            val fresh = Tokens.generate()
            prefs.edit().putString(KEY_TOKEN, fresh).apply()
            return fresh
        }
        set(value) {
            prefs.edit().putString(KEY_TOKEN, value).apply()
        }

    var port: Int
        get() = prefs.getInt(KEY_PORT, DEFAULT_PORT)
        set(value) {
            prefs.edit().putInt(KEY_PORT, value).apply()
        }

    /** Off by default: the server binds 127.0.0.1 unless this is turned on. */
    var allowLan: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_LAN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ALLOW_LAN, value).apply()
        }

    var running: Boolean
        get() = prefs.getBoolean(KEY_RUNNING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_RUNNING, value).apply()
        }

    fun regenerateToken(): String {
        val fresh = Tokens.generate()
        token = fresh
        return fresh
    }

    companion object {
        const val DEFAULT_PORT = 8765
        private const val KEY_TOKEN = "token"
        private const val KEY_PORT = "port"
        private const val KEY_ALLOW_LAN = "allow_lan"
        private const val KEY_RUNNING = "running"
    }
}
