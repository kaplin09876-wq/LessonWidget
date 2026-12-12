package ru.example.lessonwidget.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

open class ScheduleWidgetProvider : AppWidgetProvider() {

    /** Системное обновление, кнопка «Применить» в приложении (ACTION_APPWIDGET_UPDATE), добавление виджета. */
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        refresh(context, rescheduleReminders = true)
    }

    /** Пользователь изменил размер виджета → другой layout; напоминания трогать не нужно. */
    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle,
    ) {
        refresh(context, rescheduleReminders = false)
    }

    /** Удалён последний виджет ЭТОГО типа; будильник отменяется в updateAll, только если нет виджетов и другого типа. */
    override fun onDisabled(context: Context) {
        refresh(context, rescheduleReminders = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            // минутный тик: напоминания уже стоят
            ScheduleAlarm.ACTION_TICK -> refresh(context, rescheduleReminders = false)
            // перезагрузка, смена времени/пояса/даты, обновление приложения → всё пересоздать
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> refresh(context, rescheduleReminders = true)
        }
    }

    protected fun refresh(context: Context, rescheduleReminders: Boolean) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                WidgetUpdater.updateAll(context, rescheduleReminders)
            } finally {
                pending.finish()
            }
        }
    }
}
