package com.example.netstress.feature.device

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netstress.core.model.LiveTestState
import com.example.netstress.core.model.NetworkEnvironment
import com.example.netstress.core.model.TestType
import com.example.netstress.core.safety.NetworkGuardrailEngine
import com.example.netstress.core.safety.SessionSafetyStore
import com.example.netstress.core.safety.TargetValidationResult
import com.example.netstress.data.network.NetworkDiscoveryRepository
import com.example.netstress.data.preferences.NetStressSettings
import com.example.netstress.data.preferences.SettingsRepository
import com.example.netstress.service.StressTestCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface PendingStressAction {
    data class RunLoadLatency(val useHttp: Boolean, val httpUrl: String, val port: Int, val durationSec: Int) : PendingStressAction
    data class RunThroughputRamp(val useHttp: Boolean, val httpUrl: String, val port: Int, val durationSec: Int) : PendingStressAction
    data class RunFloodPing(val pps: Int, val durationSec: Int) : PendingStressAction
    data class RunConnectionFlood(val port: Int, val maxSockets: Int, val durationSec: Int) : PendingStressAction
}

data class DeviceLabUiState(
    val environment: NetworkEnvironment = NetworkEnvironment(),
    val settings: NetStressSettings = NetStressSettings(),
    val ownershipAcknowledged: Boolean = false,
    val liveState: LiveTestState = LiveTestState(),
    val showOwnershipDialog: Boolean = false,
    val showFloodWarningDialog: Boolean = false,
    val pendingAction: PendingStressAction? = null,
    val endpointValidationError: String? = null
)

class DeviceTestViewModel(
    private val discoveryRepository: NetworkDiscoveryRepository,
    private val sessionSafetyStore: SessionSafetyStore,
    settingsRepository: SettingsRepository,
    private val coordinator: StressTestCoordinator
) : ViewModel() {

    private val _env = MutableStateFlow(discoveryRepository.readNetworkEnvironment())
    private val _dialogState = MutableStateFlow(DialogMeta())

    private data class DialogMeta(
        val showOwnership: Boolean = false,
        val showFloodWarning: Boolean = false,
        val pending: PendingStressAction? = null,
        val endpointError: String? = null
    )

    val uiState: StateFlow<DeviceLabUiState> = combine(
        _env,
        settingsRepository.settingsFlow,
        sessionSafetyStore.ownershipAcknowledged,
        coordinator.liveState,
        _dialogState
    ) { env, settings, ack, live, dialog ->
        DeviceLabUiState(
            environment = env,
            settings = settings,
            ownershipAcknowledged = ack,
            liveState = live,
            showOwnershipDialog = dialog.showOwnership,
            showFloodWarningDialog = dialog.showFloodWarning,
            pendingAction = dialog.pending,
            endpointValidationError = dialog.endpointError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DeviceLabUiState(environment = _env.value)
    )

    fun refreshEnvironment() {
        _env.value = discoveryRepository.readNetworkEnvironment()
    }

    fun runPing(targetIp: String, targetName: String, isRouter: Boolean, count: Int) {
        sessionSafetyStore.registerManualTarget(targetIp, _env.value.gatewayIp)
        coordinator.startPingTest(targetIp, targetName, isRouter, count)
    }

    fun requestStressAction(
        targetIp: String,
        targetName: String,
        isRouter: Boolean,
        action: PendingStressAction
    ) {
        viewModelScope.launch {
            _dialogState.update { it.copy(endpointError = null) }
            val env = discoveryRepository.readNetworkEnvironment()
            _env.value = env

            // Validate custom HTTP endpoint if used
            val httpUrl = when (action) {
                is PendingStressAction.RunLoadLatency -> if (action.useHttp) action.httpUrl else null
                is PendingStressAction.RunThroughputRamp -> if (action.useHttp) action.httpUrl else null
                else -> null
            }
            if (httpUrl != null) {
                val res = withContext(Dispatchers.IO) {
                    NetworkGuardrailEngine.resolveAndValidateTarget(httpUrl, env.gatewayIp)
                }
                if (res is TargetValidationResult.Rejected) {
                    _dialogState.update { it.copy(endpointError = res.reason) }
                    return@launch
                }
            }

            if (!sessionSafetyStore.ownershipAcknowledged.value) {
                _dialogState.update {
                    it.copy(showOwnership = true, showFloodWarning = false, pending = action)
                }
                return@launch
            }

            if (action is PendingStressAction.RunFloodPing || action is PendingStressAction.RunConnectionFlood) {
                _dialogState.update {
                    it.copy(showOwnership = false, showFloodWarning = true, pending = action)
                }
                return@launch
            }

            executeAction(targetIp, targetName, isRouter, action)
        }
    }

    fun onOwnershipConfirmed(targetIp: String, targetName: String, isRouter: Boolean) {
        sessionSafetyStore.acknowledgeOwnership()
        val pending = _dialogState.value.pending
        if (pending is PendingStressAction.RunFloodPing || pending is PendingStressAction.RunConnectionFlood) {
            _dialogState.update { it.copy(showOwnership = false, showFloodWarning = true) }
        } else {
            _dialogState.update { it.copy(showOwnership = false, pending = null) }
            if (pending != null) executeAction(targetIp, targetName, isRouter, pending)
        }
    }

    fun onFloodWarningConfirmed(targetIp: String, targetName: String, isRouter: Boolean) {
        val pending = _dialogState.value.pending
        _dialogState.update { it.copy(showFloodWarning = false, pending = null) }
        if (pending != null) executeAction(targetIp, targetName, isRouter, pending)
    }

    fun dismissDialogs() {
        _dialogState.update { it.copy(showOwnership = false, showFloodWarning = false, pending = null) }
    }

    fun stopTest() = coordinator.stopActiveTest()

    fun clearResult() = coordinator.clearLastResult()

    private fun executeAction(
        targetIp: String,
        targetName: String,
        isRouter: Boolean,
        action: PendingStressAction
    ) {
        sessionSafetyStore.registerManualTarget(targetIp, _env.value.gatewayIp)
        when (action) {
            is PendingStressAction.RunLoadLatency -> coordinator.startLoadLatencyTest(
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                durationSec = action.durationSec,
                iperfPort = action.port,
                httpEndpoint = action.httpUrl,
                useHttpEndpoint = action.useHttp
            )
            is PendingStressAction.RunThroughputRamp -> coordinator.startThroughputRampTest(
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                totalDurationSec = action.durationSec,
                iperfPort = action.port,
                httpEndpoint = action.httpUrl,
                useHttpEndpoint = action.useHttp
            )
            is PendingStressAction.RunFloodPing -> coordinator.startFloodPingTest(
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                targetPps = action.pps,
                durationSec = action.durationSec
            )
            is PendingStressAction.RunConnectionFlood -> coordinator.startConnectionFloodTest(
                targetIp = targetIp,
                targetName = targetName,
                isRouter = isRouter,
                port = action.port,
                maxSockets = action.maxSockets,
                durationSec = action.durationSec
            )
        }
    }
}
