package dev.mmcp.shizuku.core

/** Deterministic ShellExecutor for JVM tests. */
class FakeShell(
    private val available: Boolean = true,
    private val result: ShellResult = ShellResult(0, "ok\n", ""),
) : ShellExecutor {
    val commands = mutableListOf<String>()

    override fun isAvailable(): Boolean = available

    override fun unavailableReason(): String = "Shizuku is not running (fake)."

    override fun exec(command: String, timeoutMs: Long, workdir: String?): ShellResult {
        commands.add(command)
        return result
    }

    override fun execWithStdin(command: String, stdin: ByteArray, timeoutMs: Long): ShellResult {
        commands.add(command)
        return result
    }

    override fun execBytes(command: String, timeoutMs: Long): ShellResultBytes {
        commands.add(command)
        return ShellResultBytes(0, byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 0x4E, 0x47), "")
    }
}
