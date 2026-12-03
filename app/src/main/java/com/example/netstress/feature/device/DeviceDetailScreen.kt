package com.example.netstress.feature.device

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.netstress.feature.scan.RoleTag
import com.example.netstress.ui.components.ActiveTestMonitorCard

@Composable
fun DeviceDetailScreen(
    targetIp: String,
    targetName: String,
    isRouter: Boolean,
    macAddress: String?,
    vendor: String?,
    uiState: DeviceLabUiState,
    onBack: () -> Unit,
    onRunPing: (Int) -> Unit,
    onRequestStress: (PendingStressAction) -> Unit,
    onConfirmOwnership: () -> Unit,
    onConfirmFloodWarning: () -> Unit,
    onDismissDialogs: () -> Unit,
    onStopTest: () -> Unit,
    onClearResult: () -> Unit,
    contentPadding: PaddingValues
) {
    BackHandler(onBack = onBack)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("device_detail_list"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("device_back_button")
                ) {
                    Text("← Back to Scan")
                }
                if (isRouter) {
                    RoleTag(
                        text = "Router",
                        bg = MaterialTheme.colorScheme.secondaryContainer,
                        fg = MaterialTheme.colorScheme.onSecondaryContainer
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
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = targetName.ifBlank { targetIp },
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Target IP: $targetIp",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    val meta = listOfNotNull(
                        vendor?.takeIf { it.isNotBlank() },
                        macAddress?.takeIf { it.isNotBlank() }
                    ).joinToString(" • ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (uiState.liveState.testType != null) {
                ActiveTestMonitorCard(
                    liveState = uiState.liveState,
                    onStop = onStopTest,
                    onClearResult = onClearResult
                )
            }

            DeviceTestLabPanel(
                targetIp = targetIp,
                targetName = targetName.ifBlank { targetIp },
                isRouter = isRouter,
                uiState = uiState,
                onRunPing = onRunPing,
                onRequestStress = onRequestStress,
                onConfirmOwnership = onConfirmOwnership,
                onConfirmFloodWarning = onConfirmFloodWarning,
                onDismissDialogs = onDismissDialogs
            )
        }
    }
}
