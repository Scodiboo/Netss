package com.example.netstress.feature.selfstress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netstress.core.model.DeviceHealthSnapshot
import com.example.netstress.core.model.LiveTestState
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.core.safety.SessionSafetyStore
import com.example.netstress.data.preferences.NetStressSettings
import com.example.netstress.data.preferences.SettingsRepository
import com.example.netstress.data.telemetry.DeviceHealthMonitor
import com.example.netstress.service.StressTestCoordinator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class SelfStressUiState(
    val health: DeviceHealthSnapshot = DeviceHealthSnapshot(),
    val settings: NetStressSettings = NetStressSettings(),
    val liveState: LiveTestState = LiveTestState(),
    val cpuEnabled: Boolean = true,
    val ramEnabled: Boolean = true,
    val storageEnabled: Boolean = false,
    val cpuThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
    val durationSec: Int = 30,
    val showOwnershipDialog: Boolean = false
)

class SelfStressViewModel(
    private val healthMonitor: DeviceHealthMonitor,
    private val sessionSafetyStore: SessionSafetyStore,
    settingsRepository: SettingsRepository,
    private val coordinator: StressTestCoordinator
) : ViewModel() {

    private val _health = MutableStateFlow(healthMonitor.sample())
    private val _config = MutableStateFlow(Config())

    private data class Config(
        val cpuEnabled: Boolean = true,
        val ramEnabled: Boolean = true,
        val storageEnabled: Boolean = false,
        val cpuThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
        val durationSec: Int = 30,
        val showOwnershipDialog: Boolean = false
    )

    val uiState: StateFlow<SelfStressUiState> = combine(
        _health,
        settingsRepository.settingsFlow,
        coordinator.liveState,
        _config
    ) { health, settings, live, cfg ->
        SelfStressUiState(
            health = health,
            settings = settings,
            liveState = live,
            cpuEnabled = cfg.cpuEnabled,
            ramEnabled = cfg.ramEnabled,
            storageEnabled = cfg.storageEnabled,
            cpuThreads = cfg.cpuThreads,
            durationSec = cfg.durationSec,
            showOwnershipDialog = cfg.showOwnershipDialog
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SelfStressUiState(health = _health.value)
    )

    init {
        viewModelScope.launch {
            while (isActive) {
                _health.value = healthMonitor.sample()
                delay(1000L)
            }
        }
    }

    fun setCpuEnabled(enabled: Boolean) = _config.update { it.copy(cpuEnabled = enabled) }
    fun setRamEnabled(enabled: Boolean) = _config.update { it.copy(ramEnabled = enabled) }
    fun setStorageEnabled(enabled: Boolean) = _config.update { it.copy(storageEnabled = enabled) }
    fun setCpuThreads(threads: Int) = _config.update {
        it.copy(cpuThreads = threads.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
    }
    fun setDurationSec(sec: Int) = _config.update {
        it.copy(durationSec = NetworkGuardrailEngine.clampStressDurationSeconds(sec))
    }

    fun requestStart() {
        if (!sessionSafetyStore.ownershipAcknowledged.value) {
            _config.update { it.copy(showOwnershipDialog = true) }
            return
        }
        startNow()
    }

    fun confirmOwnershipAndStart() {
        sessionSafetyStore.acknowledgeOwnership()
        _config.update { it.copy(showOwnershipDialog = false) }
        startNow()
    }

    fun dismissDialog() = _config.update { it.copy(showOwnershipDialog = false) }

    fun stopTest() = coordinator.stopActiveTest()
    fun clearResult() = coordinator.clearLastResult()

    private fun startNow() {
        val cfg = _config.value
        coordinator.startSelfStressTest(
            cpuEnabled = cfg.cpuEnabled,
            ramEnabled = cfg.ramEnabled,
            storageEnabled = cfg.storageEnabled,
            cpuThreads = cfg.cpuThreads,
            durationSec = cfg.durationSec
        )
    }
}
