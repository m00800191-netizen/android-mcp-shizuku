package dev.mmcp.shizuku.android

import android.content.pm.PackageManager
import android.os.Build
import dev.mmcp.shizuku.core.ShellExecutor
import dev.mmcp.shizuku.core.ShellResult
import dev.mmcp.shizuku.core.ShellResultBytes
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Runs commands through Shizuku's remote process. The process inherits the uid
 * Shizuku's server runs as: uid 2000 (`shell`) when Shizuku was started through
 * adb or wireless debugging, uid 0 (`root`) when Shizuku runs with root.
 */
class ShizukuShell : ShellExecutor {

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

    override fun isAvailable(): Boolean = binderAlive() && permissionGranted() && !isPreV11()

    private fun isPreV11(): Boolean = try {
        Shizuku.isPreV11()
    } catch (t: Throwable) {
        false
    }

    override fun unavailableReason(): String = when {
        !binderAlive() ->
            "Shizuku is not running. Open the Shizuku app and start it " +
                "(via wireless debugging on Android 11+, or `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh`), then try again."
        isPreV11() -> "The installed Shizuku is older than v11 and cannot start processes. Update Shizuku."
        !permissionGranted() ->
            "Shizuku is running but MCP Shizuku has no permission yet. " +
                "Open the MCP Shizuku app and tap \"Grant Shizuku permission\"."
        else -> "Shizuku is unavailable."
    }

    override fun exec(command: String, timeoutMs: Long, workdir: String?): ShellResult =
        execInternal(command, timeoutMs, workdir, null)

    override fun execWithStdin(command: String, stdin: ByteArray, timeoutMs: Long): ShellResult =
        execInternal(command, timeoutMs, null, stdin)

    override fun execBytes(command: String, timeoutMs: Long): ShellResultBytes {
        if (!isAvailable()) {
            return ShellResultBytes(-1, ByteArray(0), unavailableReason(), timedOut = false)
        }
        val process = try {
            Shizuku.newProcess(arrayOf("sh", "-c", command), null, null)
        } catch (t: Throwable) {
            return ShellResultBytes(-1, ByteArray(0), "Could not start process: ${t.message}", false)
        }
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val outThread = Thread { drain(process.inputStream, out, MAX_BINARY_BYTES) }
        val errThread = Thread { drain(process.errorStream, err, 64_000) }
        outThread.start()
        errThread.start()
        val finished = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            false
        }
        if (!finished) {
            process.destroy()
        }
        outThread.join(2000)
        errThread.join(2000)
        val exit = if (finished) safeExit(process) else -1
        return ShellResultBytes(exit, out.toByteArray(), err.toString("UTF-8"), !finished)
    }

    private fun execInternal(
        command: String,
        timeoutMs: Long,
        workdir: String?,
        stdin: ByteArray?,
    ): ShellResult {
        if (!isAvailable()) return ShellResult(-1, "", unavailableReason())

        val process = try {
            Shizuku.newProcess(arrayOf("sh", "-c", command), null, workdir)
        } catch (t: Throwable) {
            return ShellResult(-1, "", "Could not start process: ${t.message}")
        }

        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val outThread = Thread { drain(process.inputStream, out, MAX_TEXT_BYTES) }
        val errThread = Thread { drain(process.errorStream, err, 64_000) }
        outThread.start()
        errThread.start()

        if (stdin != null) {
            try {
                process.outputStream.use { it.write(stdin) }
            } catch (t: Throwable) {
                // The command may have exited before reading; the exit code tells the story.
            }
        } else {
            try {
                process.outputStream.close()
            } catch (t: Throwable) {
                // ignore
            }
        }

        val finished = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            false
        }
        if (!finished) {
            process.destroy()
        }
        outThread.join(2000)
        errThread.join(2000)

        return ShellResult(
            exitCode = if (finished) safeExit(process) else -1,
            stdout = out.toString("UTF-8"),
            stderr = err.toString("UTF-8"),
            timedOut = !finished,
        )
    }

    private fun safeExit(process: Process): Int = try {
        process.exitValue()
    } catch (t: Throwable) {
        -1
    }

    private fun drain(input: InputStream, sink: ByteArrayOutputStream, cap: Int) {
        val buffer = ByteArray(16 * 1024)
        var total = 0
        try {
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                if (total < cap) {
                    val keep = minOf(read, cap - total)
                    sink.write(buffer, 0, keep)
                    total += keep
                }
            }
        } catch (t: Throwable) {
            // Stream closed by process destruction; nothing else to do.
        }
    }

    companion object {
        const val MAX_TEXT_BYTES = 1_000_000
        const val MAX_BINARY_BYTES = 12_000_000

        /** Reports what Shizuku looks like right now, for the UI and device_state. */
        fun status(): String = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.O -> "unsupported Android version"
            else -> ShizukuShell().let { if (it.isAvailable()) "ready" else it.unavailableReason() }
        }
    }
}
