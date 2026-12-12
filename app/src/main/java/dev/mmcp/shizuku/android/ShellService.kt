package dev.mmcp.shizuku.android

import android.app.Service
import android.content.Intent
import android.os.IBinder
import dev.mmcp.shizuku.IRemoteShell
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * Runs inside the process Shizuku starts, so every command it launches inherits
 * Shizuku's uid: 2000 when Shizuku was started through adb or wireless
 * debugging, 0 when it runs with root.
 */
class ShellService : Service() {

    override fun onBind(intent: Intent?): IBinder = binder

    private val binder = object : IRemoteShell.Stub() {

        override fun execText(command: String, timeoutMs: Long, workdir: String?): String {
            val builder = ProcessBuilder("sh", "-c", command)
            if (!workdir.isNullOrBlank()) {
                val dir = File(workdir)
                if (dir.isDirectory) builder.directory(dir)
            }
            val process = try {
                builder.start()
            } catch (t: Throwable) {
                return JSONObject()
                    .put("exit_code", -1)
                    .put("stdout", "")
                    .put("stderr", "could not start: ${t.message}")
                    .put("timed_out", false)
                    .toString()
            }

            val out = ByteArrayOutputStream()
            val err = ByteArrayOutputStream()
            val outThread = Thread { drain(process.inputStream, out, MAX_STDOUT) }
            val errThread = Thread { drain(process.errorStream, err, MAX_STDERR) }
            outThread.start()
            errThread.start()
            try {
                process.outputStream.close()
            } catch (t: Throwable) {
                // Nothing was written to stdin.
            }

            val finished = try {
                process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (t: Throwable) {
                false
            }
            if (!finished) process.destroy()
            outThread.join(2000)
            errThread.join(2000)

            val exit = try {
                process.exitValue()
            } catch (t: Throwable) {
                -1
            }
            return JSONObject()
                .put("exit_code", exit)
                .put("stdout", out.toString("UTF-8"))
                .put("stderr", err.toString("UTF-8"))
                .put("timed_out", !finished)
                .toString()
        }

        override fun writeChunk(path: String, append: Boolean, data: ByteArray): Boolean = try {
            val file = File(path)
            file.parentFile?.mkdirs()
            java.io.FileOutputStream(file, append).use { stream -> stream.write(data) }
            true
        } catch (t: Throwable) {
            false
        }

        override fun readChunk(path: String, offset: Long, length: Int): ByteArray = try {
            RandomAccessFile(path, "r").use { file ->
                val size = file.length()
                if (offset >= size) {
                    ByteArray(0)
                } else {
                    val toRead = minOf(length.toLong(), size - offset).toInt()
                    val buffer = ByteArray(toRead)
                    file.seek(offset)
                    file.readFully(buffer)
                    buffer
                }
            }
        } catch (t: Throwable) {
            ByteArray(0)
        }

        override fun fileSize(path: String): Long = try {
            File(path).length()
        } catch (t: Throwable) {
            -1L
        }

        override fun identity(): String = try {
            val process = ProcessBuilder("id").start()
            process.waitFor(3, TimeUnit.SECONDS)
            process.inputStream.bufferedReader().readText().trim()
        } catch (t: Throwable) {
            "unknown (${t.message})"
        }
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
            // Stream closed.
        }
    }

    companion object {
        private const val MAX_STDOUT = 400_000
        private const val MAX_STDERR = 64_000
    }
}
