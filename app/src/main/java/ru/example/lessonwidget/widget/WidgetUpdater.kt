package ru.example.lessonwidget.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import ru.example.lessonwidget.data.AppearanceRepository
import ru.example.lessonwidget.data.ScheduleRepository
import ru.example.lessonwidget.domain.ScheduleEngine
import ru.example.lessonwidget.notify.ReminderScheduler
import java.time.ZonedDateTime

object WidgetUpdater {
    /**
     * Перерисовать все виджеты и поставить следующий тик.
     * @param rescheduleReminders пересоздать будильники уведомлений (не нужно на минутных тиках).
     */
    suspend fun updateAll(context: Context, rescheduleReminders: Boolean = true) {
        val app = context.applicationContext
        val schedule = ScheduleRepository.load(app)
        val now = ZonedDateTime.now()

        // Напоминания работают и без виджета на экране.
        if (rescheduleReminders) ReminderScheduler.reschedule(app, schedule, now)

        val mgr = AppWidgetManager.getInstance(app)
        val ids = mgr.getAppWidgetIds(ComponentName(app, ScheduleWidgetProvider::class.java))
        if (ids.isEmpty()) {
            ScheduleAlarm.cancel(app)
            return
        }
        val appearance = AppearanceRepository.load(app)
        val snap = ScheduleEngine.snapshot(schedule, now)
        for (id in ids) {
            val o = mgr.getAppWidgetOptions(id)
            val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
            val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            mgr.updateAppWidget(id, WidgetRenderer.build(app, snap, w, h, appearance))
        }
        ScheduleAlarm.scheduleNext(app, snap, now)
    }
}
