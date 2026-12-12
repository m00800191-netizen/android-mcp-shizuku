package dev.mmcp.shizuku.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthTest {

    private val token = Tokens.generate()
    private val auth = BearerAuth(token)

    @Test
    fun acceptsBearerToken() {
        assertTrue(auth.isAuthorized("Bearer $token"))
        assertTrue(auth.isAuthorized("bearer $token"))
    }

    @Test
    fun rejectsWrongOrMissingToken() {
        assertFalse(auth.isAuthorized(null))
        assertFalse(auth.isAuthorized(""))
        assertFalse(auth.isAuthorized("Bearer"))
        assertFalse(auth.isAuthorized("Bearer wrong-token"))
        assertFalse(auth.isAuthorized(token))
        assertFalse(auth.isAuthorized("Basic $token"))
        assertFalse(auth.isAuthorized("Bearer ${token}x"))
    }

    @Test
    fun generatesDistinctUrlSafeTokens() {
        val first = Tokens.generate()
        val second = Tokens.generate()
        assertTrue(first != second)
        assertTrue(first.length >= 40)
        assertTrue(first.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertTrue(Tokens.looksValid(first))
    }

    @Test
    fun limiterBlocksAfterRepeatedFailures() {
        var now = 1_000L
        val limiter = FailureLimiter(maxFailures = 3, windowMs = 10_000, blockMs = 5_000) { now }
        repeat(2) { limiter.recordFailure("client") }
        assertFalse(limiter.isBlocked("client"))
        limiter.recordFailure("client")
        assertTrue(limiter.isBlocked("client"))
        now += 5_001
        assertFalse(limiter.isBlocked("client"))
    }
}
