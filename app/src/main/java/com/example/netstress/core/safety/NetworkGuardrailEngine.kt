package com.example.netstress.core.safety

import com.example.netstress.core.model.DeviceHealthSnapshot
import com.example.netstress.core.model.StopReason
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI

sealed interface TargetValidationResult {
    data class Valid(
        val originalInput: String,
        val resolvedIp: String,
        val isGateway: Boolean
    ) : TargetValidationResult

    data class Rejected(
        val reason: String
    ) : TargetValidationResult
}

/**
 * Enforces strict private-network-only targeting, duration caps, rate limits,
 * and hardware safety cutoffs in code (independent of UI state).
 */
object NetworkGuardrailEngine {

    const val MIN_STRESS_DURATION_SEC = 5
    const val DEFAULT_STRESS_DURATION_SEC = 30
    const val MAX_STRESS_DURATION_SEC = 120

    const val MIN_FLOOD_DURATION_SEC = 3
    const val DEFAULT_FLOOD_DURATION_SEC = 10
    const val MAX_FLOOD_DURATION_SEC = 30

    const val MIN_FLOOD_PPS = 10
    const val MAX_FLOOD_PPS = 500

    const val MIN_CONN_SOCKETS = 10
    const val MAX_CONN_SOCKETS = 500

    const val HARD_MAX_TEMP_C = 48.0f
    const val DEFAULT_MAX_TEMP_C = 45.0f

    private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun parseIpv4Octets(ip: String): IntArray? {
        val match = IPV4_REGEX.matchEntire(ip.trim()) ?: return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = match.groupValues[i + 1]
            if (part.length > 1 && part.startsWith("0")) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }

    /**
     * Strictly checks RFC 1918 private IPv4 ranges ONLY:
     * - 10.0.0.0/8
     * - 172.16.0.0/12
     * - 192.168.0.0/16
     * Rejects loopback (127.0.0.0/8), link-local (169.254.0.0/16),
     * multicast (224.0.0.0/4), broadcast, CGNAT (100.64.0.0/10), and all public IPs.
     */
    fun isPrivateIpv4(ip: String): Boolean {
        val o = parseIpv4Octets(ip) ?: return false
        return when {
            o[0] == 10 -> true
            o[0] == 172 && o[1] in 16..31 -> true
            o[0] == 192 && o[1] == 168 -> true
            else -> false
        }
    }

    fun isTargetAllowedIp(ip: String, detectedGatewayIp: String?): Boolean {
        val trimmed = ip.trim()
        if (trimmed.isEmpty()) return false
        if (!detectedGatewayIp.isNullOrBlank() && trimmed == detectedGatewayIp.trim()) {
            return true
        }
        return isPrivateIpv4(trimmed)
    }

    fun extractHostFromInput(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.contains("://")) {
            runCatching { URI(trimmed).host }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            val withoutPath = trimmed.substringBefore('/')
            // Handle IPv6 bracket notation [::1]:8080 or host:port
            if (withoutPath.startsWith("[")) {
                withoutPath.substringAfter("[").substringBefore("]").takeIf { it.isNotBlank() }
            } else if (withoutPath.count { it == ':' } == 1) {
                withoutPath.substringBefore(':').takeIf { it.isNotBlank() }
            } else {
                withoutPath.takeIf { it.isNotBlank() }
            }
        }
    }

    fun resolveAndValidateTarget(
        rawInput: String,
        detectedGatewayIp: String?,
        dnsResolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }
    ): TargetValidationResult {
        val host = extractHostFromInput(rawInput)
            ?: return TargetValidationResult.Rejected("Enter a private IPv4 address or local hostname.")

        // Reject wildcard, broadcast, or suspicious control inputs immediately
        if (host == "0.0.0.0" || host == "255.255.255.255" || host.equals("localhost", ignoreCase = true)) {
            return TargetValidationResult.Rejected("Target '$host' is not a testable LAN device.")
        }

        // Direct IPv4 literal check
        if (parseIpv4Octets(host) != null) {
            return if (isTargetAllowedIp(host, detectedGatewayIp)) {
                TargetValidationResult.Valid(
                    originalInput = rawInput.trim(),
                    resolvedIp = host,
                    isGateway = !detectedGatewayIp.isNullOrBlank() && host == detectedGatewayIp.trim()
                )
            } else {
                TargetValidationResult.Rejected(
                    "Blocked non-private IP ($host). Only 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, or your detected gateway are permitted."
                )
            }
        }

        // Direct IPv6 literal check (only allowed if it matches the detected gateway IPv6)
        if (host.contains(':')) {
            return if (!detectedGatewayIp.isNullOrBlank() && host.equals(detectedGatewayIp.trim(), ignoreCase = true)) {
                TargetValidationResult.Valid(
                    originalInput = rawInput.trim(),
                    resolvedIp = host,
                    isGateway = true
                )
            } else {
                TargetValidationResult.Rejected(
                    "Blocked IPv6 address ($host). Only private IPv4 ranges or the detected default gateway are allowed."
                )
            }
        }

        // Hostname resolution check: ALL resolved records must be private or detected gateway
        val resolved = runCatching { dnsResolver(host) }.getOrElse {
            return TargetValidationResult.Rejected("Could not resolve '$host' on the local network.")
        }
        if (resolved.isEmpty()) {
            return TargetValidationResult.Rejected("Hostname '$host' returned no addresses.")
        }

        val ipv4Matches = mutableListOf<String>()
        for (addr in resolved) {
            val ipText = addr.hostAddress ?: continue
            if (addr is Inet4Address) {
                if (!isTargetAllowedIp(ipText, detectedGatewayIp)) {
                    return TargetValidationResult.Rejected(
                        "Blocked: '$host' resolved to public/non-private IP $ipText."
                    )
                }
                ipv4Matches += ipText
            } else {
                if (detectedGatewayIp.isNullOrBlank() || !ipText.equals(detectedGatewayIp.trim(), ignoreCase = true)) {
                    return TargetValidationResult.Rejected(
                        "Blocked: '$host' resolved to unverified IPv6 address $ipText."
                    )
                }
            }
        }

        val chosenIp = ipv4Matches.firstOrNull() ?: resolved.first().hostAddress
            ?: return TargetValidationResult.Rejected("No valid private address resolved for '$host'.")

        return TargetValidationResult.Valid(
            originalInput = rawInput.trim(),
            resolvedIp = chosenIp,
            isGateway = !detectedGatewayIp.isNullOrBlank() && chosenIp == detectedGatewayIp.trim()
        )
    }

    fun requirePrivateTarget(
        targetIp: String,
        detectedGatewayIp: String?,
        authorizedTargets: Set<String>
    ): String {
        val cleanIp = targetIp.trim()
        if (!isTargetAllowedIp(cleanIp, detectedGatewayIp)) {
            throw SecurityException("Safety block: $cleanIp is outside private LAN ranges and is not the detected gateway.")
        }
        val inAuthorizedList = authorizedTargets.contains(cleanIp) ||
            (!detectedGatewayIp.isNullOrBlank() && cleanIp == detectedGatewayIp.trim())
        if (!inAuthorizedList) {
            throw SecurityException("Safety block: $cleanIp was not selected from scanned devices or validated manual private targets.")
        }
        return cleanIp
    }

    fun clampStressDurationSeconds(requested: Int): Int =
        requested.coerceIn(MIN_STRESS_DURATION_SEC, MAX_STRESS_DURATION_SEC)

    fun clampFloodDurationSeconds(requested: Int): Int =
        requested.coerceIn(MIN_FLOOD_DURATION_SEC, MAX_FLOOD_DURATION_SEC)

    fun clampFloodRatePps(requested: Int): Int =
        requested.coerceIn(MIN_FLOOD_PPS, MAX_FLOOD_PPS)

    fun clampConnectionSockets(requested: Int): Int =
        requested.coerceIn(MIN_CONN_SOCKETS, MAX_CONN_SOCKETS)

    fun evaluateSafetyCutoff(
        snapshot: DeviceHealthSnapshot,
        maxTempThresholdC: Float
    ): StopReason? {
        val effectiveMaxTemp = maxTempThresholdC.coerceIn(38f, HARD_MAX_TEMP_C)
        if (snapshot.batteryTempC >= effectiveMaxTemp || snapshot.thermalStatus >= 4) {
            return StopReason.AUTO_SAFETY_THERMAL
        }
        if (snapshot.isLowMemory || snapshot.ramFreePercent < 6f) {
            return StopReason.AUTO_SAFETY_MEMORY
        }
        if ((snapshot.thermalStatus >= 3 && snapshot.cpuLoadPercent >= 92f) || snapshot.cpuLoadPercent >= 98f) {
            return StopReason.AUTO_SAFETY_CPU
        }
        return null
    }
}
