package dev.mmcp.shizuku.android

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface

/** Addresses this phone currently holds, used by the Host header guard. */
object Net {
    fun localAddresses(): Set<String> {
        val result = HashSet<String>()
        try {
            for (networkInterface in NetworkInterface.getNetworkInterfaces()) {
                if (!networkInterface.isUp) continue
                for (address in networkInterface.inetAddresses) {
                    when (address) {
                        is Inet4Address -> address.hostAddress?.let { result.add(it) }
                        is Inet6Address -> {
                            val host = address.hostAddress ?: continue
                            val withoutScope = host.substringBefore('%')
                            result.add(withoutScope)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            // Best effort only.
        }
        return result
    }
}
