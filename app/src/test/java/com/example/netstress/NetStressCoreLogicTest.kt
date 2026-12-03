package com.example.netstress

import com.example.netstress.core.model.ChartPoint
import com.example.netstress.core.model.DeviceHealthSnapshot
import com.example.netstress.core.model.StopReason
import com.example.netstress.core.model.TestSeriesPayload
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.core.safety.SessionSafetyStore
import com.example.netstress.core.safety.TargetValidationResult
import com.example.netstress.data.history.HistoryRepository
import com.example.netstress.data.history.TestRunDao
import com.example.netstress.data.history.TestRunEntity
import com.example.netstress.data.network.MacVendorLookup
import com.example.netstress.data.network.NetworkDiscoveryRepository
import com.example.netstress.data.tests.PingEngine
import com.example.netstress.data.tests.PingSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class NetStressCoreLogicTest {

    @Test
    fun `private IPv4 ranges allowed and public or special IPs rejected`() {
        assertTrue(NetworkGuardrailEngine.isPrivateIpv4("10.0.0.1"))
        assertTrue(NetworkGuardrailEngine.isPrivateIpv4("172.16.0.1"))
        assertTrue(NetworkGuardrailEngine.isPrivateIpv4("172.31.255.254"))
        assertTrue(NetworkGuardrailEngine.isPrivateIpv4("192.168.1.1"))

        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("172.15.0.1"))
        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("172.32.0.1"))
        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("8.8.8.8"))
        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("1.1.1.1"))
        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("127.0.0.1"))
        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("169.254.1.1"))
        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("100.64.0.1"))
        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("224.0.0.1"))
        assertFalse(NetworkGuardrailEngine.isPrivateIpv4("255.255.255.255"))
    }

    @Test
    fun `detected gateway allowed even if non-RFC1918 while arbitrary public IP rejected`() {
        val gateway = "100.64.1.1"
        assertTrue(NetworkGuardrailEngine.isTargetAllowedIp(gateway, gateway))
        assertFalse(NetworkGuardrailEngine.isTargetAllowedIp("8.8.8.8", gateway))
    }

    @Test
    fun `hostname resolution blocks public DNS results and allows private DNS results`() {
        val blocked = NetworkGuardrailEngine.resolveAndValidateTarget(
            rawInput = "example.com",
            detectedGatewayIp = "192.168.1.1",
            dnsResolver = { listOf(InetAddress.getByAddress("example.com", byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34))) }
        )
        assertTrue(blocked is TargetValidationResult.Rejected)

        val allowed = NetworkGuardrailEngine.resolveAndValidateTarget(
            rawInput = "http://nas.local:8080/test",
            detectedGatewayIp = "192.168.1.1",
            dnsResolver = { listOf(InetAddress.getByAddress("nas.local", byteArrayOf(192.toByte(), 168.toByte(), 1, 50))) }
        )
        assertTrue(allowed is TargetValidationResult.Valid)
        assertEquals("192.168.1.50", (allowed as TargetValidationResult.Valid).resolvedIp)
    }

    @Test(expected = SecurityException::class)
    fun `requirePrivateTarget throws SecurityException for unapproved or public target`() {
        NetworkGuardrailEngine.requirePrivateTarget(
            targetIp = "192.168.1.99",
            detectedGatewayIp = "192.168.1.1",
            authorizedTargets = setOf("192.168.1.10")
        )
    }

    @Test
    fun `session safety store resets acknowledgement on fresh instance and clamps caps`() {
        val session = SessionSafetyStore()
        assertFalse(session.ownershipAcknowledged.value)
        session.acknowledgeOwnership()
        assertTrue(session.ownershipAcknowledged.value)

        assertEquals(120, NetworkGuardrailEngine.clampStressDurationSeconds(999))
        assertEquals(30, NetworkGuardrailEngine.clampFloodDurationSeconds(99))
        assertEquals(500, NetworkGuardrailEngine.clampFloodRatePps(5000))
        assertEquals(10, NetworkGuardrailEngine.clampFloodRatePps(1))
    }

    @Test
    fun `hardware safety cutoff triggers on critical temperature or low memory`() {
        val hotSnap = DeviceHealthSnapshot(batteryTempC = 46.5f, thermalStatus = 3, ramFreePercent = 40f)
        assertEquals(StopReason.AUTO_SAFETY_THERMAL, NetworkGuardrailEngine.evaluateSafetyCutoff(hotSnap, 45f))

        val oomSnap = DeviceHealthSnapshot(batteryTempC = 32f, thermalStatus = 0, ramFreePercent = 4f, isLowMemory = true)
        assertEquals(StopReason.AUTO_SAFETY_MEMORY, NetworkGuardrailEngine.evaluateSafetyCutoff(oomSnap, 45f))
    }

    @Test
    fun `subnet scan host list builds valid private host range`() {
        val hosts = NetworkDiscoveryRepository.buildScanHostList("192.168.50.14", 24, "192.168.50.1")
        assertEquals(254, hosts.size)
        assertTrue(hosts.contains("192.168.50.1"))
        assertTrue(hosts.contains("192.168.50.254"))
        assertFalse(hosts.contains("192.168.50.0"))
        assertFalse(hosts.contains("192.168.50.255"))
    }

    @Test
    fun `mac vendor lookup resolves known OUIs and locally administered MACs`() {
        assertEquals("TP-Link", MacVendorLookup.lookup("50:C7:BF:11:22:33"))
        assertEquals("Ubiquiti", MacVendorLookup.lookup("24-5a-4c-aa-bb-cc"))
        assertEquals("Private / Randomized MAC", MacVendorLookup.lookup("02:11:22:33:44:55"))
    }

    @Test
    fun `ping stats compute accurate min avg max jitter and loss`() {
        val stats = PingEngine.computeStats(
            listOf(
                PingSample(1, true, 10f, "ICMP"),
                PingSample(2, true, 20f, "ICMP"),
                PingSample(3, false, 0f, "Timeout"),
                PingSample(4, true, 14f, "ICMP")
            )
        )
        assertEquals(4, stats.sent)
        assertEquals(3, stats.received)
        assertEquals(25f, stats.lossPercent, 0.01f)
        assertEquals(10f, stats.minMs ?: 0f, 0.01f)
        assertEquals(20f, stats.maxMs ?: 0f, 0.01f)
        assertEquals(14.666f, stats.avgMs ?: 0f, 0.05f)
        assertEquals(8f, stats.jitterMs ?: 0f, 0.01f)
    }

    @Test
    fun `history repository exports valid CSV and JSON`() {
        val fakeDao = object : TestRunDao {
            override fun getAllRuns(): Flow<List<TestRunEntity>> = flowOf(emptyList())
            override fun getRouterRuns(gatewayIp: String): Flow<List<TestRunEntity>> = flowOf(emptyList())
            override fun observeRunById(id: Long): Flow<TestRunEntity?> = flowOf(null)
            override suspend fun getRunById(id: Long): TestRunEntity? = null
            override suspend fun insertRun(run: TestRunEntity): Long = 1L
            override suspend fun deleteRunById(id: Long) {}
            override suspend fun clearAllRuns() {}
        }
        val repo = HistoryRepository(fakeDao)
        val seriesJson = repo.encodeSeries(
            TestSeriesPayload(points = listOf(ChartPoint(x = 1f, y = 4.2f)))
        )
        val run = TestRunEntity(
            id = 7L,
            targetIp = "192.168.1.1",
            targetName = "Router",
            isRouter = true,
            testType = "PING",
            settingsSummary = "20 pkts",
            durationConfiguredSec = 7,
            actualDurationMs = 7100L,
            stoppedReason = "COMPLETED",
            timestampMs = 1700000000000L,
            primaryMetricLabel = "Avg RTT",
            primaryMetricValue = "4.2 ms",
            minRttMs = 3.5f,
            avgRttMs = 4.2f,
            maxRttMs = 5.1f,
            jitterMs = 0.4f,
            packetLossPercent = 0f,
            throughputMbps = null,
            seriesJson = seriesJson
        )
        val csv = repo.exportToCsv(listOf(run))
        assertTrue(csv.contains("target_ip,target_name"))
        assertTrue(csv.contains("\"192.168.1.1\",\"Router\""))

        val json = repo.exportToJson(listOf(run))
        assertTrue(json.contains("\"targetIp\": \"192.168.1.1\""))
        assertTrue(json.contains("\"primaryMetricValue\": \"4.2 ms\""))
    }
}
