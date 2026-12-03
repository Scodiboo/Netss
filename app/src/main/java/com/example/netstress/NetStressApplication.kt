package com.example.netstress

import android.app.Application
import com.example.netstress.core.safety.SessionSafetyStore
import com.example.netstress.data.history.HistoryRepository
import com.example.netstress.data.history.NetStressDatabase
import com.example.netstress.data.network.NetworkDiscoveryRepository
import com.example.netstress.data.preferences.SettingsRepository
import com.example.netstress.data.telemetry.DeviceHealthMonitor
import com.example.netstress.service.StressTestCoordinator

class AppContainer(application: Application) {
    val sessionSafetyStore = SessionSafetyStore()
    val settingsRepository = SettingsRepository(application)
    val database = NetStressDatabase.create(application)
    val historyRepository = HistoryRepository(database.testRunDao())
    val deviceHealthMonitor = DeviceHealthMonitor(application)
    val networkDiscoveryRepository = NetworkDiscoveryRepository(application, sessionSafetyStore)
    val stressTestCoordinator = StressTestCoordinator(
        context = application,
        networkDiscovery = networkDiscoveryRepository,
        healthMonitor = deviceHealthMonitor,
        historyRepository = historyRepository,
        sessionSafetyStore = sessionSafetyStore,
        settingsRepository = settingsRepository
    )
}

class NetStressApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
