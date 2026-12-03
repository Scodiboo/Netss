package com.example.netstress.feature.history

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.netstress.core.model.StopReason
import com.example.netstress.core.model.TestSeriesPayload
import com.example.netstress.core.model.TestType
import com.example.netstress.data.history.TestRunEntity
import com.example.netstress.ui.components.MetricTile
import com.example.netstress.ui.components.TelemetryChart
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RunDetailScreen(
    run: TestRunEntity?,
    decodeSeries: (String) -> TestSeriesPayload,
    onBuildCsv: (List<TestRunEntity>) -> String,
    onBuildJson: (List<TestRunEntity>) -> String,
    onDelete: (Long) -> Unit,
    onBack: () -> Unit,
    contentPadding: PaddingValues
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var pendingContent by remember { mutableStateOf<String?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val content = pendingContent
        pendingContent = null
        if (uri != null && content != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(content.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentAlignment = Alignment.TopCenter
    ) {
        if (run == null) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Run record not found", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onBack) { Text("← Back to History") }
            }
            return@Box
        }

        val typeEnum = runCatching { TestType.valueOf(run.testType) }.getOrNull()
        val stopLabel = runCatching { StopReason.valueOf(run.stoppedReason).label }.getOrDefault(run.stoppedReason)
        val payload = remember(run.seriesJson) { decodeSeries(run.seriesJson) }
        val dateStr = remember(run.timestampMs) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(run.timestampMs))
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onBack) { Text("← Back to History") }
                    Text(
                        text = dateStr,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = typeEnum?.displayName ?: run.testType,
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "${run.targetName} (${run.targetIp}) • ${run.settingsSummary}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricTile(run.primaryMetricLabel, run.primaryMetricValue, Modifier.weight(1f))
                            MetricTile("Outcome", stopLabel, Modifier.weight(1f))
                            MetricTile(
                                "Duration",
                                String.format(Locale.US, "%.1fs", run.actualDurationMs / 1000.0),
                                Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricTile(
                                "Min / Avg RTT",
                                "${run.minRttMs?.let { String.format(Locale.US, "%.1f", it) } ?: "—"} / ${run.avgRttMs?.let { String.format(Locale.US, "%.1f ms", it) } ?: "—"}",
                                Modifier.weight(1f)
                            )
                            MetricTile(
                                "Max / Jitter",
                                "${run.maxRttMs?.let { String.format(Locale.US, "%.1f", it) } ?: "—"} / ${run.jitterMs?.let { String.format(Locale.US, "%.1f ms", it) } ?: "—"}",
                                Modifier.weight(1f)
                            )
                            MetricTile(
                                "Loss / Mbps",
                                "${run.packetLossPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—"} / ${run.throughputMbps?.let { String.format(Locale.US, "%.1f", it) } ?: "—"}",
                                Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            item {
                TelemetryChart(
                    payload = payload,
                    barMode = (typeEnum == TestType.THROUGHPUT_RAMP)
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            pendingContent = onBuildCsv(listOf(run))
                            saveLauncher.launch("netstress_run_${run.id}.csv")
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) { Text("Export CSV") }

                    OutlinedButton(
                        onClick = {
                            pendingContent = onBuildJson(listOf(run))
                            saveLauncher.launch("netstress_run_${run.id}.json")
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) { Text("Export JSON") }

                    Button(
                        onClick = {
                            onDelete(run.id)
                            onBack()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("delete_run_button")
                    ) { Text("Delete") }
                }
            }
        }
    }
}
