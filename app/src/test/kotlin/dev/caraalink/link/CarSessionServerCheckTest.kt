package dev.caraalink.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.SocketTimeoutException

class CarSessionServerCheckTest {

    @Test
    fun `detects a listening server without connecting to it`() {
        // Bind to 127.0.0.1 explicitly: isListening also probes 127.0.0.1, and on macOS
        // binding to 0.0.0.0 does not block a subsequent bind to 127.0.0.1 (unlike Linux),
        // so the test server and the probe must share the same bind address.
        val loopback = java.net.InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loopback).use { server ->
            assertTrue(CarSession.isListening(server.localPort))

            server.soTimeout = 300
            val connected = try { server.accept().close(); true } catch (e: SocketTimeoutException) { false }
            assertFalse("the check must not use up AA's one connection slot", connected)
        }
    }

    @Test
    fun `free port is not listening`() {
        val port = ServerSocket(0).use { it.localPort }
        assertFalse(CarSession.isListening(port))
    }
}
