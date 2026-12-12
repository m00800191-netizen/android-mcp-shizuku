package dev.mmcp.shizuku.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.mmcp.shizuku.BuildConfig
import dev.mmcp.shizuku.MainActivity
import dev.mmcp.shizuku.R
import dev.mmcp.shizuku.core.HostPolicy
import dev.mmcp.shizuku.core.McpDispatcher
import dev.mmcp.shizuku.tools.Toolset
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/** Foreground service that owns the HTTP server for as long as the app runs it. */
class McpService : Service() {

    data class Status(
        val running: Boolean,
        val bindAddress: String,
        val port: Int,
        val error: String? = null,
    )

    private var server: McpHttpServer? = null
    private var serverStartedAt = 0L
    private val requests = AtomicLong(0)

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServer()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForegroundSafely()
                startServer()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopServer()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely() {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, McpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(statusLine())
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(0, "Stop", stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun statusLine(): String {
        val current = status
        return if (current.running) {
            "${current.bindAddress}:${current.port} · ${requests.get()} requests"
        } else {
            current.error ?: "Starting…"
        }
    }

    private fun refreshNotification() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(statusLine())
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(openApp)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun startServer() {
        if (server != null) return
        val prefs = Prefs(this)
        val bindAddress = if (prefs.allowLan) "0.0.0.0" else "127.0.0.1"
        val port = prefs.port

        Thread {
            try {
                val shell = ShizukuShell(this)
                val dispatcher = McpDispatcher(
                    registry = Toolset.build(this, shell) { serverJson() },
                    serverName = "android-mcp-shizuku",
                    serverVersion = BuildConfig.VERSION_NAME,
                )
                val http = McpHttpServer(
                    hostname = bindAddress,
                    port = port,
                    prefs = prefs,
                    dispatcher = dispatcher,
                    hostPolicy = HostPolicy { Net.localAddresses() },
                    logger = { line -> android.util.Log.d("McpHttpServer", line) },
                )
                http.start(SOCKET_READ_TIMEOUT, false)
                server = http
                serverStartedAt = System.currentTimeMillis()
                status = Status(true, bindAddress, port, null)
                prefs.running = true
            } catch (t: Throwable) {
                status = Status(false, bindAddress, port, "Could not start on port $port: ${t.message}")
                prefs.running = false
            }
            refreshNotification()
        }.start()
    }

    private fun stopServer() {
        val http = server
        server = null
        try {
            http?.stop()
        } catch (t: Throwable) {
            // Already stopped.
        }
        status = Status(false, status.bindAddress, status.port, null)
        Prefs(this).running = false
    }

    private fun serverJson(): JSONObject {
        val current = status
        return JSONObject()
            .put("running", current.running)
            .put("bind_address", current.bindAddress)
            .put("port", current.port)
            .put("uptime_ms", if (serverStartedAt == 0L) 0 else System.currentTimeMillis() - serverStartedAt)
            .put("requests", server?.requests?.get() ?: 0L)
            .put("version", BuildConfig.VERSION_NAME)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "dev.mmcp.shizuku.action.START"
        const val ACTION_STOP = "dev.mmcp.shizuku.action.STOP"
        private const val CHANNEL_ID = "mcp_server"
        private const val NOTIFICATION_ID = 42
        private const val SOCKET_READ_TIMEOUT = 30_000

        @Volatile
        var status: Status = Status(false, "127.0.0.1", Prefs.DEFAULT_PORT)

        fun start(context: Context) {
            val intent = Intent(context, McpService::class.java).setAction(ACTION_START)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, McpService::class.java).setAction(ACTION_STOP))
        }
    }
}
