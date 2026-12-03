package com.example.netstress.feature.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netstress.core.model.DiscoveredDevice
import com.example.netstress.core.model.NetworkEnvironment
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.core.safety.SessionSafetyStore
import com.example.netstress.core.safety.TargetValidationResult
import com.example.netstress.data.network.NetworkDiscoveryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ScanUiState(
    val environment: NetworkEnvironment = NetworkEnvironment(),
    val devices: List<DiscoveredDevice> = emptyList(),
    val isScanning: Boolean = false,
    val scannedHosts: Int = 0,
    val totalHosts: Int = 0,
    val showAddTargetDialog: Boolean = false,
    val manualTargetError: String? = null,
    val statusNote: String = ""
)

class ScanViewModel(
    private val discoveryRepository: NetworkDiscoveryRepository,
    private val sessionSafetyStore: SessionSafetyStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState())
    val uiState: StateFlow<ScanUiState> = _uiState.asStateFlow()

    private var scanJob: Job? = null

    init {
        refreshEnvironment()
    }

    fun refreshEnvironment() {
        val env = discoveryRepository.readNetworkEnvironment()
        _uiState.update { it.copy(environment = env) }
    }

    fun startLanScan() {
        if (_uiState.value.isScanning) return
        val env = discoveryRepository.readNetworkEnvironment()
        if (!env.isLanConnected || env.localIp == null) {
            _uiState.update {
                it.copy(
                    environment = env,
                    statusNote = "Connect to Wi-Fi or Ethernet to scan your local subnet."
                )
            }
            return
        }

        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    environment = env,
                    isScanning = true,
                    scannedHosts = 0,
                    totalHosts = 254,
                    statusNote = "Sweeping ${env.subnetCidr}…"
                )
            }
            val (updatedEnv, discovered) = discoveryRepository.scanLanDevices { scanned, total ->
                _uiState.update {
                    it.copy(scannedHosts = scanned, totalHosts = total)
                }
            }
            // Preserve any previously added manual targets
            val existingManual = _uiState.value.devices.filter { d ->
                d.isManual && discovered.none { it.ip == d.ip }
            }
            val combined = discovered + existingManual
            _uiState.update {
                it.copy(
                    environment = updatedEnv,
                    devices = combined,
                    isScanning = false,
                    statusNote = "Found ${combined.size} host(s) on ${updatedEnv.subnetCidr}"
                )
            }
        }
    }

    fun setAddTargetDialogVisible(visible: Boolean) {
        _uiState.update {
            it.copy(showAddTargetDialog = visible, manualTargetError = null)
        }
    }

    fun addManualPrivateTarget(rawInput: String) {
        viewModelScope.launch {
            val env = discoveryRepository.readNetworkEnvironment()
            val result = withContext(Dispatchers.IO) {
                NetworkGuardrailEngine.resolveAndValidateTarget(rawInput, env.gatewayIp)
            }
            when (result) {
                is TargetValidationResult.Rejected -> {
                    _uiState.update { it.copy(manualTargetError = result.reason) }
                }
                is TargetValidationResult.Valid -> {
                    sessionSafetyStore.registerManualTarget(result.resolvedIp, env.gatewayIp)
                    val entry = DiscoveredDevice(
                        ip = result.resolvedIp,
                        hostname = if (result.originalInput != result.resolvedIp) result.originalInput else null,
                        macAddress = null,
                        vendor = null,
                        isGateway = result.isGateway,
                        isSelf = (result.resolvedIp == env.localIp),
                        isManual = true,
                        rttMs = null,
                        discoveryMethod = "Manual Private IP"
                    )
                    _uiState.update { state ->
                        val updated = (state.devices.filterNot { it.ip == entry.ip } + entry)
                            .sortedWith(compareByDescending<DiscoveredDevice> { it.isGateway }.thenBy { it.ip })
                        state.copy(
                            devices = updated,
                            showAddTargetDialog = false,
                            manualTargetError = null,
                            statusNote = "Added private target ${result.resolvedIp}"
                        )
                    }
                }
            }
        }
    }
}
