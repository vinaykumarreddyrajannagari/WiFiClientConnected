package com.example.wificlientsconnected

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

data class Device(
    val ip: String,
    val hostname: String?,
    val mac: String?,
    val vendor: String? = null,
    val isThisDevice: Boolean = false,
    val isGateway: Boolean = false,
)

/**
 * Discovers hosts on the current Wi-Fi subnet.
 *
 * Android 10+ blocks reading the ARP table (/proc/net/arp) and NetworkInterface MAC
 * addresses for normal apps, so discovery is done by probing every address in the /24
 * subnet (ICMP via isReachable plus a few common TCP ports) and resolving hostnames
 * via reverse DNS and mDNS (Bonjour) service browsing. MAC addresses are filled in only when the OS still exposes the ARP table.
 */
class NetworkScanner(private val context: Context) {
    private companion object {
        const val MDNS_DURATION_MS = 8_000L
    }

    fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /** Emits the full, sorted device list each time a new device is found. */
    fun scan(): Flow<List<Device>> = channelFlow {
        val local = localIpv4() ?: return@channelFlow
        val gateway = gatewayIp()
        val prefix = local.hostAddress!!.substringBeforeLast('.')
        val found = mutableMapOf<String, Device>()
        val mdnsNames = mutableMapOf<String, String>()
        val limiter = Semaphore(64)
        val vendors = MacVendor(context)

        // Merge probe results with mDNS names; mDNS also surfaces hosts that ignored our probes.
        fun publish() = synchronized(found) {
            val merged = found.toMutableMap()
            for ((ip, name) in mdnsNames) {
                if (!ip.startsWith("$prefix.")) continue
                val d = merged[ip] ?: Device(ip, null, null, isThisDevice = ip == local.hostAddress, isGateway = ip == gateway)
                merged[ip] = if (d.isThisDevice) d else d.copy(hostname = name)
            }
            trySend(sorted(merged.values))
        }

        coroutineScope {
            val mdns = launch(Dispatchers.IO) {
                MdnsDiscovery(context).discover(MDNS_DURATION_MS) { ip, name, _ ->
                    synchronized(found) { mdnsNames.putIfAbsent(ip, name) }
                    publish()
                }
            }
            (1..254).map { host ->
                async(Dispatchers.IO) {
                    val ip = "$prefix.$host"
                    val isSelf = ip == local.hostAddress
                    if (isSelf || limiter.withPermit { isAlive(ip) }) {
                        val name = if (isSelf) android.os.Build.MODEL else reverseDns(ip)
                        synchronized(found) {
                            found[ip] = Device(ip, name, null, isThisDevice = isSelf, isGateway = ip == gateway)
                        }
                        publish()
                    }
                }
            }.awaitAll()
            mdns.join()
        }

        // Final pass: attach MACs from the ARP table if the OS allows reading it.
        val arp = readArpTable()
        if (arp.isNotEmpty()) {
            synchronized(found) { found.replaceAll { ip, d ->
                    val mac = arp[ip] ?: d.mac
                    d.copy(mac = mac, vendor = mac?.let { vendors.lookup(it) })
                } }
            publish()
        }
    }

    private fun sorted(devices: Collection<Device>): List<Device> =
        devices.sortedBy { d -> d.ip.substringAfterLast('.').toInt() }

    private fun isAlive(ip: String): Boolean {
        val addr = InetAddress.getByName(ip)
        if (runCatching { addr.isReachable(400) }.getOrDefault(false)) return true
        // Many phones/IoT devices drop ICMP; a refused connection still proves the host is up.
        for (port in intArrayOf(80, 443, 53, 22, 8080, 62078, 5353)) {
            try {
                Socket().use { it.connect(InetSocketAddress(addr, port), 200) }
                return true
            } catch (e: java.net.ConnectException) {
                // "Connection refused" => host replied with RST => alive.
                if (e.message?.contains("refused", ignoreCase = true) == true) return true
            } catch (_: Exception) {
            }
        }
        return false
    }

    private fun reverseDns(ip: String): String? = runCatching {
        val name = InetAddress.getByName(ip).canonicalHostName
        if (name == ip) null else name
    }.getOrNull()

    private fun localIpv4(): Inet4Address? =
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && (it.name.startsWith("wlan") || it.name.startsWith("ap")) }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }

    @Suppress("DEPRECATION")
    private fun gatewayIp(): String? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway?.hostAddress
    }

    private suspend fun readArpTable(): Map<String, String> = withContext(Dispatchers.IO) {
        runCatching {
            File("/proc/net/arp").readLines().drop(1).mapNotNull { line ->
                val cols = line.trim().split(Regex("\\s+"))
                if (cols.size >= 4 && cols[3] != "00:00:00:00:00:00") cols[0] to cols[3] else null
            }.toMap()
        }.getOrDefault(emptyMap())
    }
}
