package dev.mmcp.shizuku.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostPolicyTest {

    private val policy = HostPolicy { setOf("192.168.1.20", "fe80::1") }

    @Test
    fun allowsLoopbackNames() {
        assertTrue(policy.isAllowed("127.0.0.1:8765"))
        assertTrue(policy.isAllowed("localhost:8765"))
        assertTrue(policy.isAllowed("localhost"))
        assertTrue(policy.isAllowed("[::1]:8765"))
    }

    @Test
    fun allowsDeviceAddresses() {
        assertTrue(policy.isAllowed("192.168.1.20:8765"))
        assertTrue(policy.isAllowed("[fe80::1]:8765"))
    }

    @Test
    fun rejectsForeignHosts() {
        assertFalse(policy.isAllowed("evil.example:8765"))
        assertFalse(policy.isAllowed("192.168.1.99:8765"))
        assertFalse(policy.isAllowed(null))
        assertFalse(policy.isAllowed(""))
    }

    @Test
    fun normalizesHostHeader() {
        assertEquals("127.0.0.1", policy.normalize("127.0.0.1:8765"))
        assertEquals("::1", policy.normalize("[::1]:8765"))
        assertEquals("localhost", policy.normalize("LocalHost"))
    }
}
