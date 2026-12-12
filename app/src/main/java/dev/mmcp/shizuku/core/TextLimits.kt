package dev.mmcp.shizuku.core

data class TruncatedText(val text: String, val truncated: Boolean, val originalBytes: Int)

/** Keeps tool output inside what an MCP client can reasonably hold. */
object TextLimits {
    const val DEFAULT_MAX_BYTES = 200_000

    fun truncate(value: String, maxBytes: Int = DEFAULT_MAX_BYTES): TruncatedText {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return TruncatedText(value, false, bytes.size)
        val cut = String(bytes, 0, maxBytes, Charsets.UTF_8)
        // A multi-byte character may have been split; drop the replacement char.
        val clean = cut.trimEnd('\uFFFD')
        return TruncatedText(clean + "\n… [truncated, " + bytes.size + " bytes total]", true, bytes.size)
    }
}
