package dev.mmcp.shizuku.core

/**
 * Runs shell commands. The Android implementation executes them through Shizuku
 * (adb shell / root uid); unit tests use a fake.
 */
interface ShellExecutor {
    /** True when commands can actually be run right now. */
    fun isAvailable(): Boolean

    /** Human readable reason why [isAvailable] is false. */
    fun unavailableReason(): String

    fun exec(command: String, timeoutMs: Long, workdir: String? = null): ShellResult

    /** Same as [exec] but writes [stdin] to the process before reading output. */
    fun execWithStdin(command: String, stdin: ByteArray, timeoutMs: Long): ShellResult

    /** Raw stdout bytes, for binary payloads such as `screencap -p`. */
    fun execBytes(command: String, timeoutMs: Long): ShellResultBytes
}

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
)

data class ShellResultBytes(
    val exitCode: Int,
    val stdout: ByteArray,
    val stderr: String,
    val timedOut: Boolean = false,
)
