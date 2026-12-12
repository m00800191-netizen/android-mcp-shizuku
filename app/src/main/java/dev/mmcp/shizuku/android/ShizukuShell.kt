package dev.mmcp.shizuku.android

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Looper
import dev.mmcp.shizuku.BuildConfig
import dev.mmcp.shizuku.IRemoteShell
import dev.mmcp.shizuku.core.ShellExecutor
import dev.mmcp.shizuku.core.ShellQuote
import dev.mmcp.shizuku.core.ShellResult
import dev.mmcp.shizuku.core.ShellResultBytes
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.util.UUID

/**
 * Shizuku does not expose a public "run this command" call, so the app binds a
 * user service: Shizuku starts [ShellService] in its own process, and the
 * commands it runs inherit Shizuku's identity (uid 2000, or uid 0 with root).
 *
 * Binding is lazy and blocking, so it must never happen on the main thread.
 */
class ShizukuShell(private val context: android.content.Context) : ShellExecutor {

    private val lock = java.lang.Object()
    @Volatile private var remote: IRemoteShell? = null
    private var binding = false

    private val serviceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShellService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(1)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            remote = binder?.let { IRemoteShell.Stub.asInterface(it) }
            synchronized(lock) { lock.notifyAll() }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
        }
    }

    private val binderDead = Shizuku.OnBinderDeadListener {
        remote = null
        synchronized(lock) { lock.notifyAll() }
    }

    init {
        try {
            Shizuku.addBinderDeadListener(binderDead)
        } catch (t: Throwable) {
            // Shizuku is not installed; nothing to listen to.
        }
    }

    private fun binderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    private fun permissionGranted(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    private fun isPreV11(): Boolean = try {
        Shizuku.isPreV11()
    } catch (t: Throwable) {
        false
    }

    override fun isAvailable(): Boolean = binderAlive() && permissionGranted() && !isPreV11()

    override fun unavailableReason(): String = when {
        !binderAlive() ->
            "Shizuku is not running. Open the Shizuku app and start it " +
                "(wireless debugging on Android 11+, or `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh`), then try again."
        isPreV11() -> "The installed Shizuku is older than v11 and cannot run user services. Update Shizuku."
        !permissionGranted() ->
            "Shizuku is running but MCP Shizuku has no permission yet. " +
                "Open the MCP Shizuku app and tap \"Grant Shizuku permission\"."
        else -> "Shizuku is unavailable."
    }

    /** Binds the user service on first use. Returns null when it cannot bind. */
    fun ensureBound(timeoutMs: Long = 8_000): IRemoteShell? {
        remote?.let { return it }
        if (!isAvailable()) return null
        if (Looper.myLooper() == Looper.getMainLooper()) return null

        synchronized(lock) {
            remote?.let { return it }
            if (!binding) {
                binding = true
                try {
                    Shizuku.bindUserService(serviceArgs, connection)
                } catch (t: Throwable) {
                    binding = false
                    return null
                }
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            while (remote == null && System.currentTimeMillis() < deadline) {
                try {
                    lock.wait(200)
                } catch (t: InterruptedException) {
                    break
                }
            }
            binding = false
            return remote
        }
    }

    override fun exec(command: String, timeoutMs: Long, workdir: String?): ShellResult {
        val service = ensureBound() ?: return ShellResult(-1, "", unavailableReason())
        return try {
            val payload = JSONObject(service.execText(command, timeoutMs, workdir))
            ShellResult(
                exitCode = payload.optInt("exit_code", -1),
                stdout = payload.optString("stdout", ""),
                stderr = payload.optString("stderr", ""),
                timedOut = payload.optBoolean("timed_out", false),
            )
        } catch (t: Throwable) {
            remote = null
            ShellResult(-1, "", "Shizuku call failed: ${t.message}")
        }
    }

    override fun execWithStdin(command: String, stdin: ByteArray, timeoutMs: Long): ShellResult {
        val service = ensureBound() ?: return ShellResult(-1, "", unavailableReason())
        val tempPath = "/data/local/tmp/.mcp_stdin_${UUID.randomUUID().toString().replace("-", "")}"
        try {
            var offset = 0
            var append = false
            if (stdin.isEmpty()) {
                service.writeChunk(tempPath, false, ByteArray(0))
            }
            while (offset < stdin.size) {
                val end = minOf(offset + CHUNK_BYTES, stdin.size)
                val ok = service.writeChunk(tempPath, append, stdin.copyOfRange(offset, end))
                if (!ok) return ShellResult(-1, "", "could not stage stdin on the device")
                append = true
                offset = end
            }
            return exec("$command < ${ShellQuote.single(tempPath)}", timeoutMs)
        } finally {
            try {
                service.execText("rm -f ${ShellQuote.single(tempPath)}", 5_000, null)
            } catch (t: Throwable) {
                // Best effort cleanup.
            }
        }
    }

    override fun execBytes(command: String, timeoutMs: Long): ShellResultBytes {
        val service = ensureBound() ?: return ShellResultBytes(-1, ByteArray(0), unavailableReason())
        val tempPath = "/data/local/tmp/.mcp_out_${UUID.randomUUID().toString().replace("-", "")}"
        try {
            val result = exec("($command) > ${ShellQuote.single(tempPath)}", timeoutMs)
            val size = service.fileSize(tempPath)
            if (size <= 0) return ShellResultBytes(result.exitCode, ByteArray(0), result.stderr, result.timedOut)
            if (size > MAX_BYTES) {
                return ShellResultBytes(result.exitCode, ByteArray(0), "output larger than ${MAX_BYTES} bytes", result.timedOut)
            }
            val out = java.io.ByteArrayOutputStream()
            var offset = 0L
            while (offset < size) {
                val chunk = service.readChunk(tempPath, offset, CHUNK_BYTES)
                if (chunk.isEmpty()) break
                out.write(chunk)
                offset += chunk.size
            }
            return ShellResultBytes(result.exitCode, out.toByteArray(), result.stderr, result.timedOut)
        } catch (t: Throwable) {
            remote = null
            return ShellResultBytes(-1, ByteArray(0), "Shizuku call failed: ${t.message}", false)
        } finally {
            try {
                service.execText("rm -f ${ShellQuote.single(tempPath)}", 5_000, null)
            } catch (t: Throwable) {
                // Best effort cleanup.
            }
        }
    }

    /** For the UI and device_state. */
    fun identity(): String? = try {
        ensureBound(3_000)?.identity()
    } catch (t: Throwable) {
        null
    }

    companion object {
        private const val CHUNK_BYTES = 256 * 1024
        private const val MAX_BYTES = 12_000_000
    }
}
