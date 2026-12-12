package ru.example.lessonwidget.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import ru.example.lessonwidget.data.AppearanceRepository
import ru.example.lessonwidget.data.ScheduleRepository
import ru.example.lessonwidget.domain.ScheduleEngine
import ru.example.lessonwidget.notify.ReminderScheduler
import java.time.ZonedDateTime

object WidgetUpdater {
    /** Все типы виджетов приложения. */
    val providers: List<Class<out ScheduleWidgetProvider>> =
        listOf(ScheduleWidgetProvider::class.java, ScheduleWidgetLargeProvider::class.java)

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
        val ids = providers.flatMap { mgr.getAppWidgetIds(ComponentName(app, it)).toList() }
        if (ids.isEmpty()) {
            ScheduleAlarm.cancel(app)
            return
        }
        val appearance = AppearanceRepository.load(app)
        val snap = ScheduleEngine.snapshot(schedule, now)
        // Фактический размер виджета: в портрете это (MIN_WIDTH × MAX_HEIGHT), в ландшафте (MAX_WIDTH × MIN_HEIGHT).
        // Раньше всегда брался MIN_HEIGHT — в портрете он заметно меньше реальной высоты, из-за чего
        // плотность списка подбиралась «с запасом» и сверху/снизу оставалась пустота.
        val portrait = app.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        for (id in ids) {
            val o = mgr.getAppWidgetOptions(id)
            val w = o.getInt(
                if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,
                250,
            )
            val h = o.getInt(
                if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
                110,
            )
            mgr.updateAppWidget(id, WidgetRenderer.build(app, snap, w, h, appearance))
        }
        ScheduleAlarm.scheduleNext(app, snap, now)
    }
}
