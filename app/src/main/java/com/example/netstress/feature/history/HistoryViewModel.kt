package com.example.netstress.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netstress.core.model.TestSeriesPayload
import com.example.netstress.core.model.TestType
import com.example.netstress.data.history.HistoryRepository
import com.example.netstress.data.history.TestRunEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HistoryFilter(val label: String) {
    ALL("All"),
    ROUTER("Router"),
    PING("Ping"),
    BUFFERBLOAT("Bufferbloat"),
    THROUGHPUT("Throughput"),
    FLOOD("Flood"),
    SELF_STRESS("Self-Stress")
}

data class HistoryUiState(
    val filter: HistoryFilter = HistoryFilter.ALL,
    val runs: List<TestRunEntity> = emptyList(),
    val totalCount: Int = 0
)

class HistoryViewModel(
    private val historyRepository: HistoryRepository
) : ViewModel() {

    private val _filter = MutableStateFlow(HistoryFilter.ALL)

    val uiState: StateFlow<HistoryUiState> = combine(
        historyRepository.allRuns,
        _filter
    ) { all, filter ->
        val filtered = when (filter) {
            HistoryFilter.ALL -> all
            HistoryFilter.ROUTER -> all.filter { it.isRouter }
            HistoryFilter.PING -> all.filter { it.testType == TestType.PING.name || it.testType == TestType.ROUTER_TIMELINE.name }
            HistoryFilter.BUFFERBLOAT -> all.filter { it.testType == TestType.LOAD_LATENCY.name }
            HistoryFilter.THROUGHPUT -> all.filter { it.testType == TestType.THROUGHPUT_RAMP.name }
            HistoryFilter.FLOOD -> all.filter { it.testType == TestType.FLOOD_PING.name || it.testType == TestType.CONNECTION_FLOOD.name }
            HistoryFilter.SELF_STRESS -> all.filter { it.testType == TestType.SELF_STRESS.name }
        }
        HistoryUiState(filter = filter, runs = filtered, totalCount = all.size)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HistoryUiState()
    )

    fun setFilter(filter: HistoryFilter) {
        _filter.value = filter
    }

    fun observeRun(id: Long): Flow<TestRunEntity?> = historyRepository.observeRun(id)

    fun decodeSeries(seriesJson: String): TestSeriesPayload = historyRepository.decodeSeries(seriesJson)

    fun buildCsv(runs: List<TestRunEntity>): String = historyRepository.exportToCsv(runs)

    fun buildJson(runs: List<TestRunEntity>): String = historyRepository.exportToJson(runs)

    fun deleteRun(id: Long) {
        viewModelScope.launch {
            historyRepository.deleteRun(id)
        }
    }
}
