package dev.mmcp.shizuku

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import dev.mmcp.shizuku.android.McpService
import dev.mmcp.shizuku.android.Prefs
import rikka.shizuku.Shizuku

/**
 * The only screen: start the server, grant Shizuku permission, copy the token.
 * Everything else happens over MCP.
 */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var shizukuStatus: TextView
    private lateinit var serverStatus: TextView
    private lateinit var tokenText: TextView
    private lateinit var urlText: TextView
    private lateinit var portInput: EditText
    private lateinit var lanToggle: CheckBox
    private lateinit var lanWarning: TextView
    private lateinit var toggleButton: Button

    private val refreshTask = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val binderDead = Shizuku.OnBinderDeadListener { runOnUiThread { refresh() } }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        shizukuStatus = findViewById(R.id.shizukuStatus)
        serverStatus = findViewById(R.id.serverStatus)
        tokenText = findViewById(R.id.tokenText)
        urlText = findViewById(R.id.urlText)
        portInput = findViewById(R.id.portInput)
        lanToggle = findViewById(R.id.lanToggle)
        lanWarning = findViewById(R.id.lanWarning)
        toggleButton = findViewById(R.id.btnToggleServer)

        portInput.setText(prefs.port.toString())
        lanToggle.isChecked = prefs.allowLan
        lanWarning.visibility = if (prefs.allowLan) TextView.VISIBLE else TextView.GONE

        findViewById<Button>(R.id.btnGrant).setOnClickListener { requestShizukuPermission() }
        findViewById<Button>(R.id.btnShizukuApp).setOnClickListener { openShizuku() }
        findViewById<Button>(R.id.btnCopyToken).setOnClickListener { copy("token", prefs.token) }
        findViewById<Button>(R.id.btnCopyUrl).setOnClickListener { copy("endpoint", endpoint()) }
        findViewById<Button>(R.id.btnRegenerateToken).setOnClickListener { confirmRegenerate() }
        toggleButton.setOnClickListener { toggleServer() }

        lanToggle.setOnCheckedChangeListener { _, checked ->
            prefs.allowLan = checked
            lanWarning.visibility = if (checked) TextView.VISIBLE else TextView.GONE
            if (McpService.status.running) {
                McpService.stop(this)
                handler.postDelayed({ McpService.start(this) }, 500)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }

        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceived)
            Shizuku.addBinderDeadListener(binderDead)
            Shizuku.addRequestPermissionResultListener(permissionResult)
        } catch (t: Throwable) {
            // Shizuku is not installed; the UI still explains what to do.
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshTask)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshTask)
    }

    override fun onDestroy() {
        try {
            Shizuku.removeBinderReceivedListener(binderReceived)
            Shizuku.removeBinderDeadListener(binderDead)
            Shizuku.removeRequestPermissionResultListener(permissionResult)
        } catch (t: Throwable) {
            // Nothing registered.
        }
        super.onDestroy()
    }

    private fun refresh() {
        tokenText.text = prefs.token
        urlText.text = endpoint()

        val shizukuAvailable = try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            false
        }
        shizukuStatus.text = when {
            shizukuAvailable -> "Shizuku is running and permission is granted."
            else -> {
                val installed = try {
                    packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
                    true
                } catch (t: PackageManager.NameNotFoundException) {
                    false
                }
                if (!installed) {
                    "Shizuku is not installed. Install it, start it, then come back here."
                } else {
                    "Shizuku is not ready: " + (try {
                        if (!Shizuku.pingBinder()) "the Shizuku service is not running." else "permission is not granted."
                    } catch (t: Throwable) {
                        "the Shizuku service is not running."
                    })
                }
            }
        }

        val status = McpService.status
        serverStatus.text = if (status.running) {
            "Running on ${status.bindAddress}:${status.port}"
        } else {
            status.error ?: "Stopped"
        }
        toggleButton.text = if (status.running) "Stop server" else "Start server"
    }

    private fun endpoint(): String = "http://127.0.0.1:${prefs.port}/mcp"

    private fun requestShizukuPermission() {
        val alive = try {
            Shizuku.pingBinder()
        } catch (t: Throwable) {
            false
        }
        if (!alive) {
            toast("Start Shizuku first, then grant permission.")
            return
        }
        if (Shizuku.isPreV11()) {
            toast("This Shizuku is too old. Update it.")
            return
        }
        try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                toast("Permission is already granted.")
                return
            }
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                toast("Permission was denied earlier. Open Shizuku and allow MCP Shizuku.")
            }
            Shizuku.requestPermission(REQUEST_SHIZUKU)
        } catch (t: Throwable) {
            toast("Could not request permission: ${t.message}")
        }
    }

    private fun openShizuku() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=moe.shizuku.privileged.api"))
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/"))
        try {
            startActivity(market)
        } catch (t: Throwable) {
            startActivity(web)
        }
    }

    private fun toggleServer() {
        if (McpService.status.running) {
            McpService.stop(this)
            handler.postDelayed({ refresh() }, 300)
            return
        }
        val port = portInput.text.toString().toIntOrNull()
        if (port == null || port !in 1024..65535) {
            toast("Pick a port between 1024 and 65535.")
            return
        }
        prefs.port = port
        McpService.start(this)
        handler.postDelayed({ refresh() }, 500)
    }

    private fun confirmRegenerate() {
        AlertDialog.Builder(this)
            .setTitle("Generate a new token?")
            .setMessage("Every client using the old token stops working until you update it.")
            .setPositiveButton("Generate") { _, _ ->
                prefs.regenerateToken()
                refresh()
                toast("New token generated.")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun copy(label: String, value: String) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
        toast("Copied.")
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQUEST_SHIZUKU = 1001
        private const val REQUEST_NOTIFICATIONS = 1002
    }
}
