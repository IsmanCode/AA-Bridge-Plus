package dev.caraalink.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocketTransportTest {
    @Test
    fun acceptsWifiDirectInterface() {
        assertTrue(SocketTransport.acceptsInterface("p2p-wlan0-0"))
        assertTrue(SocketTransport.acceptsInterface("p2p0"))
    }

    @Test
    fun acceptsHotspotInterface() {
        assertTrue(SocketTransport.acceptsInterface("ap0"))
        assertTrue(SocketTransport.acceptsInterface("ap1"))
    }

    @Test
    fun acceptsWifiInterface() {
        assertTrue(SocketTransport.acceptsInterface("wlan0"))
        assertTrue(SocketTransport.acceptsInterface("wlan1"))
    }

    @Test
    fun rejectsOtherInterfaces() {
        assertFalse(SocketTransport.acceptsInterface("lo"))
        assertFalse(SocketTransport.acceptsInterface("eth0"))
        assertFalse(SocketTransport.acceptsInterface("rmnet0"))
        assertFalse(SocketTransport.acceptsInterface(null))
    }
}
