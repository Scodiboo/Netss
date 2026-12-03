package com.example.netstress.core.model

import kotlinx.serialization.Serializable

enum class TestType(val displayName: String, val isStressTest: Boolean, val requiresLanOnly: Boolean) {
    PING("Ping", isStressTest = false, requiresLanOnly = false),
    LOAD_LATENCY("Bufferbloat (Load Latency)", isStressTest = true, requiresLanOnly = true),
    THROUGHPUT_RAMP("Throughput Ramp", isStressTest = true, requiresLanOnly = true),
    FLOOD_PING("Flood Ping", isStressTest = true, requiresLanOnly = true),
    CONNECTION_FLOOD("Connection Flood", isStressTest = true, requiresLanOnly = true),
    ROUTER_TIMELINE("Router Capacity Check", isStressTest = false, requiresLanOnly = true),
    SELF_STRESS("Device Self-Stress", isStressTest = true, requiresLanOnly = false)
}

enum class StopReason(val label: String) {
    COMPLETED("Completed"),
    USER_STOPPED("Stopped by User"),
    AUTO_SAFETY_THERMAL("Auto-Stop: Thermal Critical"),
    AUTO_SAFETY_MEMORY("Auto-Stop: Memory Critical"),
    AUTO_SAFETY_CPU("Auto-Stop: CPU / Throttling Critical"),
    NETWORK_DISCONNECTED("Network Disconnected"),
    ERROR("Test Error")
}

enum class TransportKind(val label: String) {
    WIFI("Wi-Fi"),
    ETHERNET("Ethernet"),
    CELLULAR("Cellular"),
    OTHER("Other"),
    NONE("Disconnected")
}

data class NetworkEnvironment(
    val transport: TransportKind = TransportKind.NONE,
    val isLanConnected: Boolean = false,
    val isCellularOnly: Boolean = false,
    val localIp: String? = null,
    val prefixLength: Int = 24,
    val subnetCidr: String = "Unavailable",
    val gatewayIp: String? = null,
    val interfaceName: String = "—",
    val wifiLinkSpeedMbps: Int? = null,
    val wifiRssiDbm: Int? = null,
    val wifiFrequencyMhz: Int? = null
)

data class DiscoveredDevice(
    val ip: String,
    val hostname: String?,
    val macAddress: String?,
    val vendor: String?,
    val isGateway: Boolean,
    val isSelf: Boolean,
    val isManual: Boolean = false,
    val rttMs: Float? = null,
    val discoveryMethod: String = "ICMP/TCP"
)

data class DeviceHealthSnapshot(
    val batteryTempC: Float = 0f,
    val thermalStatus: Int = 0,
    val thermalStatusLabel: String = "Nominal",
    val totalRamMb: Long = 0L,
    val availableRamMb: Long = 0L,
    val ramUsedPercent: Float = 0f,
    val ramFreePercent: Float = 100f,
    val isLowMemory: Boolean = false,
    val cpuLoadPercent: Float = 0f,
    val cpuCores: Int = Runtime.getRuntime().availableProcessors(),
    val storageFreeMb: Long = 0L
)

@Serializable
data class ChartPoint(
    val x: Float,
    val y: Float,
    val ySecondary: Float? = null,
    val phase: String = "",
    val isLoss: Boolean = false
)

@Serializable
data class TestSeriesPayload(
    val xLabel: String = "Time (s)",
    val yLabel: String = "RTT (ms)",
    val ySecondaryLabel: String? = null,
    val primarySeriesName: String = "Latency",
    val secondarySeriesName: String? = null,
    val points: List<ChartPoint> = emptyList(),
    val baselineMean: Float? = null,
    val notes: String = ""
)

data class LiveTestState(
    val isRunning: Boolean = false,
    val testType: TestType? = null,
    val targetIp: String = "",
    val targetName: String = "",
    val elapsedSeconds: Int = 0,
    val remainingSeconds: Int = 0,
    val totalDurationSeconds: Int = 30,
    val statusMessage: String = "",
    val primaryMetric: String = "—",
    val secondaryMetric: String = "—",
    val tertiaryMetric: String = "—",
    val packetLossPercent: Float = 0f,
    val minRttMs: Float? = null,
    val avgRttMs: Float? = null,
    val maxRttMs: Float? = null,
    val jitterMs: Float? = null,
    val throughputMbps: Float? = null,
    val bufferbloatGrade: String? = null,
    val transportDetail: String = "",
    val chartPayload: TestSeriesPayload = TestSeriesPayload(),
    val healthSnapshot: DeviceHealthSnapshot = DeviceHealthSnapshot(),
    val stopReason: StopReason? = null
)
