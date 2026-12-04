package ru.netmon.android.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.netmon.android.NetMonApp
import ru.netmon.android.monitor.MonitorController
import ru.netmon.android.widget.StatusClockWidget
import ru.netmon.android.widget.WeatherAnimation
import ru.netmon.android.widget.WeatherRepository
import ru.netmon.core.Snapshot
import ru.netmon.core.UserSettings

/**
 * Foreground-сервис мониторинга (Android 8+):
 *  * постоянное уведомление «Мониторинг сети» с текущим статусом;
 *  * периодические проверки с интервалом из настроек (минимум 15 с);
 *  * системное уведомление при переходе сервиса в blocked/down (notify_on).
 *
 * Никакого WorkManager: для коротких интервалов используем корутину + delay,
 * как требует ТЗ.
 */
class MonitorService : Service() {

    private lateinit var controller: MonitorController
    private lateinit var notifications: Notifications
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null
    private var weatherAnimJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        controller = (application as NetMonApp).container.controller
        notifications = Notifications(this, (application as NetMonApp).container.config)
        isRunning = true
        ServiceWatchdog.schedule(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                loopJob?.cancel()
                ServiceWatchdog.cancel(this)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_NOTIFICATION -> {
                ensureForeground()
                notifications.notifyStatus(controller.snapshot.value)
                return START_STICKY
            }
            ACTION_CHECK_NOW -> {
                ensureForeground()
                scope.launch { runRoundAndPublish() }
                startLoop()
                return START_STICKY
            }
        }
        ensureForeground()
        startLoop()
        return START_STICKY
    }

    private fun ensureForeground() {
        notifications.ensureStatusChannel()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            Notifications.STATUS_NOTIFICATION_ID,
            notifications.statusNotification(controller.snapshot.value),
            type,
        )
    }

    private fun startLoop() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (isActive) {
                runRoundAndPublish()
                val interval = controller.settings.value.intervalSec
                    .coerceAtLeast(UserSettings.MIN_INTERVAL_SEC)
                delay(interval * 1000L)
            }
        }
    }

    private suspend fun runRoundAndPublish() {
        val snapshot = controller.refresh() ?: return
        notifications.notifyStatus(snapshot)
        StatusClockWidget.updateAll(this, snapshot)
        startWeatherAnimationIfNeeded()
    }

    private fun startWeatherAnimationIfNeeded() {
        if (weatherAnimJob?.isActive == true) return
        weatherAnimJob = scope.launch {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            while (isActive) {
                val code = WeatherRepository.cached?.weatherCode ?: break
                val animation = WeatherAnimation.kindFor(code) ?: break
                if (power.isInteractive) {
                    StatusClockWidget.advanceWeatherFrame(this@MonitorService)
                }
                delay(animation.delayMs)
            }
        }
    }

    override fun onDestroy() {
        weatherAnimJob?.cancel()
        loopJob?.cancel()
        scope.cancel()
        isRunning = false
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "ru.netmon.android.action.START"
        const val ACTION_STOP = "ru.netmon.android.action.STOP"
        const val ACTION_CHECK_NOW = "ru.netmon.android.action.CHECK_NOW"
        const val ACTION_REFRESH_NOTIFICATION = "ru.netmon.android.action.REFRESH_NOTIFICATION"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, MonitorService::class.java).setAction(ACTION_START),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorService::class.java))
        }

        /** Перерисовать постоянное уведомление после смены канала. */
        fun refreshNotification(context: Context) {
            if (!isRunning) return
            ContextCompat.startForegroundService(
                context,
                Intent(context, MonitorService::class.java).setAction(ACTION_REFRESH_NOTIFICATION),
            )
        }

        fun checkNow(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, MonitorService::class.java).setAction(ACTION_CHECK_NOW),
            )
        }
    }
}
