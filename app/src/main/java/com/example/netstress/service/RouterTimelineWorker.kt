package com.example.netstress.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.netstress.NetStressApplication
import com.example.netstress.core.model.ChartPoint
import com.example.netstress.core.model.StopReason
import com.example.netstress.core.model.TestSeriesPayload
import com.example.netstress.core.model.TestType
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.data.history.TestRunEntity
import com.example.netstress.data.tests.PingEngine
import com.example.netstress.data.tests.PingSample
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Periodic background router capacity check ("repeat every N minutes")
 * to build a 24-hour latency/jitter timeline under household load.
 */
class RouterTimelineWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NetStressApplication ?: return Result.failure()
        val container = app.container
        val env = container.networkDiscoveryRepository.readNetworkEnvironment()
        val gatewayIp = env.gatewayIp ?: return Result.success()

        // Enforce strict LAN + private IP check even in background worker
        if (!env.isLanConnected || !NetworkGuardrailEngine.isTargetAllowedIp(gatewayIp, gatewayIp)) {
            return Result.success()
        }

        val startMs = System.currentTimeMillis()
        val samples = mutableListOf<PingSample>()
        val points = mutableListOf<ChartPoint>()
        for (seq in 1..5) {
            val s = PingEngine.probeSingle(gatewayIp, timeoutMs = 1000, seq = seq)
            samples += s
            points += ChartPoint(x = seq.toFloat(), y = if (s.success) s.rttMs else 0f, isLoss = !s.success)
            if (seq < 5) delay(250L)
        }
        val stats = PingEngine.computeStats(samples)
        val payload = TestSeriesPayload(
            xLabel = "Sample #",
            yLabel = "RTT (ms)",
            primarySeriesName = "Router Latency",
            points = points
        )
        val run = TestRunEntity(
            targetIp = gatewayIp,
            targetName = "Router ($gatewayIp)",
            isRouter = true,
            testType = TestType.ROUTER_TIMELINE.name,
            settingsSummary = "Scheduled Capacity Check (5 pkts)",
            durationConfiguredSec = 2,
            actualDurationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
            stoppedReason = StopReason.COMPLETED.name,
            timestampMs = startMs,
            primaryMetricLabel = "Router Avg RTT",
            primaryMetricValue = stats.avgMs?.let { String.format(Locale.US, "%.1f ms", it) } ?: "Loss",
            minRttMs = stats.minMs,
            avgRttMs = stats.avgMs,
            maxRttMs = stats.maxMs,
            jitterMs = stats.jitterMs,
            packetLossPercent = stats.lossPercent,
            throughputMbps = null,
            seriesJson = container.historyRepository.encodeSeries(payload)
        )
        container.historyRepository.saveRun(run)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "netstress_router_timeline"

        fun schedule(context: Context, intervalMinutes: Int) {
            val safeMin = intervalMinutes.coerceIn(15, 120).toLong()
            val req = PeriodicWorkRequestBuilder<RouterTimelineWorker>(safeMin, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
