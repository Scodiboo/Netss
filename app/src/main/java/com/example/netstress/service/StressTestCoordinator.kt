package com.example.netstress.service

import android.content.Context
import com.example.netstress.core.model.ChartPoint
import com.example.netstress.core.model.LiveTestState
import com.example.netstress.core.model.StopReason
import com.example.netstress.core.model.TestSeriesPayload
import com.example.netstress.core.model.TestType
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.core.safety.SessionSafetyStore
import com.example.netstress.data.history.HistoryRepository
import com.example.netstress.data.history.TestRunEntity
import com.example.netstress.data.network.NetworkDiscoveryRepository
import com.example.netstress.data.preferences.NetStressSettings
import com.example.netstress.data.preferences.SettingsRepository
import com.example.netstress.data.tests.Iperf3Client
import com.example.netstress.data.tests.PingEngine
import com.example.netstress.data.tests.PingSample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

class StressTestCoordinator(
    private val context: Context,
    private val networkDiscovery: NetworkDiscoveryRepository,
    private val healthMonitor: com.example.netstress.data.telemetry.DeviceHealthMonitor,
    private val historyRepository: HistoryRepository,
    private val sessionSafetyStore: SessionSafetyStore,
    private val settingsRepository: SettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null
    private val userStopRequested = AtomicBoolean(false)
    private var safetyStopReason: StopReason? = null

    private val _liveState = MutableStateFlow(LiveTestState())
    val liveState: StateFlow<LiveTestState> = _liveState.asStateFlow()

    fun stopActiveTest() {
        userStopRequested.set(true)
        activeJob?.cancel()
    }

    fun clearLastResult() {
        if (!_liveState.value.isRunning) {
            _liveState.value = LiveTestState()
        }
    }

    private fun validateExecutionPreconditions(
        testType: TestType,
        targetIp: String?,
        settings: NetStressSettings
    ): String? {
        if (_liveState.value.isRunning) {
            return "Another test is already running. Stop it first."
        }
        val env = networkDiscovery.readNetworkEnvironment()
        if (testType.requiresLanOnly && settings.wifiOnlyForFlood && env.isCellularOnly) {
            return "Blocked on cellular data. Connect to Wi-Fi or Ethernet to run LAN stress tests."
        }
        if (testType.isStressTest && !sessionSafetyStore.ownershipAcknowledged.value) {
            return "Ownership confirmation is required before running stress tests in this session."
        }
        if (targetIp != null) {
            try {
                NetworkGuardrailEngine.requirePrivateTarget(
                    targetIp = targetIp,
                    detectedGatewayIp = env.gatewayIp,
                    authorizedTargets = sessionSafetyStore.authorizedTargets.value
                )
            } catch (se: SecurityException) {
                return se.message ?: "Blocked non-private or unauthorized target."
            }
        }
        return null
    }

    fun startPingTest(targetIp: String, targetName: String, isRouter: Boolean, count: Int, intervalMs: Long = 350L) {
        scope.launch {
            val settings = settingsRepository.settingsFlow.first()
            val error = validateExecutionPreconditions(TestType.PING, targetIp, settings)
            if (error != null) {
                emitErrorState(TestType.PING, targetIp, targetName, error)
                return@launch
            }
            val safeCount = count.coerceIn(5, 100)
            val estSec = ((safeCount * intervalMs) / 1000L).toInt().coerceAtLeast(3)
            launchManagedTest(
                testType = TestType.PING,
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                durationSec = estSec,
                settingsSummary = "$safeCount packets • ${intervalMs}ms interval",
                useForegroundService = estSec >= 4
            ) { startMs ->
                val samples = mutableListOf<PingSample>()
                val points = mutableListOf<ChartPoint>()
                for (seq in 1..safeCount) {
                    if (!isActive) break
                    val sample = PingEngine.probeSingle(targetIp, timeoutMs = 1000, seq = seq)
                    samples += sample
                    val stats = PingEngine.computeStats(samples)
                    points += ChartPoint(
                        x = seq.toFloat(),
                        y = if (sample.success) sample.rttMs else 0f,
                        isLoss = !sample.success
                    )
                    _liveState.update {
                        it.copy(
                            elapsedSeconds = ((System.currentTimeMillis() - startMs) / 1000L).toInt(),
                            remainingSeconds = (((safeCount - seq) * intervalMs) / 1000L).toInt(),
                            primaryMetric = stats.avgMs?.let { a -> fmtMs(a) } ?: "Loss",
                            secondaryMetric = "Jitter ${stats.jitterMs?.let { j -> fmtMs(j) } ?: "—"}",
                            tertiaryMetric = "Loss ${fmtPct(stats.lossPercent)}",
                            minRttMs = stats.minMs,
                            avgRttMs = stats.avgMs,
                            maxRttMs = stats.maxMs,
                            jitterMs = stats.jitterMs,
                            packetLossPercent = stats.lossPercent,
                            transportDetail = sample.transportUsed,
                            statusMessage = "Sent $seq / $safeCount (${sample.transportUsed})",
                            chartPayload = TestSeriesPayload(
                                xLabel = "Packet #",
                                yLabel = "RTT (ms)",
                                primarySeriesName = "Ping RTT",
                                points = points.toList()
                            )
                        )
                    }
                    if (seq < safeCount) delay(intervalMs)
                }
                val finalStats = PingEngine.computeStats(samples)
                TestOutcome(
                    primaryLabel = "Avg RTT",
                    primaryValue = finalStats.avgMs?.let { fmtMs(it) } ?: "100% Loss",
                    minRtt = finalStats.minMs,
                    avgRtt = finalStats.avgMs,
                    maxRtt = finalStats.maxMs,
                    jitter = finalStats.jitterMs,
                    lossPct = finalStats.lossPercent
                )
            }
        }
    }

    fun startLoadLatencyTest(
        targetIp: String,
        targetName: String,
        isRouter: Boolean,
        durationSec: Int,
        iperfPort: Int,
        httpEndpoint: String,
        useHttpEndpoint: Boolean
    ) {
        scope.launch {
            val settings = settingsRepository.settingsFlow.first()
            val error = validateExecutionPreconditions(TestType.LOAD_LATENCY, targetIp, settings)
            if (error != null) {
                emitErrorState(TestType.LOAD_LATENCY, targetIp, targetName, error)
                return@launch
            }
            val safeDuration = NetworkGuardrailEngine.clampStressDurationSeconds(durationSec)
            val idleSec = (safeDuration / 4).coerceIn(4, 8)
            val loadedSec = (safeDuration - idleSec).coerceAtLeast(6)
            val env = networkDiscovery.readNetworkEnvironment()

            launchManagedTest(
                testType = TestType.LOAD_LATENCY,
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                durationSec = idleSec + loadedSec,
                settingsSummary = if (useHttpEndpoint) "HTTP load • ${idleSec}s idle + ${loadedSec}s load"
                else "iperf3:$iperfPort • ${idleSec}s idle + ${loadedSec}s load",
                useForegroundService = true
            ) { startMs ->
                val points = mutableListOf<ChartPoint>()
                val idleSamples = mutableListOf<PingSample>()
                val loadedSamples = mutableListOf<PingSample>()
                var loadNote = ""

                // Phase 1: Idle baseline ping
                val idleEnd = System.currentTimeMillis() + idleSec * 1000L
                var seq = 0
                while (isActive && System.currentTimeMillis() < idleEnd) {
                    seq++
                    val s = PingEngine.probeSingle(targetIp, timeoutMs = 800, seq = seq)
                    idleSamples += s
                    val t = ((System.currentTimeMillis() - startMs) / 1000f)
                    points += ChartPoint(x = t, y = if (s.success) s.rttMs else 0f, phase = "IDLE", isLoss = !s.success)
                    val idleStats = PingEngine.computeStats(idleSamples)
                    _liveState.update {
                        it.copy(
                            statusMessage = "Phase 1/2: Measuring idle baseline…",
                            primaryMetric = "Idle ${idleStats.avgMs?.let { fmtMs(it) } ?: "—"}",
                            secondaryMetric = "Loaded —",
                            chartPayload = TestSeriesPayload(
                                xLabel = "Time (s)",
                                yLabel = "RTT (ms)",
                                primarySeriesName = "Idle vs Loaded RTT",
                                points = points.toList(),
                                baselineMean = idleStats.avgMs
                            )
                        )
                    }
                    delay(200L)
                }

                val idleBaselineAvg = PingEngine.computeStats(idleSamples).avgMs ?: 0f

                // Phase 2: Loaded ping + concurrent background load
                val loadMbps = MutableStateFlow(0f)
                coroutineScope {
                    val loadJob = async {
                        val res = if (useHttpEndpoint && httpEndpoint.isNotBlank()) {
                            Iperf3Client.runHttpEndpointLoad(
                                endpointUrl = httpEndpoint,
                                streams = 4,
                                durationSec = loadedSec,
                                detectedGatewayIp = env.gatewayIp,
                                authorizedTargets = sessionSafetyStore.authorizedTargets.value
                            ) { _, mbps -> loadMbps.value = mbps }
                        } else {
                            Iperf3Client.runTcpThroughput(
                                targetIp = targetIp,
                                port = iperfPort,
                                streams = 4,
                                durationSec = loadedSec,
                                detectedGatewayIp = env.gatewayIp,
                                authorizedTargets = sessionSafetyStore.authorizedTargets.value
                            ) { _, mbps -> loadMbps.value = mbps }
                        }
                        if (!res.success && res.errorMessage != null) {
                            loadNote = res.errorMessage
                        }
                        res
                    }

                    val loadEnd = System.currentTimeMillis() + loadedSec * 1000L
                    while (isActive && System.currentTimeMillis() < loadEnd) {
                        seq++
                        val s = PingEngine.probeSingle(targetIp, timeoutMs = 1000, seq = seq)
                        loadedSamples += s
                        val t = ((System.currentTimeMillis() - startMs) / 1000f)
                        points += ChartPoint(
                            x = t,
                            y = if (s.success) s.rttMs else 0f,
                            ySecondary = loadMbps.value,
                            phase = "LOADED",
                            isLoss = !s.success
                        )
                        val loadedStats = PingEngine.computeStats(loadedSamples)
                        val delta = ((loadedStats.avgMs ?: idleBaselineAvg) - idleBaselineAvg).coerceAtLeast(0f)
                        val grade = gradeBufferbloat(delta)
                        _liveState.update {
                            it.copy(
                                statusMessage = if (loadNote.isNotBlank()) loadNote else "Phase 2/2: Pinging under load (${String.format(Locale.US, "%.1f", loadMbps.value)} Mbps)…",
                                primaryMetric = "Loaded +${fmtMs(delta)} ($grade)",
                                secondaryMetric = "Idle ${fmtMs(idleBaselineAvg)} → ${loadedStats.avgMs?.let { fmtMs(it) } ?: "—"}",
                                tertiaryMetric = "Load ${String.format(Locale.US, "%.1f Mbps", loadMbps.value)}",
                                bufferbloatGrade = grade,
                                avgRttMs = loadedStats.avgMs,
                                minRttMs = idleBaselineAvg,
                                maxRttMs = loadedStats.maxMs,
                                jitterMs = loadedStats.jitterMs,
                                packetLossPercent = loadedStats.lossPercent,
                                throughputMbps = loadMbps.value,
                                chartPayload = TestSeriesPayload(
                                    xLabel = "Time (s)",
                                    yLabel = "RTT (ms)",
                                    ySecondaryLabel = "Load (Mbps)",
                                    primarySeriesName = "Latency (ms)",
                                    secondarySeriesName = "Traffic (Mbps)",
                                    points = points.toList(),
                                    baselineMean = idleBaselineAvg,
                                    notes = loadNote
                                )
                            )
                        }
                        delay(200L)
                    }
                    loadJob.await()
                }

                val loadedStats = PingEngine.computeStats(loadedSamples)
                val delta = ((loadedStats.avgMs ?: idleBaselineAvg) - idleBaselineAvg).coerceAtLeast(0f)
                val grade = gradeBufferbloat(delta)
                TestOutcome(
                    primaryLabel = "Bufferbloat Grade",
                    primaryValue = "$grade (+${fmtMs(delta)})",
                    minRtt = idleBaselineAvg,
                    avgRtt = loadedStats.avgMs,
                    maxRtt = loadedStats.maxMs,
                    jitter = loadedStats.jitterMs,
                    lossPct = loadedStats.lossPercent,
                    throughputMbps = loadMbps.value
                )
            }
        }
    }

    fun startThroughputRampTest(
        targetIp: String,
        targetName: String,
        isRouter: Boolean,
        totalDurationSec: Int,
        iperfPort: Int,
        httpEndpoint: String,
        useHttpEndpoint: Boolean
    ) {
        scope.launch {
            val settings = settingsRepository.settingsFlow.first()
            val error = validateExecutionPreconditions(TestType.THROUGHPUT_RAMP, targetIp, settings)
            if (error != null) {
                emitErrorState(TestType.THROUGHPUT_RAMP, targetIp, targetName, error)
                return@launch
            }
            val safeTotal = NetworkGuardrailEngine.clampStressDurationSeconds(totalDurationSec)
            val streamSteps = listOf(1, 2, 4, 8, 16)
            val stepSec = (safeTotal / streamSteps.size).coerceIn(2, 24)
            val effectiveTotal = stepSec * streamSteps.size
            val env = networkDiscovery.readNetworkEnvironment()

            launchManagedTest(
                testType = TestType.THROUGHPUT_RAMP,
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                durationSec = effectiveTotal,
                settingsSummary = "Streams 1→16 • ${stepSec}s/step • ${if (useHttpEndpoint) "HTTP" else "iperf3:$iperfPort"}",
                useForegroundService = true
            ) {
                val points = mutableListOf<ChartPoint>()
                var peakMbps = 0f
                var lastNote = ""

                for (streams in streamSteps) {
                    if (!isActive) break
                    _liveState.update {
                        it.copy(statusMessage = "Testing $streams parallel stream(s) for ${stepSec}s…")
                    }
                    val res = if (useHttpEndpoint && httpEndpoint.isNotBlank()) {
                        Iperf3Client.runHttpEndpointLoad(
                            endpointUrl = httpEndpoint,
                            streams = streams,
                            durationSec = stepSec,
                            detectedGatewayIp = env.gatewayIp,
                            authorizedTargets = sessionSafetyStore.authorizedTargets.value
                        ) { _, liveMbps ->
                            _liveState.update {
                                it.copy(
                                    primaryMetric = "${String.format(Locale.US, "%.1f", liveMbps)} Mbps",
                                    secondaryMetric = "$streams active streams"
                                )
                            }
                        }
                    } else {
                        Iperf3Client.runTcpThroughput(
                            targetIp = targetIp,
                            port = iperfPort,
                            streams = streams,
                            durationSec = stepSec,
                            detectedGatewayIp = env.gatewayIp,
                            authorizedTargets = sessionSafetyStore.authorizedTargets.value
                        ) { _, liveMbps ->
                            _liveState.update {
                                it.copy(
                                    primaryMetric = "${String.format(Locale.US, "%.1f", liveMbps)} Mbps",
                                    secondaryMetric = "$streams active streams"
                                )
                            }
                        }
                    }

                    if (!res.success && res.errorMessage != null) {
                        lastNote = res.errorMessage
                    }
                    if (res.avgMbps > peakMbps) peakMbps = res.avgMbps
                    points += ChartPoint(x = streams.toFloat(), y = res.avgMbps)

                    _liveState.update {
                        it.copy(
                            primaryMetric = "Peak ${String.format(Locale.US, "%.1f", peakMbps)} Mbps",
                            secondaryMetric = "$streams streams: ${String.format(Locale.US, "%.1f", res.avgMbps)} Mbps",
                            throughputMbps = peakMbps,
                            statusMessage = if (lastNote.isNotBlank()) lastNote else "Completed $streams-stream step",
                            chartPayload = TestSeriesPayload(
                                xLabel = "Parallel Streams",
                                yLabel = "Throughput (Mbps)",
                                primarySeriesName = "Aggregate Mbps",
                                points = points.toList(),
                                notes = lastNote
                            )
                        )
                    }
                    if (!res.success) break
                }

                TestOutcome(
                    primaryLabel = "Peak Throughput",
                    primaryValue = "${String.format(Locale.US, "%.1f", peakMbps)} Mbps",
                    throughputMbps = peakMbps
                )
            }
        }
    }

    fun startFloodPingTest(
        targetIp: String,
        targetName: String,
        isRouter: Boolean,
        targetPps: Int,
        durationSec: Int
    ) {
        scope.launch {
            val settings = settingsRepository.settingsFlow.first()
            val error = validateExecutionPreconditions(TestType.FLOOD_PING, targetIp, settings)
            if (error != null) {
                emitErrorState(TestType.FLOOD_PING, targetIp, targetName, error)
                return@launch
            }
            val safePps = NetworkGuardrailEngine.clampFloodRatePps(targetPps)
            val safeDuration = NetworkGuardrailEngine.clampFloodDurationSeconds(durationSec)

            launchManagedTest(
                testType = TestType.FLOOD_PING,
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                durationSec = safeDuration,
                settingsSummary = "$safePps pps cap • ${safeDuration}s cap",
                useForegroundService = true
            ) { startMs ->
                val points = mutableListOf<ChartPoint>()
                val allRtts = mutableListOf<Float>()
                var totalSent = 0
                var totalReceived = 0

                val dgram = PingEngine.IcmpDgramSession(targetIp)
                val transportLabel = if (dgram.isAvailable) "ICMP DGRAM Socket" else "Concurrent Probe Pool"

                try {
                    val endMs = startMs + safeDuration * 1000L
                    var bucketStartMs = startMs
                    var bucketSent = 0
                    var bucketRecv = 0
                    val bucketRtts = mutableListOf<Float>()

                    if (dgram.isAvailable) {
                        val pending = mutableMapOf<Int, Long>()
                        var seq = 0
                        val intervalNs = (1_000_000_000L / safePps).coerceAtLeast(1_500_000L)
                        var nextSendNs = System.nanoTime()

                        while (isActive && System.currentTimeMillis() < endMs) {
                            val nowNs = System.nanoTime()
                            if (nowNs >= nextSendNs) {
                                seq = (seq + 1) and 0xFFFF
                                val sentNs = dgram.sendEcho(seq)
                                if (sentNs > 0L) {
                                    pending[seq] = sentNs
                                    totalSent++
                                    bucketSent++
                                }
                                nextSendNs = nowNs + intervalNs
                            }

                            val replies = dgram.pollReplies(pending, waitMs = 4)
                            for ((_, rtt) in replies) {
                                totalReceived++
                                bucketRecv++
                                bucketRtts += rtt
                                allRtts += rtt
                            }

                            // Prune aged-out packets (>1000ms)
                            val cutoffNs = System.nanoTime() - 1_000_000_000L
                            pending.entries.removeAll { it.value < cutoffNs }

                            val nowMs = System.currentTimeMillis()
                            if (nowMs - bucketStartMs >= 500L) {
                                val elapsedSec = (nowMs - startMs) / 1000f
                                val avgBucketRtt = if (bucketRtts.isEmpty()) 0f else bucketRtts.average().toFloat()
                                val bucketLoss = if (bucketSent == 0) 0f else ((bucketSent - bucketRecv).coerceAtLeast(0) * 100f / bucketSent)
                                points += ChartPoint(x = elapsedSec, y = avgBucketRtt, ySecondary = bucketLoss)
                                val totalLoss = if (totalSent == 0) 0f else ((totalSent - totalReceived).coerceAtLeast(0) * 100f / totalSent)
                                _liveState.update {
                                    it.copy(
                                        primaryMetric = "${totalSent} pkts • ${fmtPct(totalLoss)} loss",
                                        secondaryMetric = "Avg ${allRtts.takeIf { l -> l.isNotEmpty() }?.let { l -> fmtMs(l.average().toFloat()) } ?: "—"}",
                                        tertiaryMetric = "Rate ~${(bucketSent * 2)} pps",
                                        transportDetail = transportLabel,
                                        packetLossPercent = totalLoss,
                                        avgRttMs = allRtts.takeIf { l -> l.isNotEmpty() }?.average()?.toFloat(),
                                        minRttMs = allRtts.minOrNull(),
                                        maxRttMs = allRtts.maxOrNull(),
                                        statusMessage = "Flooding @ $safePps pps cap ($transportLabel)",
                                        chartPayload = TestSeriesPayload(
                                            xLabel = "Time (s)",
                                            yLabel = "RTT (ms)",
                                            ySecondaryLabel = "Loss (%)",
                                            primarySeriesName = "Avg RTT (ms)",
                                            secondarySeriesName = "Packet Loss (%)",
                                            points = points.toList()
                                        )
                                    )
                                }
                                bucketStartMs = nowMs
                                bucketSent = 0
                                bucketRecv = 0
                                bucketRtts.clear()
                            }
                        }
                    } else {
                        // Fallback coroutine pool for kernels that disallow SOCK_DGRAM + IPPROTO_ICMP
                        val workerCount = (safePps / 15).coerceIn(2, 16)
                        val perWorkerDelay = ((1000L * workerCount) / safePps).coerceAtLeast(20L)
                        while (isActive && System.currentTimeMillis() < endMs) {
                            val stepStart = System.currentTimeMillis()
                            val stepSamples = coroutineScope {
                                (0 until workerCount).map { idx ->
                                    async(Dispatchers.IO) {
                                        PingEngine.probeSingle(targetIp, timeoutMs = 450, seq = totalSent + idx + 1)
                                    }
                                }.awaitAll()
                            }
                            stepSamples.forEach { s ->
                                totalSent++
                                bucketSent++
                                if (s.success) {
                                    totalReceived++
                                    bucketRecv++
                                    bucketRtts += s.rttMs
                                    allRtts += s.rttMs
                                }
                            }
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - bucketStartMs >= 500L) {
                                val elapsedSec = (nowMs - startMs) / 1000f
                                val avgBucketRtt = if (bucketRtts.isEmpty()) 0f else bucketRtts.average().toFloat()
                                val bucketLoss = if (bucketSent == 0) 0f else ((bucketSent - bucketRecv).coerceAtLeast(0) * 100f / bucketSent)
                                points += ChartPoint(x = elapsedSec, y = avgBucketRtt, ySecondary = bucketLoss)
                                val totalLoss = if (totalSent == 0) 0f else ((totalSent - totalReceived).coerceAtLeast(0) * 100f / totalSent)
                                _liveState.update {
                                    it.copy(
                                        primaryMetric = "$totalSent pkts • ${fmtPct(totalLoss)} loss",
                                        secondaryMetric = "Avg ${allRtts.takeIf { l -> l.isNotEmpty() }?.let { l -> fmtMs(l.average().toFloat()) } ?: "—"}",
                                        tertiaryMetric = transportLabel,
                                        transportDetail = transportLabel,
                                        packetLossPercent = totalLoss,
                                        avgRttMs = allRtts.takeIf { l -> l.isNotEmpty() }?.average()?.toFloat(),
                                        minRttMs = allRtts.minOrNull(),
                                        maxRttMs = allRtts.maxOrNull(),
                                        statusMessage = "Flooding ($transportLabel)",
                                        chartPayload = TestSeriesPayload(
                                            xLabel = "Time (s)",
                                            yLabel = "RTT (ms)",
                                            ySecondaryLabel = "Loss (%)",
                                            primarySeriesName = "Avg RTT (ms)",
                                            secondarySeriesName = "Packet Loss (%)",
                                            points = points.toList()
                                        )
                                    )
                                }
                                bucketStartMs = nowMs
                                bucketSent = 0
                                bucketRecv = 0
                                bucketRtts.clear()
                            }
                            val spent = System.currentTimeMillis() - stepStart
                            if (spent < perWorkerDelay) delay(perWorkerDelay - spent)
                        }
                    }
                } finally {
                    dgram.close()
                }

                val finalLoss = if (totalSent == 0) 0f else ((totalSent - totalReceived).coerceAtLeast(0) * 100f / totalSent)
                val finalAvg = allRtts.takeIf { it.isNotEmpty() }?.average()?.toFloat()
                TestOutcome(
                    primaryLabel = "Flood Loss / Avg",
                    primaryValue = "${fmtPct(finalLoss)} • ${finalAvg?.let { fmtMs(it) } ?: "—"}",
                    minRtt = allRtts.minOrNull(),
                    avgRtt = finalAvg,
                    maxRtt = allRtts.maxOrNull(),
                    lossPct = finalLoss
                )
            }
        }
    }

    fun startConnectionFloodTest(
        targetIp: String,
        targetName: String,
        isRouter: Boolean,
        port: Int,
        maxSockets: Int,
        durationSec: Int
    ) {
        scope.launch {
            val settings = settingsRepository.settingsFlow.first()
            val error = validateExecutionPreconditions(TestType.CONNECTION_FLOOD, targetIp, settings)
            if (error != null) {
                emitErrorState(TestType.CONNECTION_FLOOD, targetIp, targetName, error)
                return@launch
            }
            val safeMax = NetworkGuardrailEngine.clampConnectionSockets(maxSockets)
            val safeDuration = NetworkGuardrailEngine.clampFloodDurationSeconds(durationSec)
            val safePort = port.coerceIn(1, 65535)

            launchManagedTest(
                testType = TestType.CONNECTION_FLOOD,
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                durationSec = safeDuration,
                settingsSummary = "Port $safePort • Ramp up to $safeMax sockets • ${safeDuration}s",
                useForegroundService = true
            ) { startMs ->
                val openSockets = java.util.Collections.synchronizedList(mutableListOf<Socket>())
                val points = mutableListOf<ChartPoint>()
                val allConnectLatencies = mutableListOf<Float>()
                var attempted = 0
                var succeeded = 0
                var refusedOrDropped = 0

                try {
                    val stages = listOf(10, 25, 50, 100, 200, 350, 500)
                        .filter { it <= safeMax }
                        .ifEmpty { listOf(safeMax) }
                    val stepMs = ((safeDuration * 1000L) / stages.size).coerceAtLeast(800L)

                    for (targetCount in stages) {
                        if (!isActive || System.currentTimeMillis() >= startMs + safeDuration * 1000L) break
                        val toOpen = (targetCount - openSockets.size).coerceAtLeast(0)
                        val stageLatencies = mutableListOf<Float>()
                        var stageFailures = 0

                        coroutineScope {
                            val chunks = (0 until toOpen).chunked(20)
                            for (batch in chunks) {
                                if (!isActive) break
                                val results = batch.map {
                                    async(Dispatchers.IO) {
                                        val s = Socket()
                                        val t0 = System.nanoTime()
                                        try {
                                            s.connect(InetSocketAddress(targetIp, safePort), 1200)
                                            val dt = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
                                            openSockets.add(s)
                                            Triple(true, false, dt)
                                        } catch (_: ConnectException) {
                                            runCatching { s.close() }
                                            val dt = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
                                            Triple(false, true, dt)
                                        } catch (_: Exception) {
                                            runCatching { s.close() }
                                            Triple(false, false, 0f)
                                        }
                                    }
                                }.awaitAll()

                                for ((ok, rst, dt) in results) {
                                    attempted++
                                    if (ok) {
                                        succeeded++
                                        stageLatencies += dt
                                        allConnectLatencies += dt
                                    } else {
                                        refusedOrDropped++
                                        stageFailures++
                                        if (rst) stageLatencies += dt
                                    }
                                }
                            }
                        }

                        val avgStageMs = if (stageLatencies.isEmpty()) 0f else stageLatencies.average().toFloat()
                        val failPct = if (toOpen == 0) 0f else (stageFailures * 100f / toOpen)
                        points += ChartPoint(
                            x = targetCount.toFloat(),
                            y = avgStageMs,
                            ySecondary = failPct
                        )
                        val totalFailPct = if (attempted == 0) 0f else (refusedOrDropped * 100f / attempted)
                        _liveState.update {
                            it.copy(
                                primaryMetric = "${openSockets.size} open • ${fmtPct(totalFailPct)} fail",
                                secondaryMetric = "SYN-ACK ${allConnectLatencies.takeIf { l -> l.isNotEmpty() }?.let { l -> fmtMs(l.average().toFloat()) } ?: "—"}",
                                tertiaryMetric = "Port $safePort",
                                avgRttMs = allConnectLatencies.takeIf { l -> l.isNotEmpty() }?.average()?.toFloat(),
                                packetLossPercent = totalFailPct,
                                statusMessage = "Held ${openSockets.size}/$safeMax TCP connections on :$safePort",
                                chartPayload = TestSeriesPayload(
                                    xLabel = "Target Concurrent Sockets",
                                    yLabel = "Connect Time (ms)",
                                    ySecondaryLabel = "Failure (%)",
                                    primarySeriesName = "Connect Latency (ms)",
                                    secondarySeriesName = "Drop/Refused (%)",
                                    points = points.toList()
                                )
                            )
                        }
                        delay((stepMs - 200L).coerceAtLeast(300L))
                    }
                } finally {
                    openSockets.forEach { runCatching { it.close() } }
                    openSockets.clear()
                }

                val totalFailPct = if (attempted == 0) 0f else (refusedOrDropped * 100f / attempted)
                val avgConn = allConnectLatencies.takeIf { it.isNotEmpty() }?.average()?.toFloat()
                TestOutcome(
                    primaryLabel = "Max Open / Fail %",
                    primaryValue = "$succeeded ok • ${fmtPct(totalFailPct)} drop",
                    minRtt = allConnectLatencies.minOrNull(),
                    avgRtt = avgConn,
                    maxRtt = allConnectLatencies.maxOrNull(),
                    lossPct = totalFailPct
                )
            }
        }
    }

    fun startSelfStressTest(
        cpuEnabled: Boolean,
        ramEnabled: Boolean,
        storageEnabled: Boolean,
        cpuThreads: Int,
        durationSec: Int
    ) {
        scope.launch {
            val settings = settingsRepository.settingsFlow.first()
            val error = validateExecutionPreconditions(TestType.SELF_STRESS, null, settings)
            if (error != null) {
                emitErrorState(TestType.SELF_STRESS, "127.0.0.1", android.os.Build.MODEL, error)
                return@launch
            }
            if (!cpuEnabled && !ramEnabled && !storageEnabled) {
                emitErrorState(TestType.SELF_STRESS, "local", android.os.Build.MODEL, "Select at least one stress subsystem (CPU, RAM, or Storage).")
                return@launch
            }
            val safeDuration = NetworkGuardrailEngine.clampStressDurationSeconds(durationSec)
            val safeThreads = cpuThreads.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))

            launchManagedTest(
                testType = TestType.SELF_STRESS,
                targetIp = "local-device",
                targetName = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
                isRouter = false,
                durationSec = safeDuration,
                settingsSummary = listOfNotNull(
                    if (cpuEnabled) "CPU(${safeThreads}T)" else null,
                    if (ramEnabled) "RAM" else null,
                    if (storageEnabled) "Storage" else null
                ).joinToString(" + ") + " • ${safeDuration}s",
                useForegroundService = true
            ) { startMs ->
                val endMs = startMs + safeDuration * 1000L
                val opsCounter = AtomicLong(0L)
                val diskBytesCounter = AtomicLong(0L)
                val allocatedBlocks = java.util.Collections.synchronizedList(mutableListOf<ByteArray>())
                val tempFile = File(context.cacheDir, "netstress_io_bench.tmp")
                val points = mutableListOf<ChartPoint>()

                try {
                    coroutineScope {
                        val jobs = mutableListOf<Job>()

                        if (cpuEnabled) {
                            repeat(safeThreads) {
                                jobs += launch(Dispatchers.Default) {
                                    val md = MessageDigest.getInstance("SHA-256")
                                    val block = ByteArray(1024) { (it and 0xFF).toByte() }
                                    var acc = 1.0001
                                    while (isActive && System.currentTimeMillis() < endMs) {
                                        md.update(block)
                                        md.digest()
                                        acc = sqrt(acc * 1.00001 + 3.14159)
                                        if (acc > 1e9) acc = 1.0001
                                        opsCounter.incrementAndGet()
                                    }
                                }
                            }
                        }

                        if (ramEnabled) {
                            jobs += launch(Dispatchers.Default) {
                                val maxJvmFree = (Runtime.getRuntime().maxMemory() - Runtime.getRuntime().totalMemory() + Runtime.getRuntime().freeMemory())
                                val targetBytes = (maxJvmFree * 0.42).toLong().coerceAtLeast(8L * 1024 * 1024)
                                val chunkSize = 2 * 1024 * 1024
                                var allocated = 0L
                                while (isActive && System.currentTimeMillis() < endMs && allocated < targetBytes) {
                                    val snap = healthMonitor.sample()
                                    if (snap.isLowMemory || snap.ramFreePercent < 12f) break
                                    val arr = ByteArray(chunkSize)
                                    for (i in arr.indices step 4096) arr[i] = 0x5A
                                    allocatedBlocks.add(arr)
                                    allocated += chunkSize
                                    delay(150L)
                                }
                                while (isActive && System.currentTimeMillis() < endMs) {
                                    // Touch pages so memory stays active
                                    allocatedBlocks.forEach { block ->
                                        if (block.isNotEmpty()) block[0] = (block[0] + 1).toByte()
                                    }
                                    delay(350L)
                                }
                            }
                        }

                        if (storageEnabled) {
                            jobs += launch(Dispatchers.IO) {
                                val buf = ByteArray(1024 * 1024) { 0x3C }
                                while (isActive && System.currentTimeMillis() < endMs) {
                                    runCatching {
                                        FileOutputStream(tempFile).use { fos ->
                                            repeat(4) {
                                                if (!isActive || System.currentTimeMillis() >= endMs) return@repeat
                                                fos.write(buf)
                                                diskBytesCounter.addAndGet(buf.size.toLong())
                                            }
                                            fos.fd.sync()
                                        }
                                        tempFile.inputStream().use { ins ->
                                            while (isActive && System.currentTimeMillis() < endMs) {
                                                val r = ins.read(buf)
                                                if (r <= 0) break
                                                diskBytesCounter.addAndGet(r.toLong())
                                            }
                                        }
                                    }
                                    delay(80L)
                                }
                            }
                        }

                        while (isActive && System.currentTimeMillis() < endMs) {
                            delay(500L)
                            val snap = healthMonitor.sample()
                            val elapsedSec = (System.currentTimeMillis() - startMs) / 1000f
                            val diskMbSec = (diskBytesCounter.get() / (1024f * 1024f)) / elapsedSec.coerceAtLeast(0.5f)
                            val opsPerSec = opsCounter.get() / elapsedSec.coerceAtLeast(0.5f)
                            points += ChartPoint(x = elapsedSec, y = snap.batteryTempC, ySecondary = snap.cpuLoadPercent)
                            _liveState.update {
                                it.copy(
                                    primaryMetric = String.format(Locale.US, "%.1f°C • %s", snap.batteryTempC, snap.thermalStatusLabel),
                                    secondaryMetric = if (cpuEnabled) "${opsPerSec.toInt()} hash/s" else "RAM ${snap.ramUsedPercent.toInt()}%",
                                    tertiaryMetric = if (storageEnabled) String.format(Locale.US, "I/O %.1f MB/s", diskMbSec) else "Free ${snap.availableRamMb} MB",
                                    statusMessage = "Self-stress active • Thermal ${snap.thermalStatusLabel}",
                                    chartPayload = TestSeriesPayload(
                                        xLabel = "Time (s)",
                                        yLabel = "Temp (°C)",
                                        ySecondaryLabel = "CPU (%)",
                                        primarySeriesName = "Battery Temp (°C)",
                                        secondarySeriesName = "CPU Load (%)",
                                        points = points.toList()
                                    )
                                )
                            }
                        }
                        jobs.forEach { it.cancel() }
                    }
                } finally {
                    allocatedBlocks.clear()
                    runCatching { if (tempFile.exists()) tempFile.delete() }
                }

                val endSnap = healthMonitor.sample()
                val elapsed = ((System.currentTimeMillis() - startMs) / 1000f).coerceAtLeast(0.5f)
                val diskMbSec = (diskBytesCounter.get() / (1024f * 1024f)) / elapsed
                TestOutcome(
                    primaryLabel = "Peak Temp / Thermal",
                    primaryValue = String.format(Locale.US, "%.1f°C (%s)", endSnap.batteryTempC, endSnap.thermalStatusLabel),
                    throughputMbps = if (storageEnabled) diskMbSec else null
                )
            }
        }
    }

    private data class TestOutcome(
        val primaryLabel: String,
        val primaryValue: String,
        val minRtt: Float? = null,
        val avgRtt: Float? = null,
        val maxRtt: Float? = null,
        val jitter: Float? = null,
        val lossPct: Float? = null,
        val throughputMbps: Float? = null
    )

    private fun launchManagedTest(
        testType: TestType,
        targetIp: String,
        targetName: String,
        isRouter: Boolean,
        durationSec: Int,
        settingsSummary: String,
        useForegroundService: Boolean,
        block: suspend CoroutineScope.(startMs: Long) -> TestOutcome
    ) {
        userStopRequested.set(false)
        safetyStopReason = null
        val startMs = System.currentTimeMillis()

        _liveState.value = LiveTestState(
            isRunning = true,
            testType = testType,
            targetIp = targetIp,
            targetName = targetName,
            elapsedSeconds = 0,
            remainingSeconds = durationSec,
            totalDurationSeconds = durationSec,
            statusMessage = "Starting ${testType.displayName}…",
            healthSnapshot = healthMonitor.sample()
        )

        if (useForegroundService) {
            StressTestForegroundService.start(context)
        }

        activeJob = scope.launch {
            val settings = settingsRepository.settingsFlow.first()
            var outcome: TestOutcome? = null
            var stopReason = StopReason.COMPLETED

            // Parallel countdown + hardware safety watchdog
            val watchdogJob = launch {
                while (isActive) {
                    val now = System.currentTimeMillis()
                    val elapsed = ((now - startMs) / 1000L).toInt()
                    val remaining = (durationSec - elapsed).coerceAtLeast(0)
                    val snap = healthMonitor.sample()

                    _liveState.update {
                        it.copy(
                            elapsedSeconds = elapsed,
                            remainingSeconds = remaining,
                            healthSnapshot = snap
                        )
                    }

                    val safetyTrigger = NetworkGuardrailEngine.evaluateSafetyCutoff(snap, settings.maxTempCutoffC)
                    if (safetyTrigger != null) {
                        safetyStopReason = safetyTrigger
                        activeJob?.cancel()
                        break
                    }
                    delay(500L)
                }
            }

            try {
                outcome = block(startMs)
            } catch (_: CancellationException) {
                stopReason = safetyStopReason
                    ?: if (userStopRequested.get()) StopReason.USER_STOPPED else StopReason.USER_STOPPED
            } catch (e: Exception) {
                stopReason = StopReason.ERROR
                _liveState.update { it.copy(statusMessage = e.message ?: "Test failed") }
            } finally {
                watchdogJob.cancel()
                val actualMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val finalState = _liveState.value
                val finalReason = safetyStopReason ?: stopReason
                val finalLabel = outcome?.primaryLabel ?: testType.displayName
                val finalValue = outcome?.primaryValue ?: finalState.primaryMetric

                val entity = TestRunEntity(
                    targetIp = targetIp,
                    targetName = targetName,
                    isRouter = isRouter,
                    testType = testType.name,
                    settingsSummary = settingsSummary,
                    durationConfiguredSec = durationSec,
                    actualDurationMs = actualMs,
                    stoppedReason = finalReason.name,
                    timestampMs = startMs,
                    primaryMetricLabel = finalLabel,
                    primaryMetricValue = finalValue,
                    minRttMs = outcome?.minRtt ?: finalState.minRttMs,
                    avgRttMs = outcome?.avgRtt ?: finalState.avgRttMs,
                    maxRttMs = outcome?.maxRtt ?: finalState.maxRttMs,
                    jitterMs = outcome?.jitter ?: finalState.jitterMs,
                    packetLossPercent = outcome?.lossPct ?: finalState.packetLossPercent,
                    throughputMbps = outcome?.throughputMbps ?: finalState.throughputMbps,
                    seriesJson = historyRepository.encodeSeries(finalState.chartPayload)
                )
                runCatching { historyRepository.saveRun(entity) }

                _liveState.update {
                    it.copy(
                        isRunning = false,
                        remainingSeconds = 0,
                        stopReason = finalReason,
                        statusMessage = "${finalReason.label}: $finalValue"
                    )
                }
            }
        }
    }

    private fun emitErrorState(testType: TestType, targetIp: String, targetName: String, message: String) {
        _liveState.value = LiveTestState(
            isRunning = false,
            testType = testType,
            targetIp = targetIp,
            targetName = targetName,
            statusMessage = message,
            stopReason = StopReason.ERROR
        )
    }

    companion object {
        fun fmtMs(ms: Float): String = String.format(Locale.US, "%.1f ms", ms)
        fun fmtPct(pct: Float): String = String.format(Locale.US, "%.1f%%", pct)
        fun gradeBufferbloat(addedMs: Float): String = when {
            addedMs < 5f -> "A+"
            addedMs < 15f -> "A"
            addedMs < 30f -> "B"
            addedMs < 60f -> "C"
            addedMs < 150f -> "D"
            else -> "F"
        }
    }
}
