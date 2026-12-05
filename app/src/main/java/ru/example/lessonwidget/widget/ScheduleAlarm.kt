package ru.example.lessonwidget.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import ru.example.lessonwidget.domain.Snapshot
import ru.example.lessonwidget.domain.State
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Одна «самоперезаводящаяся» будильная заявка:
 *  - идёт урок / перемена / до школы → следующий тик на ближайшей границе минуты ИЛИ на границе урока;
 *  - иначе (выходной, после школы…) → только на ближайшей границе (начало урока / полночь).
 * Тип RTC (не WAKEUP): не будит телефон ради виджета, при пробуждении сработает сразу.
 */
object ScheduleAlarm {
    const val ACTION_TICK = "ru.example.lessonwidget.action.TICK"

    private fun pi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0,
        Intent(ctx, ScheduleWidgetProvider::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun cancel(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pi(ctx))
    }

    fun scheduleNext(ctx: Context, snap: Snapshot, now: ZonedDateTime) {
        val nextMinute = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1).toInstant()
        val ticking = snap.state is State.InLesson ||
            snap.state is State.InBreak ||
            snap.state is State.BeforeSchool
        var at = if (ticking) minOf(nextMinute, snap.nextBoundary) else snap.nextBoundary
        val floor = now.toInstant().plusSeconds(1)
        if (at.isBefore(floor)) at = floor
        set(ctx, at)
    }

    private fun set(ctx: Context, at: Instant) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val ms = at.toEpochMilli()
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC, ms, pi(ctx))
            else am.setAndAllowWhileIdle(AlarmManager.RTC, ms, pi(ctx))
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC, ms, pi(ctx))
        }
    }
}
