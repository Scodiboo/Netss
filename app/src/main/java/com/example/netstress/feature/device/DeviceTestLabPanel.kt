package com.example.netstress.feature.device

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.ui.components.FloodTrafficWarningDialog
import com.example.netstress.ui.components.OwnershipConfirmationDialog

enum class DeviceTestTab(val label: String) {
    PING("Ping"),
    BUFFERBLOAT("Bufferbloat"),
    THROUGHPUT("Throughput"),
    FLOOD_PING("Flood Ping"),
    CONN_FLOOD("Conn Flood")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceTestLabPanel(
    targetIp: String,
    targetName: String,
    isRouter: Boolean,
    uiState: DeviceLabUiState,
    onRunPing: (count: Int) -> Unit,
    onRequestStress: (PendingStressAction) -> Unit,
    onConfirmOwnership: () -> Unit,
    onConfirmFloodWarning: () -> Unit,
    onDismissDialogs: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(DeviceTestTab.PING) }

    // Parameter state
    var pingCount by remember { mutableFloatStateOf(20f) }
    var stressDuration by remember(uiState.settings.defaultStressDurationSec) {
        mutableFloatStateOf(uiState.settings.defaultStressDurationSec.toFloat())
    }
    var floodDuration by remember(uiState.settings.defaultFloodDurationSec) {
        mutableFloatStateOf(uiState.settings.defaultFloodDurationSec.toFloat())
    }
    var floodPps by remember { mutableFloatStateOf(100f) }
    var connMaxSockets by remember { mutableFloatStateOf(100f) }
    var connPortText by remember { mutableStateOf("80") }
    var iperfPortText by remember(uiState.settings.defaultIperfPort) {
        mutableStateOf(uiState.settings.defaultIperfPort.toString())
    }
    var useHttpLoad by remember { mutableStateOf(false) }
    var httpUrlText by remember(uiState.settings.customHttpLoadEndpoint, targetIp) {
        mutableStateOf(
            uiState.settings.customHttpLoadEndpoint.ifBlank { "http://$targetIp/" }
        )
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    fun ensureNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val isRunning = uiState.liveState.isRunning
    val cellularBlocked = uiState.settings.wifiOnlyForFlood && uiState.environment.isCellularOnly

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Test Mode Chips
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DeviceTestTab.entries.forEach { tab ->
                FilterChip(
                    selected = selectedTab == tab,
                    onClick = { selectedTab = tab },
                    label = { Text(tab.label) },
                    modifier = Modifier.testTag("test_tab_${tab.name.lowercase()}")
                )
            }
        }

        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedTab) {
                    DeviceTestTab.PING -> {
                        Text("ICMP / TCP Latency & Jitter", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Measures min, avg, max RTT, jitter, and packet loss against $targetIp.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Packet count: ${pingCount.toInt()} packets",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = pingCount,
                            onValueChange = { pingCount = it },
                            valueRange = 5f..100f,
                            steps = 18
                        )
                        Button(
                            onClick = {
                                ensureNotificationPermissionIfNeeded()
                                onRunPing(pingCount.toInt())
                            },
                            enabled = !isRunning,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("start_ping_button")
                        ) {
                            Text("Start Ping (${pingCount.toInt()} pkts)")
                        }
                    }

                    DeviceTestTab.BUFFERBLOAT -> {
                        Text("Load-Test Latency (Bufferbloat)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Measures idle ping baseline, then floods LAN bandwidth using 4 parallel streams while pinging to reveal queue latency spikes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        EndpointConfigBlock(
                            useHttpLoad = useHttpLoad,
                            onToggleHttp = { useHttpLoad = it },
                            iperfPortText = iperfPortText,
                            onIperfPortChange = { iperfPortText = it },
                            httpUrlText = httpUrlText,
                            onHttpUrlChange = { httpUrlText = it },
                            validationError = uiState.endpointValidationError
                        )
                        Text(
                            text = "Total duration cap: ${stressDuration.toInt()}s (max ${NetworkGuardrailEngine.MAX_STRESS_DURATION_SEC}s)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = stressDuration,
                            onValueChange = { stressDuration = it },
                            valueRange = 12f..120f
                        )
                        if (cellularBlocked) {
                            CellularBlockedNote()
                        }
                        Button(
                            onClick = {
                                val port = iperfPortText.toIntOrNull() ?: 5201
                                onRequestStress(
                                    PendingStressAction.RunLoadLatency(
                                        useHttp = useHttpLoad,
                                        httpUrl = httpUrlText,
                                        port = port,
                                        durationSec = stressDuration.toInt()
                                    )
                                )
                            },
                            enabled = !isRunning && !cellularBlocked,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("start_bufferbloat_button")
                        ) {
                            Text("Run Bufferbloat Check")
                        }
                    }

                    DeviceTestTab.THROUGHPUT -> {
                        Text("Throughput Ramp (1 → 16 Streams)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Steps through 1, 2, 4, 8, and 16 parallel TCP streams to locate where your LAN or router throughput plateaus.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "PC/Termux server tip: pkg install iperf3 && iperf3 -s",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        EndpointConfigBlock(
                            useHttpLoad = useHttpLoad,
                            onToggleHttp = { useHttpLoad = it },
                            iperfPortText = iperfPortText,
                            onIperfPortChange = { iperfPortText = it },
                            httpUrlText = httpUrlText,
                            onHttpUrlChange = { httpUrlText = it },
                            validationError = uiState.endpointValidationError
                        )
                        Text(
                            text = "Total ramp cap: ${stressDuration.toInt()}s (max 120s)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = stressDuration,
                            onValueChange = { stressDuration = it },
                            valueRange = 15f..120f
                        )
                        if (cellularBlocked) {
                            CellularBlockedNote()
                        }
                        Button(
                            onClick = {
                                val port = iperfPortText.toIntOrNull() ?: 5201
                                onRequestStress(
                                    PendingStressAction.RunThroughputRamp(
                                        useHttp = useHttpLoad,
                                        httpUrl = httpUrlText,
                                        port = port,
                                        durationSec = stressDuration.toInt()
                                    )
                                )
                            },
                            enabled = !isRunning && !cellularBlocked,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("start_throughput_button")
                        ) {
                            Text("Start Throughput Ramp")
                        }
                    }

                    DeviceTestTab.FLOOD_PING -> {
                        Text("Flood Ping (LAN/Wi-Fi Only)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Sends rapid ICMP echo requests at a capped packet rate to find the rate where RTT or packet loss starts climbing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Rate cap: ${floodPps.toInt()} packets/sec (10–500 pps)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = floodPps,
                            onValueChange = { floodPps = it },
                            valueRange = 10f..500f
                        )
                        Text(
                            text = "Duration cap: ${floodDuration.toInt()}s (max ${NetworkGuardrailEngine.MAX_FLOOD_DURATION_SEC}s)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = floodDuration,
                            onValueChange = { floodDuration = it },
                            valueRange = 3f..30f
                        )
                        if (cellularBlocked) {
                            CellularBlockedNote()
                        }
                        Button(
                            onClick = {
                                onRequestStress(
                                    PendingStressAction.RunFloodPing(
                                        pps = floodPps.toInt(),
                                        durationSec = floodDuration.toInt()
                                    )
                                )
                            },
                            enabled = !isRunning && !cellularBlocked,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("start_flood_ping_button")
                        ) {
                            Text("Run Flood Ping (${floodPps.toInt()} pps)")
                        }
                    }

                    DeviceTestTab.CONN_FLOOD -> {
                        Text("TCP Connection Flood", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Opens increasing simultaneous TCP connections to find where the router NAT table or host listen backlog begins dropping or slowing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = connPortText,
                            onValueChange = { connPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text("Target TCP Port (e.g. 80, 443, 5201)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Max concurrent sockets: ${connMaxSockets.toInt()} (10–500)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = connMaxSockets,
                            onValueChange = { connMaxSockets = it },
                            valueRange = 10f..500f
                        )
                        Text(
                            text = "Duration cap: ${floodDuration.toInt()}s (max 30s)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = floodDuration,
                            onValueChange = { floodDuration = it },
                            valueRange = 3f..30f
                        )
                        if (cellularBlocked) {
                            CellularBlockedNote()
                        }
                        Button(
                            onClick = {
                                val port = (connPortText.toIntOrNull() ?: 80).coerceIn(1, 65535)
                                onRequestStress(
                                    PendingStressAction.RunConnectionFlood(
                                        port = port,
                                        maxSockets = connMaxSockets.toInt(),
                                        durationSec = floodDuration.toInt()
                                    )
                                )
                            },
                            enabled = !isRunning && !cellularBlocked,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("start_conn_flood_button")
                        ) {
                            Text("Start Connection Flood (${connMaxSockets.toInt()} sockets)")
                        }
                    }
                }
            }
        }
    }

    if (uiState.showOwnershipDialog) {
        OwnershipConfirmationDialog(
            onConfirm = {
                if (uiState.pendingAction !is PendingStressAction.RunFloodPing &&
                    uiState.pendingAction !is PendingStressAction.RunConnectionFlood
                ) {
                    ensureNotificationPermissionIfNeeded()
                }
                onConfirmOwnership()
            },
            onDismiss = onDismissDialogs
        )
    }

    if (uiState.showFloodWarningDialog) {
        val summary = when (val pending = uiState.pendingAction) {
            is PendingStressAction.RunFloodPing -> "Target $targetIp • ${pending.pps} pps • ${pending.durationSec}s cap"
            is PendingStressAction.RunConnectionFlood -> "Target $targetIp:${pending.port} • up to ${pending.maxSockets} sockets • ${pending.durationSec}s cap"
            else -> targetIp
        }
        val title = if (uiState.pendingAction is PendingStressAction.RunFloodPing) "Flood Ping" else "Connection Flood"
        FloodTrafficWarningDialog(
            testTitle = title,
            rateSummary = summary,
            onConfirm = {
                ensureNotificationPermissionIfNeeded()
                onConfirmFloodWarning()
            },
            onDismiss = onDismissDialogs
        )
    }
}

@Composable
private fun EndpointConfigBlock(
    useHttpLoad: Boolean,
    onToggleHttp: (Boolean) -> Unit,
    iperfPortText: String,
    onIperfPortChange: (String) -> Unit,
    httpUrlText: String,
    onHttpUrlChange: (String) -> Unit,
    validationError: String?
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (useHttpLoad) "Mode: LAN HTTP Endpoint" else "Mode: iperf3 Server (Port 5201)",
                style = MaterialTheme.typography.bodySmall
            )
            Switch(checked = useHttpLoad, onCheckedChange = onToggleHttp)
        }
        if (useHttpLoad) {
            OutlinedTextField(
                value = httpUrlText,
                onValueChange = onHttpUrlChange,
                label = { Text("LAN HTTP URL (private IP only)") },
                singleLine = true,
                isError = validationError != null,
                modifier = Modifier.fillMaxWidth()
            )
            if (validationError != null) {
                Text(
                    text = validationError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        } else {
            OutlinedTextField(
                value = iperfPortText,
                onValueChange = { onIperfPortChange(it.filter { ch -> ch.isDigit() }.take(5)) },
                label = { Text("iperf3 TCP Port") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun CellularBlockedNote() {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
    ) {
        Text(
            text = "Disabled on Cellular Data. Connect to Wi-Fi or Ethernet to run LAN stress tests.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(10.dp)
        )
    }
}
