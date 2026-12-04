package ru.example.lessonwidget.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import ru.example.lessonwidget.data.ScheduleRepository
import ru.example.lessonwidget.domain.ScheduleEngine
import java.time.ZonedDateTime

object WidgetUpdater {
    /** Перерисовать все виджеты и поставить следующий будильник. */
    suspend fun updateAll(context: Context) {
        val app = context.applicationContext
        val mgr = AppWidgetManager.getInstance(app)
        val ids = mgr.getAppWidgetIds(ComponentName(app, ScheduleWidgetProvider::class.java))
        if (ids.isEmpty()) {
            ScheduleAlarm.cancel(app)
            return
        }
        val schedule = ScheduleRepository.load(app)
        val now = ZonedDateTime.now()
        val snap = ScheduleEngine.snapshot(schedule, now)
        for (id in ids) {
            val heightDp = mgr.getAppWidgetOptions(id)
                .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
            mgr.updateAppWidget(id, WidgetRenderer.build(app, snap, heightDp))
        }
        ScheduleAlarm.scheduleNext(app, snap, now)
    }
}
