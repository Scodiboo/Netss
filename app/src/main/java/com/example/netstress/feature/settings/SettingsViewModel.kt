package com.example.netstress.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.core.safety.SessionSafetyStore
import com.example.netstress.core.safety.TargetValidationResult
import com.example.netstress.data.history.HistoryRepository
import com.example.netstress.data.network.NetworkDiscoveryRepository
import com.example.netstress.data.preferences.NetStressSettings
import com.example.netstress.data.preferences.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val settings: NetStressSettings = NetStressSettings(),
    val ownershipAcknowledged: Boolean = false,
    val endpointMessage: String? = null,
    val endpointError: String? = null,
    val historyClearedNotice: Boolean = false
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val sessionSafetyStore: SessionSafetyStore,
    private val historyRepository: HistoryRepository,
    private val discoveryRepository: NetworkDiscoveryRepository
) : ViewModel() {

    private val _notices = MutableStateFlow(Notices())

    private data class Notices(
        val endpointMessage: String? = null,
        val endpointError: String? = null,
        val historyCleared: Boolean = false
    )

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settingsFlow,
        sessionSafetyStore.ownershipAcknowledged,
        _notices
    ) { settings, ack, n ->
        SettingsUiState(
            settings = settings,
            ownershipAcknowledged = ack,
            endpointMessage = n.endpointMessage,
            endpointError = n.endpointError,
            historyClearedNotice = n.historyCleared
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState()
    )

    fun setStressDuration(sec: Int) = viewModelScope.launch {
        settingsRepository.setStressDuration(sec)
    }

    fun setFloodDuration(sec: Int) = viewModelScope.launch {
        settingsRepository.setFloodDuration(sec)
    }

    fun setMaxTempCutoff(tempC: Float) = viewModelScope.launch {
        settingsRepository.setMaxTempCutoff(tempC)
    }

    fun setWifiOnlyFlood(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.setWifiOnlyForFlood(enabled)
    }

    fun setIperfPort(portText: String) {
        val port = portText.toIntOrNull() ?: return
        viewModelScope.launch {
            settingsRepository.setDefaultIperfPort(port)
        }
    }

    fun saveHttpEndpoint(rawUrl: String) {
        viewModelScope.launch {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) {
                settingsRepository.setCustomHttpLoadEndpoint("")
                _notices.update { it.copy(endpointMessage = "Cleared custom HTTP endpoint", endpointError = null) }
                return@launch
            }
            val env = discoveryRepository.readNetworkEnvironment()
            val result = withContext(Dispatchers.IO) {
                NetworkGuardrailEngine.resolveAndValidateTarget(trimmed, env.gatewayIp)
            }
            when (result) {
                is TargetValidationResult.Rejected -> {
                    _notices.update { it.copy(endpointError = result.reason, endpointMessage = null) }
                }
                is TargetValidationResult.Valid -> {
                    settingsRepository.setCustomHttpLoadEndpoint(trimmed)
                    _notices.update {
                        it.copy(
                            endpointMessage = "Saved private endpoint (${result.resolvedIp})",
                            endpointError = null
                        )
                    }
                }
            }
        }
    }

    fun resetSessionAcknowledgement() {
        sessionSafetyStore.revokeOwnershipAcknowledgement()
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            historyRepository.clearAll()
            _notices.update { it.copy(historyCleared = true) }
        }
    }

    fun dismissNotices() {
        _notices.value = Notices()
    }
}
