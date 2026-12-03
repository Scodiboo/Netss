package com.example.netstress.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.netstress.core.model.DiscoveredDevice
import com.example.netstress.core.model.NetworkEnvironment
import com.example.netstress.core.model.TransportKind
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.core.safety.SessionSafetyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

class NetworkDiscoveryRepository(
    private val context: Context,
    private val sessionSafetyStore: SessionSafetyStore
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    fun readNetworkEnvironment(): NetworkEnvironment {
        val cm = connectivityManager ?: return NetworkEnvironment()
        val activeNetwork = cm.activeNetwork ?: return NetworkEnvironment()
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return NetworkEnvironment()
        val linkProps = cm.getLinkProperties(activeNetwork)

        val hasWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val hasEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val hasCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

        val transport = when {
            hasWifi -> TransportKind.WIFI
            hasEthernet -> TransportKind.ETHERNET
            hasCellular -> TransportKind.CELLULAR
            else -> TransportKind.OTHER
        }

        val isLan = hasWifi || hasEthernet
        val isCellularOnly = hasCellular && !isLan

        val ipv4Link = linkProps?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        val localIp = ipv4Link?.address?.hostAddress
        val prefix = ipv4Link?.prefixLength ?: 24
        val gatewayIp = resolveGatewayIp(linkProps)

        val cidr = if (localIp != null) computeNetworkCidr(localIp, prefix) else "Unavailable"

        val wifiInfo = extractWifiInfo(caps)
        val linkSpeed = wifiInfo?.linkSpeed?.takeIf { it > 0 }
            ?: (caps.linkDownstreamBandwidthKbps.takeIf { it > 0 }?.div(1000))
        val rssi = wifiInfo?.rssi?.takeIf { it in -120..-1 }
        val freq = wifiInfo?.frequency?.takeIf { it > 0 }

        val env = NetworkEnvironment(
            transport = transport,
            isLanConnected = isLan,
            isCellularOnly = isCellularOnly,
            localIp = localIp,
            prefixLength = prefix,
            subnetCidr = cidr,
            gatewayIp = gatewayIp,
            interfaceName = linkProps?.interfaceName ?: "—",
            wifiLinkSpeedMbps = linkSpeed,
            wifiRssiDbm = rssi,
            wifiFrequencyMhz = freq
        )
        if (!gatewayIp.isNullOrBlank()) {
            sessionSafetyStore.registerScannedTargets(listOfNotNull(localIp), gatewayIp)
        }
        return env
    }

    @Suppress("DEPRECATION")
    private fun extractWifiInfo(caps: NetworkCapabilities): WifiInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = caps.transportInfo as? WifiInfo
            if (info != null) return info
        }
        return runCatching { wifiManager?.connectionInfo }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun resolveGatewayIp(linkProps: LinkProperties?): String? {
        val routeGateway = linkProps?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address && !it.gateway!!.isAnyLocalAddress }
            ?.gateway?.hostAddress
            ?: linkProps?.routes
                ?.firstOrNull { it.gateway is Inet4Address && !it.gateway!!.isAnyLocalAddress }
                ?.gateway?.hostAddress
        if (!routeGateway.isNullOrBlank()) return routeGateway

        // Fallback to WifiManager DHCP info
        val dhcp = runCatching { wifiManager?.dhcpInfo }.getOrNull() ?: return null
        val gwInt = dhcp.gateway
        if (gwInt == 0) return null
        val ip = "${gwInt and 0xff}.${(gwInt ushr 8) and 0xff}.${(gwInt ushr 16) and 0xff}.${(gwInt ushr 24) and 0xff}"
        return ip.takeIf { it != "0.0.0.0" }
    }

    suspend fun scanLanDevices(
        onProgress: (scanned: Int, total: Int) -> Unit = { _, _ -> }
    ): Pair<NetworkEnvironment, List<DiscoveredDevice>> = withContext(Dispatchers.IO) {
        val env = readNetworkEnvironment()
        val localIp = env.localIp
        val gatewayIp = env.gatewayIp

        if (localIp == null || !NetworkGuardrailEngine.isTargetAllowedIp(localIp, gatewayIp)) {
            return@withContext env to emptyList()
        }

        // Pre-sweep neighbor table
        val initialArp = readNeighborTable()

        val candidateIps = buildScanHostList(localIp, env.prefixLength, gatewayIp)
        val total = candidateIps.size
        val semaphore = Semaphore(48)
        var completed = 0

        val reachableResults = coroutineScope {
            candidateIps.map { ip ->
                async {
                    semaphore.withPermit {
                        val result = probeHost(ip, isSelf = (ip == localIp), isGateway = (ip == gatewayIp))
                        synchronized(this@NetworkDiscoveryRepository) {
                            completed++
                            onProgress(completed, total)
                        }
                        result
                    }
                }
            }.awaitAll()
        }.filterNotNull()

        // Re-read ARP/neighbor cache AFTER sweep because probing populates kernel ARP entries
        val postArp = initialArp + readNeighborTable()

        // Include any valid private ARP entries we learned even if ICMP/TCP timed out
        val mergedByIp = linkedMapOf<String, DiscoveredDevice>()
        for (dev in reachableResults) {
            val mac = postArp[dev.ip] ?: dev.macAddress
            val vendor = MacVendorLookup.lookup(mac) ?: dev.vendor
            mergedByIp[dev.ip] = dev.copy(macAddress = mac, vendor = vendor)
        }
        for ((ip, mac) in postArp) {
            if (!mergedByIp.containsKey(ip) && NetworkGuardrailEngine.isTargetAllowedIp(ip, gatewayIp)) {
                val hostname = lookupHostname(ip)
                mergedByIp[ip] = DiscoveredDevice(
                    ip = ip,
                    hostname = hostname,
                    macAddress = mac,
                    vendor = MacVendorLookup.lookup(mac),
                    isGateway = (ip == gatewayIp),
                    isSelf = (ip == localIp),
                    rttMs = null,
                    discoveryMethod = "ARP/Neighbor"
                )
            }
        }

        // Ensure gateway is always represented if detected
        if (!gatewayIp.isNullOrBlank() && !mergedByIp.containsKey(gatewayIp)) {
            val mac = postArp[gatewayIp]
            mergedByIp[gatewayIp] = DiscoveredDevice(
                ip = gatewayIp,
                hostname = lookupHostname(gatewayIp),
                macAddress = mac,
                vendor = MacVendorLookup.lookup(mac),
                isGateway = true,
                isSelf = false,
                rttMs = null,
                discoveryMethod = "Default Gateway"
            )
        }

        val sorted = mergedByIp.values.sortedWith(
            compareByDescending<DiscoveredDevice> { it.isGateway }
                .thenByDescending { it.isSelf }
                .thenBy { ipToSortableLong(it.ip) }
        )

        sessionSafetyStore.registerScannedTargets(sorted.map { it.ip }, gatewayIp)
        env to sorted
    }

    private suspend fun probeHost(
        ip: String,
        isSelf: Boolean,
        isGateway: Boolean
    ): DiscoveredDevice? {
        if (isSelf) {
            return DiscoveredDevice(
                ip = ip,
                hostname = Build.MODEL,
                macAddress = null,
                vendor = Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
                isGateway = false,
                isSelf = true,
                rttMs = 0.1f,
                discoveryMethod = "Local Interface"
            )
        }

        val startNs = System.nanoTime()
        val icmpAlive = runCatching { InetAddress.getByName(ip).isReachable(280) }.getOrDefault(false)
        if (icmpAlive) {
            val rtt = ((System.nanoTime() - startNs) / 1_000_000.0).toFloat()
            return DiscoveredDevice(
                ip = ip,
                hostname = lookupHostname(ip),
                macAddress = null,
                vendor = null,
                isGateway = isGateway,
                isSelf = false,
                rttMs = rtt,
                discoveryMethod = "ICMP/Reachable"
            )
        }

        // Fast TCP probe to common LAN ports: Connect OR ConnectionRefused (RST) proves host is alive
        val tcpPorts = intArrayOf(80, 443, 22, 5201, 445)
        for (port in tcpPorts) {
            val tcpStartNs = System.nanoTime()
            val alive = tcpSynProbe(ip, port, timeoutMs = 150)
            if (alive) {
                val rtt = ((System.nanoTime() - tcpStartNs) / 1_000_000.0).toFloat()
                return DiscoveredDevice(
                    ip = ip,
                    hostname = lookupHostname(ip),
                    macAddress = null,
                    vendor = null,
                    isGateway = isGateway,
                    isSelf = false,
                    rttMs = rtt,
                    discoveryMethod = "TCP:$port"
                )
            }
        }
        return null
    }

    private fun tcpSynProbe(ip: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: ConnectException) {
            // Host actively sent TCP RST -> host is definitely alive on the LAN
            true
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun lookupHostname(ip: String): String? = withTimeoutOrNull(250L) {
        runCatching {
            val addr = InetAddress.getByName(ip)
            val host = addr.canonicalHostName
            host.takeIf { it.isNotBlank() && it != ip }
        }.getOrNull()
    }

    private fun readNeighborTable(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        // 1. Try /proc/net/arp (works on Android <= 9 and some devices)
        runCatching {
            val arpFile = File("/proc/net/arp")
            if (arpFile.canRead()) {
                arpFile.readLines().drop(1).forEach { line ->
                    val cols = line.trim().split(Regex("\\s+"))
                    if (cols.size >= 4) {
                        val ip = cols[0]
                        val mac = cols[3]
                        if (mac != "00:00:00:00:00:00" && mac.contains(':')) {
                            map[ip] = mac.uppercase()
                        }
                    }
                }
            }
        }
        // 2. Try `ip neigh show` (works on many Android 10-15 builds where /proc/net/arp is restricted)
        runCatching {
            val process = ProcessBuilder("ip", "neigh", "show").redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()
            val regex = Regex("""^(\d+\.\d+\.\d+\.\d+)\s+.*lladdr\s+([0-9a-fA-F:]{17})""")
            output.lineSequence().forEach { line ->
                regex.find(line.trim())?.let { match ->
                    val ip = match.groupValues[1]
                    val mac = match.groupValues[2].uppercase()
                    if (mac != "00:00:00:00:00:00") {
                        map[ip] = mac
                    }
                }
            }
        }
        return map
    }

    companion object {
        fun computeNetworkCidr(ip: String, prefixLength: Int): String {
            val o = NetworkGuardrailEngine.parseIpv4Octets(ip) ?: return "$ip/$prefixLength"
            val clamped = prefixLength.coerceIn(8, 30)
            val ipInt = (o[0] shl 24) or (o[1] shl 16) or (o[2] shl 8) or o[3]
            val mask = if (clamped == 0) 0 else (-1 shl (32 - clamped))
            val net = ipInt and mask
            return "${(net ushr 24) and 0xFF}.${(net ushr 16) and 0xFF}.${(net ushr 8) and 0xFF}.${net and 0xFF}/$clamped"
        }

        fun buildScanHostList(localIp: String, prefixLength: Int, gatewayIp: String?): List<String> {
            val o = NetworkGuardrailEngine.parseIpv4Octets(localIp) ?: return emptyList()
            // Cap sweep window to /24 (254 hosts) around the phone's subnet for responsiveness
            val effectivePrefix = prefixLength.coerceIn(24, 30)
            val ipInt = (o[0] shl 24) or (o[1] shl 16) or (o[2] shl 8) or o[3]
            val mask = -1 shl (32 - effectivePrefix)
            val network = ipInt and mask
            val broadcast = network or mask.inv()
            val hosts = mutableListOf<String>()
            for (addr in (network + 1) until broadcast) {
                val ipStr = "${(addr ushr 24) and 0xFF}.${(addr ushr 16) and 0xFF}.${(addr ushr 8) and 0xFF}.${addr and 0xFF}"
                if (NetworkGuardrailEngine.isTargetAllowedIp(ipStr, gatewayIp)) {
                    hosts += ipStr
                }
            }
            if (!gatewayIp.isNullOrBlank() && !hosts.contains(gatewayIp)) {
                hosts.add(0, gatewayIp)
            }
            return hosts
        }

        private fun ipToSortableLong(ip: String): Long {
            val o = NetworkGuardrailEngine.parseIpv4Octets(ip) ?: return Long.MAX_VALUE
            return ((o[0].toLong() shl 24) or (o[1].toLong() shl 16) or (o[2].toLong() shl 8) or o[3].toLong())
        }
    }
}
