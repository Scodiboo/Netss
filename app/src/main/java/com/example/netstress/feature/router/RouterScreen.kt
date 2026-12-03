package com.example.netstress.feature.router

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.netstress.feature.device.DeviceLabUiState
import com.example.netstress.feature.device.DeviceTestLabPanel
import com.example.netstress.feature.device.PendingStressAction
import com.example.netstress.feature.scan.RoleTag
import com.example.netstress.ui.components.ActiveTestMonitorCard
import com.example.netstress.ui.components.TelemetryChart

@Composable
fun RouterScreen(
    routerState: RouterUiState,
    labState: DeviceLabUiState,
    onRefreshGateway: () -> Unit,
    onRunQuickCheck: () -> Unit,
    onToggleRepeat: (enabled: Boolean, intervalMin: Int) -> Unit,
    onRunPing: (targetIp: String, targetName: String, count: Int) -> Unit,
    onRequestStress: (targetIp: String, targetName: String, action: PendingStressAction) -> Unit,
    onConfirmOwnership: (targetIp: String, targetName: String) -> Unit,
    onConfirmFloodWarning: (targetIp: String, targetName: String) -> Unit,
    onDismissDialogs: () -> Unit,
    onStopTest: () -> Unit,
    onClearResult: () -> Unit,
    contentPadding: PaddingValues
) {
    val env = routerState.environment
    val gatewayIp = env.gatewayIp
    val targetName = gatewayIp?.let { "Router ($it)" } ?: "Router"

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
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = stringResource(R.string.router_title),
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = gatewayIp?.let { "Detected Gateway: $it" }
                                        ?: "No Wi-Fi/LAN default gateway detected",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            RoleTag(
                                text = env.transport.label,
                                bg = MaterialTheme.colorScheme.secondaryContainer,
                                fg = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRefreshGateway,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text("Refresh Gateway")
                            }
                            Button(
                                onClick = onRunQuickCheck,
                                enabled = gatewayIp != null && !labState.liveState.isRunning,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("router_quick_check_button")
                            ) {
                                Text("Quick Check")
                            }
                        }
                    }
                }
            }

            // Capacity Timeline Card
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("24h Router Capacity Timeline", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Repeat a light latency check every N minutes to detect evening household congestion.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = routerState.settings.routerRepeatEnabled,
                                onCheckedChange = { enabled ->
                                    onToggleRepeat(enabled, routerState.settings.routerRepeatIntervalMin)
                                },
                                modifier = Modifier.testTag("router_repeat_switch")
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(15, 30, 60).forEach { mins ->
                                FilterChip(
                                    selected = routerState.settings.routerRepeatIntervalMin == mins,
                                    onClick = {
                                        onToggleRepeat(routerState.settings.routerRepeatEnabled, mins)
                                    },
                                    label = { Text("Every ${mins}m") }
                                )
                            }
                        }

                        TelemetryChart(payload = routerState.timelineChart)
                        Text(
                            text = "${routerState.routerHistory.size} recorded router check(s) in local history",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (labState.liveState.testType != null) {
                item {
                    ActiveTestMonitorCard(
                        liveState = labState.liveState,
                        onStop = onStopTest,
                        onClearResult = onClearResult
                    )
                }
            }

            if (gatewayIp != null) {
                item {
                    DeviceTestLabPanel(
                        targetIp = gatewayIp,
                        targetName = targetName,
                        isRouter = true,
                        uiState = labState,
                        onRunPing = { count -> onRunPing(gatewayIp, targetName, count) },
                        onRequestStress = { action -> onRequestStress(gatewayIp, targetName, action) },
                        onConfirmOwnership = { onConfirmOwnership(gatewayIp, targetName) },
                        onConfirmFloodWarning = { onConfirmFloodWarning(gatewayIp, targetName) },
                        onDismissDialogs = onDismissDialogs
                    )
                }
            }
        }
    }
}
