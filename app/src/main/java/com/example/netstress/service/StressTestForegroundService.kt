package com.example.netstress.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.netstress.NetStressApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class StressTestForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_TEST) {
            val app = application as? NetStressApplication
            app?.container?.stressTestCoordinator?.stopActiveTest()
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        createChannelIfNeeded()
        val notification = buildNotification(
            title = "NetStress Running",
            text = "Preparing diagnostic test…"
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        observeLiveTest()
        return START_NOT_STICKY
    }

    private fun observeLiveTest() {
        observerJob?.cancel()
        val coordinator = (application as? NetStressApplication)?.container?.stressTestCoordinator ?: return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        observerJob = serviceScope.launch {
            while (isActive) {
                val state = coordinator.liveState.value
                if (!state.isRunning) {
                    stopForegroundAndSelf()
                    break
                }
                val title = "${state.testType?.displayName ?: "Test"} • ${state.targetIp.ifBlank { "Device" }}"
                val text = "Elapsed ${state.elapsedSeconds}s • ${state.remainingSeconds}s left • ${state.primaryMetric}"
                nm.notify(NOTIFICATION_ID, buildNotification(title, text))
                delay(1000L)
            }
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, StressTestForegroundService::class.java).apply {
                action = ACTION_STOP_TEST
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_radar)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(
                R.drawable.ic_stop_circle,
                getString(R.string.service_action_stop),
                stopIntent
            )
            .build()
    }

    private fun createChannelIfNeeded() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.service_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun stopForegroundAndSelf() {
        observerJob?.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "netstress_active_tests"
        const val NOTIFICATION_ID = 4101
        const val ACTION_STOP_TEST = "com.example.netstress.action.STOP_TEST"

        fun start(context: Context) {
            val intent = Intent(context, StressTestForegroundService::class.java)
            runCatching {
                context.startForegroundService(intent)
            }.onFailure {
                runCatching { context.startService(intent) }
            }
        }
    }
}
