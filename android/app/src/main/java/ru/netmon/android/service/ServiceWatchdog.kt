package ru.netmon.android.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import ru.netmon.android.NetMonApp

/** Периодически проверяет, что foreground-сервис жив, и поднимает его после убийства. */
object ServiceWatchdog {
    private const val ACTION = "ru.netmon.android.action.SERVICE_WATCHDOG"
    private const val REQUEST_CODE = 31
    private const val INTERVAL_MS = 15 * 60_000L

    fun schedule(context: Context) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        manager.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + INTERVAL_MS,
            INTERVAL_MS,
            pending(context),
        )
    }

    fun cancel(context: Context) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        manager.cancel(pending(context))
    }

    private fun pending(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, ServiceWatchdogReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}

class ServiceWatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? NetMonApp ?: return
        if (!MonitorService.isRunning && app.container.controller.settings.value.foregroundService) {
            runCatching { MonitorService.start(context) }
        }
        ServiceWatchdog.schedule(context)
    }
}
