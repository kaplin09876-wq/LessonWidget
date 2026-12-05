package ru.example.lessonwidget.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import ru.example.lessonwidget.domain.Schedule
import ru.example.lessonwidget.domain.ScheduleEngine
import java.time.Instant
import java.time.ZonedDateTime

/**
 * Ставит по одному точному будильнику на каждый неотменённый урок СЕГОДНЯШНЕГО дня:
 * время = начало урока − 2 минуты. Плюс будильник «ночной пересчёт» в 00:00:05 по поясу расписания,
 * чтобы напоминания на новый день появлялись даже без виджета и без открытия приложения.
 */
object ReminderScheduler {
    const val ACTION_REMIND = "ru.example.lessonwidget.action.REMIND"
    const val ACTION_ROLLOVER = "ru.example.lessonwidget.action.ROLLOVER"
    const val EXTRA_SUBJECT = "subject"
    const val EXTRA_ROOM = "room"
    const val EXTRA_ID = "id"

    private const val LEAD_SECONDS = 2 * 60L
    private const val MAX_REMINDERS = 24
    private const val REQ_BASE = 1000
    private const val REQ_ROLLOVER = 999

    fun reschedule(ctx: Context, schedule: Schedule?, now: ZonedDateTime) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        cancelAll(ctx, am)
        if (schedule == null) return

        val zone = schedule.zone
        val today = now.withZoneSameInstant(zone).toLocalDate()
        val nowInstant = now.toInstant()
        var index = 0
        for (lesson in ScheduleEngine.snapshot(schedule, now).lessons) {
            if (lesson.cancelled || index >= MAX_REMINDERS) continue
            val at = today.atTime(lesson.start).atZone(zone).toInstant().minusSeconds(LEAD_SECONDS)
            if (!at.isAfter(nowInstant)) continue // уже поздно
            val intent = Intent(ctx, ReminderReceiver::class.java)
                .setAction(ACTION_REMIND)
                .putExtra(EXTRA_SUBJECT, lesson.title)
                .putExtra(EXTRA_ROOM, lesson.room)
                .putExtra(EXTRA_ID, index)
            setExact(am, at, PendingIntent.getBroadcast(
                ctx, REQ_BASE + index, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ))
            index++
        }

        val rollover = today.plusDays(1).atStartOfDay(zone).toInstant().plusSeconds(5)
        val rolloverIntent = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_ROLLOVER)
        setExact(am, rollover, PendingIntent.getBroadcast(
            ctx, REQ_ROLLOVER, rolloverIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ))
    }

    private fun cancelAll(ctx: Context, am: AlarmManager) {
        for (code in REQ_ROLLOVER until REQ_BASE + MAX_REMINDERS) {
            val action = if (code == REQ_ROLLOVER) ACTION_ROLLOVER else ACTION_REMIND
            val intent = Intent(ctx, ReminderReceiver::class.java).setAction(action)
            PendingIntent.getBroadcast(ctx, code, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                ?.let { am.cancel(it); it.cancel() }
        }
    }

    private fun setExact(am: AlarmManager, at: Instant, pi: PendingIntent) {
        val ms = at.toEpochMilli()
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        }
    }
}
