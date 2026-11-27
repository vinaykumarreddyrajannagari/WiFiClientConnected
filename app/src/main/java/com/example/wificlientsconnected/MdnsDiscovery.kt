package com.example.wificlientsconnected

import android.content.Context
import android.net.nsd.NsdManager
import android.os.Build
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import kotlin.coroutines.resume

/**
 * Browses common mDNS (Bonjour) service types and reports a friendly name per IPv4 address,
 * e.g. "Living Room TV" for a Chromecast or "Brother HL-L2350" for a printer.
 */
class MdnsDiscovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager

    // NsdManager (pre-API 34) allows only one resolve at a time.
    private val resolveLock = Mutex()

    /** Browses for [durationMs]; calls [onName] with (ip, name, serviceType) as services resolve. */
    suspend fun discover(durationMs: Long, onName: (ip: String, name: String, type: String) -> Unit) {
        val listeners = SERVICE_TYPES.map { type ->
            object : NsdManager.DiscoveryListener {
                override fun onServiceFound(info: NsdServiceInfo) {
                    // Resolution suspends, so run it from a lightweight thread-safe queue.
                    pending.trySend(info to type)
                }
                override fun onServiceLost(info: NsdServiceInfo) {}
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }.also { l ->
                runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l) }
            }
        }

        withTimeoutOrNull(durationMs) {
            for ((info, type) in pending) {
                resolve(info)?.let { resolved ->
                    val ip = ipv4Of(resolved) ?: return@let
                    onName(ip.hostAddress!!, resolved.serviceName, type)
                }
            }
        }

        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        pending.close()
    }

    private val pending = kotlinx.coroutines.channels.Channel<Pair<NsdServiceInfo, String>>(
        kotlinx.coroutines.channels.Channel.UNLIMITED
    )

    // `host` is deprecated from API 34 in favor of `hostAddresses`, which can list several addresses.
    @Suppress("DEPRECATION")
    private fun ipv4Of(info: NsdServiceInfo): Inet4Address? =
        if (Build.VERSION.SDK_INT >= 34) info.hostAddresses.filterIsInstance<Inet4Address>().firstOrNull()
        else info.host as? Inet4Address

    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? = resolveLock.withLock {
        repeat(3) { attempt ->
            val result = withTimeoutOrNull(3000) {
                suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                        override fun onServiceResolved(si: NsdServiceInfo) {
                            if (cont.isActive) cont.resume(si)
                        }
                    })
                }
            }
            if (result != null) return@withLock result
            delay(200L * (attempt + 1))
        }
        null
    }

    companion object {
        val SERVICE_TYPES = listOf(
            "_googlecast._tcp", "_airplay._tcp", "_raop._tcp", "_companion-link._tcp",
            "_device-info._tcp", "_homekit._tcp", "_hap._tcp", "_spotify-connect._tcp",
            "_ipp._tcp", "_printer._tcp", "_smb._tcp", "_workstation._tcp",
            "_http._tcp", "_ssh._tcp", "_androidtvremote2._tcp",
        )
    }
}
