package dev.caraalink.wireless

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dev.caraalink.diagnostics.DiagnosticLogger

/**
 * Discovers the car on the local network (phone hotspot or shared WiFi) via
 * mDNS, without Wi-Fi Direct. Complements [WirelessLink] for head units like
 * the Suzuki XL7 that connect to the phone's hotspot instead of negotiating
 * Wi-Fi Direct.
 *
 * Looks for the same _EasyConn._tcp service that [WirelessLink.findCarByMdns]
 * already uses on the Wi-Fi Direct interface — the difference is that here we
 * let the OS pick the right interface (the active local network), so it works
 * on both a phone hotspot and a shared router.
 */
class HotspotLink(
    private val context: Context,
    private val logger: DiagnosticLogger,
    private val listener: Listener,
) {
    interface Listener {
        /** The car's IPv4 address and the port the mDNS service is on; send CarHello to that port. */
        fun onCarReachable(host: String, port: Int)
        /** mDNS start failed; the caller should give up or show an error. */
        fun onDiscoveryFailed()
    }

    private val nsd = context.getSystemService(NsdManager::class.java)
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    @Volatile private var closed = false
    @Volatile private var reported = false

    /** Starts mDNS discovery for [CarHello.SERVICE_TYPE]. Reports the first matching car via [Listener.onCarReachable]. */
    fun start() {
        if (closed) return
        reported = false
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) =
                logger.log("HotspotLink: mDNS started for $type")
            override fun onDiscoveryStopped(type: String) =
                logger.log("HotspotLink: mDNS stopped for $type")
            override fun onStartDiscoveryFailed(type: String, code: Int) {
                logger.log("HotspotLink: mDNS start failed code=$code")
                if (!closed) listener.onDiscoveryFailed()
            }
            override fun onStopDiscoveryFailed(type: String, code: Int) =
                logger.log("HotspotLink: mDNS stop failed code=$code")
            override fun onServiceLost(s: NsdServiceInfo) =
                logger.log("HotspotLink: service lost '${s.serviceName}'")
            override fun onServiceFound(s: NsdServiceInfo) {
                logger.log("HotspotLink: service found '${s.serviceName}' — resolving")
                @Suppress("DEPRECATION")
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, code: Int) =
                        logger.log("HotspotLink: resolve failed code=$code")
                    override fun onServiceResolved(s: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = s.host?.hostAddress ?: return
                        logger.log("HotspotLink: resolved '${s.serviceName}' at $host:${s.port}")
                        if (!reported && !closed) {
                            reported = true
                            listener.onCarReachable(host, s.port)
                        }
                    }
                })
            }
        }
        nsd.discoverServices("_EasyConn._tcp.", NsdManager.PROTOCOL_DNS_SD, l)
        discoveryListener = l
    }

    /** Stops discovery. Safe to call multiple times. */
    fun close() {
        if (closed) return
        closed = true
        discoveryListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discoveryListener = null
        logger.log("HotspotLink: closed")
    }
}
