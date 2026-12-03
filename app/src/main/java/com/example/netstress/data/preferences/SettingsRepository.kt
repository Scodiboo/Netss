package com.example.netstress.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.netstress.core.safety.NetworkGuardrailEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "netstress_settings")

data class NetStressSettings(
    val defaultStressDurationSec: Int = NetworkGuardrailEngine.DEFAULT_STRESS_DURATION_SEC,
    val defaultFloodDurationSec: Int = NetworkGuardrailEngine.DEFAULT_FLOOD_DURATION_SEC,
    val maxTempCutoffC: Float = NetworkGuardrailEngine.DEFAULT_MAX_TEMP_C,
    val wifiOnlyForFlood: Boolean = true,
    val defaultIperfPort: Int = 5201,
    val customHttpLoadEndpoint: String = "",
    val routerRepeatEnabled: Boolean = false,
    val routerRepeatIntervalMin: Int = 15
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val STRESS_DURATION = intPreferencesKey("stress_duration_sec")
        val FLOOD_DURATION = intPreferencesKey("flood_duration_sec")
        val MAX_TEMP_C = floatPreferencesKey("max_temp_c")
        val WIFI_ONLY_FLOOD = booleanPreferencesKey("wifi_only_flood")
        val IPERF_PORT = intPreferencesKey("iperf_port")
        val HTTP_LOAD_ENDPOINT = stringPreferencesKey("http_load_endpoint")
        val ROUTER_REPEAT_ENABLED = booleanPreferencesKey("router_repeat_enabled")
        val ROUTER_REPEAT_INTERVAL_MIN = intPreferencesKey("router_repeat_interval_min")
    }

    val settingsFlow: Flow<NetStressSettings> = context.settingsDataStore.data.map { prefs ->
        NetStressSettings(
            defaultStressDurationSec = NetworkGuardrailEngine.clampStressDurationSeconds(
                prefs[Keys.STRESS_DURATION] ?: NetworkGuardrailEngine.DEFAULT_STRESS_DURATION_SEC
            ),
            defaultFloodDurationSec = NetworkGuardrailEngine.clampFloodDurationSeconds(
                prefs[Keys.FLOOD_DURATION] ?: NetworkGuardrailEngine.DEFAULT_FLOOD_DURATION_SEC
            ),
            maxTempCutoffC = (prefs[Keys.MAX_TEMP_C] ?: NetworkGuardrailEngine.DEFAULT_MAX_TEMP_C)
                .coerceIn(38f, NetworkGuardrailEngine.HARD_MAX_TEMP_C),
            wifiOnlyForFlood = prefs[Keys.WIFI_ONLY_FLOOD] ?: true,
            defaultIperfPort = (prefs[Keys.IPERF_PORT] ?: 5201).coerceIn(1, 65535),
            customHttpLoadEndpoint = prefs[Keys.HTTP_LOAD_ENDPOINT] ?: "",
            routerRepeatEnabled = prefs[Keys.ROUTER_REPEAT_ENABLED] ?: false,
            routerRepeatIntervalMin = (prefs[Keys.ROUTER_REPEAT_INTERVAL_MIN] ?: 15).coerceIn(5, 120)
        )
    }

    suspend fun setStressDuration(seconds: Int) {
        context.settingsDataStore.edit {
            it[Keys.STRESS_DURATION] = NetworkGuardrailEngine.clampStressDurationSeconds(seconds)
        }
    }

    suspend fun setFloodDuration(seconds: Int) {
        context.settingsDataStore.edit {
            it[Keys.FLOOD_DURATION] = NetworkGuardrailEngine.clampFloodDurationSeconds(seconds)
        }
    }

    suspend fun setMaxTempCutoff(tempC: Float) {
        context.settingsDataStore.edit {
            it[Keys.MAX_TEMP_C] = tempC.coerceIn(38f, NetworkGuardrailEngine.HARD_MAX_TEMP_C)
        }
    }

    suspend fun setWifiOnlyForFlood(wifiOnly: Boolean) {
        context.settingsDataStore.edit {
            it[Keys.WIFI_ONLY_FLOOD] = wifiOnly
        }
    }

    suspend fun setDefaultIperfPort(port: Int) {
        context.settingsDataStore.edit {
            it[Keys.IPERF_PORT] = port.coerceIn(1, 65535)
        }
    }

    suspend fun setCustomHttpLoadEndpoint(url: String) {
        context.settingsDataStore.edit {
            it[Keys.HTTP_LOAD_ENDPOINT] = url.trim()
        }
    }

    suspend fun setRouterRepeatConfig(enabled: Boolean, intervalMinutes: Int) {
        context.settingsDataStore.edit {
            it[Keys.ROUTER_REPEAT_ENABLED] = enabled
            it[Keys.ROUTER_REPEAT_INTERVAL_MIN] = intervalMinutes.coerceIn(5, 120)
        }
    }
}
