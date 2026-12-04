package ru.netmon.android.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.ComponentName
import ru.netmon.android.NetMonApp
import ru.netmon.android.service.MonitorService
import ru.netmon.android.service.ServiceWatchdog

/** После перезагрузки возвращает тик виджета и foreground-мониторинг. */
class WidgetBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, StatusClockWidget::class.java))
        if (ids.isNotEmpty()) WidgetTickScheduler.schedule(context)

        val app = context.applicationContext as? NetMonApp ?: return
        if (app.container.controller.settings.value.foregroundService) {
            runCatching { MonitorService.start(context) }
            ServiceWatchdog.schedule(context)
        }
    }
}
