package dev.mmcp.shizuku.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Token generation and constant-time checking. */
object Tokens {
    /** 32 random bytes, base64url without padding: 43 characters. */
    fun generate(bytes: Int = 32): String {
        val buffer = ByteArray(bytes)
        SecureRandom().nextBytes(buffer)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer)
    }

    fun looksValid(token: String): Boolean = token.length >= 32
}

class BearerAuth(private val token: String) {

    /** Accepts `Authorization: Bearer <token>` (scheme is case insensitive). */
    fun isAuthorized(authorizationHeader: String?): Boolean {
        if (authorizationHeader.isNullOrBlank()) return false
        val trimmed = authorizationHeader.trim()
        val separator = trimmed.indexOf(' ')
        if (separator <= 0) return false
        val scheme = trimmed.substring(0, separator)
        if (!scheme.equals("bearer", ignoreCase = true)) return false
        val presented = trimmed.substring(separator + 1).trim()
        if (presented.isEmpty() || token.isEmpty()) return false
        return MessageDigest.isEqual(
            presented.toByteArray(Charsets.UTF_8),
            token.toByteArray(Charsets.UTF_8),
        )
    }
}

/**
 * Blocks an address for a while after repeated bad tokens, so a loopback port
 * cannot be brute forced at full speed.
 */
class FailureLimiter(
    private val maxFailures: Int = 10,
    private val windowMs: Long = 60_000,
    private val blockMs: Long = 120_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val failures = HashMap<String, MutableList<Long>>()
    private val blockedUntil = HashMap<String, Long>()

    @Synchronized
    fun isBlocked(key: String): Boolean {
        val until = blockedUntil[key] ?: return false
        if (clock() >= until) {
            blockedUntil.remove(key)
            failures.remove(key)
            return false
        }
        return true
    }

    @Synchronized
    fun recordFailure(key: String) {
        val now = clock()
        val list = failures.getOrPut(key) { mutableListOf() }
        list.add(now)
        val recent = list.filter { now - it <= windowMs }
        list.clear()
        list.addAll(recent)
        if (list.size >= maxFailures) {
            blockedUntil[key] = now + blockMs
        }
    }

    @Synchronized
    fun reset(key: String) {
        failures.remove(key)
        blockedUntil.remove(key)
    }

    @Synchronized
    fun retryAfterSeconds(key: String): Long {
        val until = blockedUntil[key] ?: return 0
        val remaining = until - clock()
        return if (remaining > 0) (remaining / 1000) + 1 else 0
    }
}
