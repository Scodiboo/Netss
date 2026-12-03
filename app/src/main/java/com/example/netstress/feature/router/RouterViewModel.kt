package com.example.netstress.feature.router

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netstress.core.model.ChartPoint
import com.example.netstress.core.model.NetworkEnvironment
import com.example.netstress.core.model.TestSeriesPayload
import com.example.netstress.core.model.TestType
import com.example.netstress.data.history.HistoryRepository
import com.example.netstress.data.history.TestRunEntity
import com.example.netstress.data.network.NetworkDiscoveryRepository
import com.example.netstress.data.preferences.NetStressSettings
import com.example.netstress.data.preferences.SettingsRepository
import com.example.netstress.service.RouterTimelineWorker
import com.example.netstress.service.StressTestCoordinator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class RouterUiState(
    val environment: NetworkEnvironment = NetworkEnvironment(),
    val settings: NetStressSettings = NetStressSettings(),
    val routerHistory: List<TestRunEntity> = emptyList(),
    val timelineChart: TestSeriesPayload = TestSeriesPayload(
        xLabel = "Run #",
        yLabel = "Avg RTT (ms)",
        primarySeriesName = "Router Avg RTT (ms)",
        secondarySeriesName = "Jitter (ms)"
    )
)

class RouterViewModel(
    private val discoveryRepository: NetworkDiscoveryRepository,
    private val historyRepository: HistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val coordinator: StressTestCoordinator
) : ViewModel() {

    private val _env = MutableStateFlow(discoveryRepository.readNetworkEnvironment())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val routerRunsFlow = _env.flatMapLatest { env ->
        val gw = env.gatewayIp
        if (gw.isNullOrBlank()) flowOf(emptyList()) else historyRepository.routerRuns(gw)
    }

    val uiState: StateFlow<RouterUiState> = combine(
        _env,
        settingsRepository.settingsFlow,
        routerRunsFlow
    ) { env, settings, runs ->
        val latencyRuns = runs
            .filter {
                it.testType == TestType.ROUTER_TIMELINE.name ||
                    it.testType == TestType.PING.name ||
                    it.testType == TestType.LOAD_LATENCY.name
            }
            .sortedBy { it.timestampMs }
            .takeLast(32)

        val chartPoints = latencyRuns.mapIndexedNotNull { idx, r ->
            val avg = r.avgRttMs ?: return@mapIndexedNotNull null
            ChartPoint(
                x = (idx + 1).toFloat(),
                y = avg,
                ySecondary = r.jitterMs ?: 0f
            )
        }

        RouterUiState(
            environment = env,
            settings = settings,
            routerHistory = runs,
            timelineChart = TestSeriesPayload(
                xLabel = "Check #",
                yLabel = "RTT (ms)",
                ySecondaryLabel = "Jitter (ms)",
                primarySeriesName = "Router Avg RTT (ms)",
                secondarySeriesName = "Jitter (ms)",
                points = chartPoints
            )
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RouterUiState(environment = _env.value)
    )

    fun refreshGateway() {
        _env.value = discoveryRepository.readNetworkEnvironment()
    }

    fun runQuickCapacityCheck() {
        val gw = _env.value.gatewayIp ?: return
        coordinator.startPingTest(
            targetIp = gw,
            targetName = "Router ($gw)",
            isRouter = true,
            count = 10,
            intervalMs = 250L
        )
    }

    fun updateRepeatSchedule(context: Context, enabled: Boolean, intervalMinutes: Int) {
        viewModelScope.launch {
            settingsRepository.setRouterRepeatConfig(enabled, intervalMinutes)
            if (enabled) {
                RouterTimelineWorker.schedule(context.applicationContext, intervalMinutes)
            } else {
                RouterTimelineWorker.cancel(context.applicationContext)
            }
        }
    }
}
