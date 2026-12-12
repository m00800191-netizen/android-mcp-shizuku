package dev.mmcp.shizuku.core

/**
 * Rejects requests whose Host header is neither loopback nor one of this
 * device's own addresses. This is the DNS-rebinding guard recommended for
 * local MCP servers: a page on the internet cannot make the browser talk to
 * the phone by pointing a public name at 127.0.0.1.
 */
class HostPolicy(private val deviceAddresses: () -> Set<String>) {

    fun isAllowed(hostHeader: String?): Boolean {
        val host = normalize(hostHeader) ?: return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") return true
        return deviceAddresses().contains(host)
    }

    /** Strips the port and IPv6 brackets from a Host header value. */
    fun normalize(hostHeader: String?): String? {
        if (hostHeader.isNullOrBlank()) return null
        var value = hostHeader.trim().lowercase()
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end < 0) return null
            return value.substring(1, end)
        }
        val colon = value.lastIndexOf(':')
        if (colon > 0 && value.indexOf(':') == colon) {
            value = value.substring(0, colon)
        }
        return value.ifEmpty { null }
    }
}
