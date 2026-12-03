package com.example.netstress.feature.selfstress

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.ui.components.ActiveTestMonitorCard
import com.example.netstress.ui.components.MetricTile
import com.example.netstress.ui.components.OwnershipConfirmationDialog
import java.util.Locale

@Composable
fun SelfStressScreen(
    uiState: SelfStressUiState,
    onToggleCpu: (Boolean) -> Unit,
    onToggleRam: (Boolean) -> Unit,
    onToggleStorage: (Boolean) -> Unit,
    onSetThreads: (Int) -> Unit,
    onSetDuration: (Int) -> Unit,
    onRequestStart: () -> Unit,
    onConfirmOwnership: () -> Unit,
    onDismissDialog: () -> Unit,
    onStopTest: () -> Unit,
    onClearResult: () -> Unit,
    contentPadding: PaddingValues
) {
    val h = uiState.health
    val maxCores = h.cpuCores.coerceAtLeast(1)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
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
                            text = stringResource(R.string.self_stress_title),
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Baseline this phone's CPU, RAM, and storage I/O alongside live battery temperature and Android thermal throttling status.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricTile(
                                label = "Battery Temp",
                                value = String.format(Locale.US, "%.1f°C", h.batteryTempC),
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = "Throttling",
                                value = h.thermalStatusLabel,
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = "RAM Free",
                                value = "${h.availableRamMb} MB",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricTile(
                                label = "CPU Cores / Load",
                                value = "${h.cpuCores}C • ${h.cpuLoadPercent.toInt()}%",
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = "Data Free",
                                value = "${h.storageFreeMb} MB",
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = "Auto Cutoff",
                                value = String.format(Locale.US, "%.0f°C", uiState.settings.maxTempCutoffC),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (uiState.liveState.testType != null) {
                item {
                    ActiveTestMonitorCard(
                        liveState = uiState.liveState,
                        onStop = onStopTest,
                        onClearResult = onClearResult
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
                        Text("Stress Subsystems", style = MaterialTheme.typography.titleMedium)

                        SubsystemSwitch(
                            title = "CPU SHA-256 & Float Load",
                            subtitle = "Spawns multi-core compute threads (${uiState.cpuThreads}/$maxCores cores)",
                            checked = uiState.cpuEnabled,
                            onCheckedChange = onToggleCpu,
                            tag = "self_cpu_switch"
                        )

                        if (uiState.cpuEnabled && maxCores > 1) {
                            Text(
                                text = "Worker threads: ${uiState.cpuThreads} / $maxCores",
                                style = MaterialTheme.typography.labelMedium
                            )
                            Slider(
                                value = uiState.cpuThreads.toFloat(),
                                onValueChange = { onSetThreads(it.toInt()) },
                                valueRange = 1f..maxCores.toFloat(),
                                steps = (maxCores - 2).coerceAtLeast(0)
                            )
                        }

                        SubsystemSwitch(
                            title = "RAM Pressure Allocation",
                            subtitle = "Allocates bounded heap blocks up to safe free-RAM threshold",
                            checked = uiState.ramEnabled,
                            onCheckedChange = onToggleRam,
                            tag = "self_ram_switch"
                        )

                        SubsystemSwitch(
                            title = "Storage Read / Write I/O",
                            subtitle = "Writes 4MB blocks with fsync + reads back in private cache (cleaned on stop)",
                            checked = uiState.storageEnabled,
                            onCheckedChange = onToggleStorage,
                            tag = "self_storage_switch"
                        )

                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Duration cap: ${uiState.durationSec}s (max ${NetworkGuardrailEngine.MAX_STRESS_DURATION_SEC}s)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = uiState.durationSec.toFloat(),
                            onValueChange = { onSetDuration(it.toInt()) },
                            valueRange = 5f..120f
                        )

                        Button(
                            onClick = onRequestStart,
                            enabled = !uiState.liveState.isRunning &&
                                (uiState.cpuEnabled || uiState.ramEnabled || uiState.storageEnabled),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("start_self_stress_button")
                        ) {
                            Text("Start Hardware Self-Stress (${uiState.durationSec}s)")
                        }
                    }
                }
            }
        }
    }

    if (uiState.showOwnershipDialog) {
        OwnershipConfirmationDialog(
            onConfirm = onConfirmOwnership,
            onDismiss = onDismissDialog
        )
    }
}

@Composable
private fun SubsystemSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
