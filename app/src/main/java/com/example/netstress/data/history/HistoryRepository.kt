package com.example.netstress.data.history

import com.example.netstress.core.model.TestSeriesPayload
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
data class ExportableRun(
    val id: Long,
    val timestampIso: String,
    val targetIp: String,
    val targetName: String,
    val isRouter: Boolean,
    val testType: String,
    val settingsSummary: String,
    val durationConfiguredSec: Int,
    val actualDurationMs: Long,
    val stoppedReason: String,
    val primaryMetricLabel: String,
    val primaryMetricValue: String,
    val minRttMs: Float?,
    val avgRttMs: Float?,
    val maxRttMs: Float?,
    val jitterMs: Float?,
    val packetLossPercent: Float?,
    val throughputMbps: Float?,
    val series: TestSeriesPayload
)

class HistoryRepository(private val dao: TestRunDao) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    val allRuns: Flow<List<TestRunEntity>> = dao.getAllRuns()

    fun routerRuns(gatewayIp: String): Flow<List<TestRunEntity>> = dao.getRouterRuns(gatewayIp)

    fun observeRun(id: Long): Flow<TestRunEntity?> = dao.observeRunById(id)

    suspend fun getRun(id: Long): TestRunEntity? = dao.getRunById(id)

    suspend fun saveRun(run: TestRunEntity): Long = dao.insertRun(run)

    suspend fun deleteRun(id: Long) = dao.deleteRunById(id)

    suspend fun clearAll() = dao.clearAllRuns()

    fun decodeSeries(seriesJson: String): TestSeriesPayload {
        return runCatching {
            json.decodeFromString<TestSeriesPayload>(seriesJson)
        }.getOrDefault(TestSeriesPayload())
    }

    fun encodeSeries(payload: TestSeriesPayload): String = json.encodeToString(payload)

    fun exportToJson(runs: List<TestRunEntity>): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
        val exportList = runs.map { r ->
            ExportableRun(
                id = r.id,
                timestampIso = formatter.format(Date(r.timestampMs)),
                targetIp = r.targetIp,
                targetName = r.targetName,
                isRouter = r.isRouter,
                testType = r.testType,
                settingsSummary = r.settingsSummary,
                durationConfiguredSec = r.durationConfiguredSec,
                actualDurationMs = r.actualDurationMs,
                stoppedReason = r.stoppedReason,
                primaryMetricLabel = r.primaryMetricLabel,
                primaryMetricValue = r.primaryMetricValue,
                minRttMs = r.minRttMs,
                avgRttMs = r.avgRttMs,
                maxRttMs = r.maxRttMs,
                jitterMs = r.jitterMs,
                packetLossPercent = r.packetLossPercent,
                throughputMbps = r.throughputMbps,
                series = decodeSeries(r.seriesJson)
            )
        }
        return json.encodeToString(exportList)
    }

    fun exportToCsv(runs: List<TestRunEntity>): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.appendLine(
            "id,timestamp,target_ip,target_name,is_router,test_type,settings,configured_sec,actual_ms,stopped_reason,primary_label,primary_value,min_rtt_ms,avg_rtt_ms,max_rtt_ms,jitter_ms,packet_loss_pct,throughput_mbps"
        )
        for (r in runs) {
            val fields = listOf(
                r.id.toString(),
                csvEscape(formatter.format(Date(r.timestampMs))),
                csvEscape(r.targetIp),
                csvEscape(r.targetName),
                r.isRouter.toString(),
                csvEscape(r.testType),
                csvEscape(r.settingsSummary),
                r.durationConfiguredSec.toString(),
                r.actualDurationMs.toString(),
                csvEscape(r.stoppedReason),
                csvEscape(r.primaryMetricLabel),
                csvEscape(r.primaryMetricValue),
                r.minRttMs?.let { String.format(Locale.US, "%.2f", it) } ?: "",
                r.avgRttMs?.let { String.format(Locale.US, "%.2f", it) } ?: "",
                r.maxRttMs?.let { String.format(Locale.US, "%.2f", it) } ?: "",
                r.jitterMs?.let { String.format(Locale.US, "%.2f", it) } ?: "",
                r.packetLossPercent?.let { String.format(Locale.US, "%.2f", it) } ?: "",
                r.throughputMbps?.let { String.format(Locale.US, "%.2f", it) } ?: ""
            )
            sb.appendLine(fields.joinToString(","))
        }
        return sb.toString()
    }

    private fun csvEscape(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }
}
