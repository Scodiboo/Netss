package com.example.netstress.feature.settings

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.netstress.core.safety.NetworkGuardrailEngine
import java.util.Locale

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onSetStressDuration: (Int) -> Unit,
    onSetFloodDuration: (Int) -> Unit,
    onSetMaxTemp: (Float) -> Unit,
    onSetWifiOnlyFlood: (Boolean) -> Unit,
    onSetIperfPort: (String) -> Unit,
    onSaveHttpEndpoint: (String) -> Unit,
    onResetOwnershipAck: () -> Unit,
    onClearAllHistory: () -> Unit,
    contentPadding: PaddingValues
) {
    var iperfPortText by remember(uiState.settings.defaultIperfPort) {
        mutableStateOf(uiState.settings.defaultIperfPort.toString())
    }
    var httpEndpointText by remember(uiState.settings.customHttpLoadEndpoint) {
        mutableStateOf(uiState.settings.customHttpLoadEndpoint)
    }
    var showClearConfirm by remember { mutableStateOf(false) }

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
                            text = stringResource(R.string.settings_title),
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Safety guardrails are enforced in code: private RFC 1918 & gateway targets only, hard duration caps, and automatic thermal/memory shutdown.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = "Default stress duration: ${uiState.settings.defaultStressDurationSec}s (max ${NetworkGuardrailEngine.MAX_STRESS_DURATION_SEC}s)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = uiState.settings.defaultStressDurationSec.toFloat(),
                            onValueChange = { onSetStressDuration(it.toInt()) },
                            valueRange = 10f..120f
                        )

                        Text(
                            text = "Default flood duration: ${uiState.settings.defaultFloodDurationSec}s (max ${NetworkGuardrailEngine.MAX_FLOOD_DURATION_SEC}s)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = uiState.settings.defaultFloodDurationSec.toFloat(),
                            onValueChange = { onSetFloodDuration(it.toInt()) },
                            valueRange = 3f..30f
                        )

                        Text(
                            text = String.format(
                                Locale.US,
                                "Thermal auto-stop cutoff: %.0f°C (hard ceiling %.0f°C)",
                                uiState.settings.maxTempCutoffC,
                                NetworkGuardrailEngine.HARD_MAX_TEMP_C
                            ),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = uiState.settings.maxTempCutoffC,
                            onValueChange = onSetMaxTemp,
                            valueRange = 38f..48f
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Wi-Fi / LAN Only for Flood & Stress", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "Blocks LAN flood and load tests on cellular data.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = uiState.settings.wifiOnlyForFlood,
                                onCheckedChange = onSetWifiOnlyFlood,
                                modifier = Modifier.testTag("wifi_only_switch")
                            )
                        }
                    }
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
                        Text("Load-Test Endpoints", style = MaterialTheme.typography.titleMedium)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = iperfPortText,
                                onValueChange = { iperfPortText = it.filter { c -> c.isDigit() }.take(5) },
                                label = { Text("Default iperf3 Port") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = { onSetIperfPort(iperfPortText) },
                                modifier = Modifier.height(50.dp)
                            ) { Text("Save") }
                        }

                        OutlinedTextField(
                            value = httpEndpointText,
                            onValueChange = { httpEndpointText = it },
                            label = { Text("Custom LAN HTTP Endpoint (optional)") },
                            singleLine = true,
                            isError = uiState.endpointError != null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_http_endpoint_input")
                        )
                        uiState.endpointError?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        uiState.endpointMessage?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        Button(
                            onClick = { onSaveHttpEndpoint(httpEndpointText) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("save_http_endpoint_button")
                        ) {
                            Text("Validate & Save HTTP Endpoint")
                        }
                    }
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
                        Text("Session Authorization & Storage", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (uiState.ownershipAcknowledged)
                                "Current session ownership confirmed. Will require confirmation again on next app launch."
                            else "Ownership not yet confirmed for this app session.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (uiState.ownershipAcknowledged) {
                            OutlinedButton(
                                onClick = onResetOwnershipAck,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Text("Require Confirmation Again Now")
                            }
                        }

                        Button(
                            onClick = { showClearConfirm = true },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("clear_history_button")
                        ) {
                            Text("Clear All Test History")
                        }
                        if (uiState.historyClearedNotice) {
                            Text(
                                text = "Local test history cleared.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear Test History?") },
            text = { Text("Delete all locally logged network and hardware test runs? This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllHistory()
                        showClearConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete All") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }
}
