package com.example.netstress.data.telemetry

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import com.example.netstress.core.model.DeviceHealthSnapshot
import java.io.File

class DeviceHealthMonitor(private val context: Context) {

    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private var lastProcCpuMs: Long = Process.getElapsedCpuTime()
    private var lastWallMs: Long = SystemClock.elapsedRealtime()
    private var lastTotalStat: Long = -1L
    private var lastIdleStat: Long = -1L

    fun sample(): DeviceHealthSnapshot {
        val batteryTempC = readBatteryTempC()
        val (thermalCode, thermalLabel) = readThermalStatus()
        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val availRamMb = memInfo.availMem / (1024L * 1024L)
        val ramFreePct = if (memInfo.totalMem > 0L) {
            (memInfo.availMem.toDouble() / memInfo.totalMem.toDouble() * 100.0).toFloat()
        } else 100f
        val ramUsedPct = (100f - ramFreePct).coerceIn(0f, 100f)

        val cpuLoad = readCpuUtilizationPercent()
        val storageFreeMb = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes / (1024L * 1024L)
        }.getOrDefault(0L)

        return DeviceHealthSnapshot(
            batteryTempC = batteryTempC,
            thermalStatus = thermalCode,
            thermalStatusLabel = thermalLabel,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            ramUsedPercent = ramUsedPct,
            ramFreePercent = ramFreePct,
            isLowMemory = memInfo.lowMemory,
            cpuLoadPercent = cpuLoad,
            cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            storageFreeMb = storageFreeMb
        )
    }

    private fun readBatteryTempC(): Float {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        if (tenths > 0) return tenths / 10f

        // Fallback to sysfs thermal zone if battery intent unavailable (e.g., emulator/headless)
        return runCatching {
            val zones = File("/sys/class/thermal").listFiles { file ->
                file.isDirectory && file.name.startsWith("thermal_zone")
            } ?: emptyArray()
            for (zone in zones) {
                val raw = File(zone, "temp").takeIf { it.canRead() }?.readText()?.trim()?.toFloatOrNull()
                if (raw != null && raw > 0f) {
                    return@runCatching if (raw > 1000f) raw / 1000f else raw
                }
            }
            28.0f
        }.getOrDefault(28.0f)
    }

    private fun readThermalStatus(): Pair<Int, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            val status = powerManager.currentThermalStatus
            val label = when (status) {
                PowerManager.THERMAL_STATUS_NONE -> "Nominal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
                else -> "Unknown"
            }
            return status to label
        }
        return 0 to "Nominal"
    }

    private fun readCpuUtilizationPercent(): Float {
        // Attempt /proc/stat first (accessible on some kernels / API < 26)
        val sysCpu = readProcStatCpu()
        if (sysCpu != null) return sysCpu

        // Honest Android 8+ process CPU utilization across available cores
        val nowWall = SystemClock.elapsedRealtime()
        val nowProc = Process.getElapsedCpuTime()
        val wallDelta = (nowWall - lastWallMs).coerceAtLeast(1L)
        val procDelta = (nowProc - lastProcCpuMs).coerceAtLeast(0L)
        lastWallMs = nowWall
        lastProcCpuMs = nowProc

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return ((procDelta.toDouble() / (wallDelta * cores).toDouble()) * 100.0)
            .toFloat()
            .coerceIn(0f, 100f)
    }

    private fun readProcStatCpu(): Float? {
        return runCatching {
            val statFile = File("/proc/stat")
            if (!statFile.canRead()) return null
            val firstLine = statFile.bufferedReader().use { it.readLine() } ?: return null
            if (!firstLine.startsWith("cpu ")) return null
            val parts = firstLine.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return null
            val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
            val total = parts.sum()
            val prevTotal = lastTotalStat
            val prevIdle = lastIdleStat
            lastTotalStat = total
            lastIdleStat = idle
            if (prevTotal < 0L || total <= prevTotal) return null
            val totalDelta = (total - prevTotal).toDouble()
            val idleDelta = (idle - prevIdle).coerceAtLeast(0L).toDouble()
            (((totalDelta - idleDelta) / totalDelta) * 100.0).toFloat().coerceIn(0f, 100f)
        }.getOrNull()
    }
}
