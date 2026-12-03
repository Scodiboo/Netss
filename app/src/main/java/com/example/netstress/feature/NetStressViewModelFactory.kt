package com.example.netstress.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.netstress.AppContainer
import com.example.netstress.feature.device.DeviceTestViewModel
import com.example.netstress.feature.history.HistoryViewModel
import com.example.netstress.feature.router.RouterViewModel
import com.example.netstress.feature.scan.ScanViewModel
import com.example.netstress.feature.selfstress.SelfStressViewModel
import com.example.netstress.feature.settings.SettingsViewModel

class NetStressViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(ScanViewModel::class.java) -> ScanViewModel(
                discoveryRepository = container.networkDiscoveryRepository,
                sessionSafetyStore = container.sessionSafetyStore
            ) as T
            modelClass.isAssignableFrom(DeviceTestViewModel::class.java) -> DeviceTestViewModel(
                discoveryRepository = container.networkDiscoveryRepository,
                sessionSafetyStore = container.sessionSafetyStore,
                settingsRepository = container.settingsRepository,
                coordinator = container.stressTestCoordinator
            ) as T
            modelClass.isAssignableFrom(RouterViewModel::class.java) -> RouterViewModel(
                discoveryRepository = container.networkDiscoveryRepository,
                historyRepository = container.historyRepository,
                settingsRepository = container.settingsRepository,
                coordinator = container.stressTestCoordinator
            ) as T
            modelClass.isAssignableFrom(SelfStressViewModel::class.java) -> SelfStressViewModel(
                healthMonitor = container.deviceHealthMonitor,
                sessionSafetyStore = container.sessionSafetyStore,
                settingsRepository = container.settingsRepository,
                coordinator = container.stressTestCoordinator
            ) as T
            modelClass.isAssignableFrom(HistoryViewModel::class.java) -> HistoryViewModel(
                historyRepository = container.historyRepository
            ) as T
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(
                settingsRepository = container.settingsRepository,
                sessionSafetyStore = container.sessionSafetyStore,
                historyRepository = container.historyRepository,
                discoveryRepository = container.networkDiscoveryRepository
            ) as T
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
