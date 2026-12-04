package ru.example.lessonwidget.domain

import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

sealed interface State {
    data object NoSchedule : State
    data object DayOff : State
    data object EmptyDay : State
    data object AfterSchool : State
    data class BeforeSchool(val first: Lesson, val untilSec: Long) : State
    data class InLesson(val lesson: Lesson, val elapsedSec: Long, val totalSec: Long, val next: Lesson?) : State
    data class InBreak(val next: Lesson, val remainingSec: Long, val totalSec: Long) : State
}

/**
 * @param lessons все уроки дня (включая отменённые) — для списка
 * @param currentIndex индекс идущего урока в [lessons] или -1
 * @param nextBoundary ближайший момент, когда состояние сменится (начало/конец урока или полночь)
 */
data class Snapshot(
    val state: State,
    val lessons: List<Lesson>,
    val currentIndex: Int,
    val nextBoundary: Instant,
)

/** Чистая функция «расписание + время → состояние». Без Android-зависимостей, легко тестируется. */
object ScheduleEngine {

    fun snapshot(schedule: Schedule?, nowAny: ZonedDateTime): Snapshot {
        if (schedule == null || schedule.isEmpty) {
            return Snapshot(State.NoSchedule, emptyList(), -1, nowAny.toInstant().plusSeconds(1800))
        }
        val zone = schedule.zone
        val now = nowAny.withZoneSameInstant(zone)
        val date = now.toLocalDate()
        val midnight = date.plusDays(1).atStartOfDay(zone).toInstant()

        val lessons = schedule.overrides[date] ?: schedule.days[date.dayOfWeek]
            ?: return Snapshot(State.DayOff, emptyList(), -1, midnight)

        val active = lessons.filter { !it.cancelled }
        if (active.isEmpty()) return Snapshot(State.EmptyDay, lessons, -1, midnight)

        val nowInstant = now.toInstant()
        val boundary = active.flatMap { listOf(it.start, it.end) }
            .map { date.atTime(it).atZone(zone).toInstant() }
            .filter { it.isAfter(nowInstant) }
            .minOrNull() ?: midnight

        fun sec(x: LocalTime) = x.toSecondOfDay().toLong()
        val t = now.toLocalTime().toSecondOfDay().toLong()
        val first = active.first()
        val last = active.last()
        var current: Lesson? = null

        val state: State = when {
            t < sec(first.start) -> State.BeforeSchool(first, sec(first.start) - t)
            t >= sec(last.end) -> State.AfterSchool
            else -> {
                var s: State = State.AfterSchool
                for (i in active.indices) {
                    val l = active[i]
                    val n = active.getOrNull(i + 1)
                    if (t >= sec(l.start) && t < sec(l.end)) {
                        current = l
                        s = State.InLesson(l, t - sec(l.start), sec(l.end) - sec(l.start), n)
                        break
                    }
                    if (n != null && t >= sec(l.end) && t < sec(n.start)) {
                        s = State.InBreak(n, sec(n.start) - t, sec(n.start) - sec(l.end))
                        break
                    }
                }
                s
            }
        }
        val idx = current?.let { lessons.indexOf(it) } ?: -1
        return Snapshot(state, lessons, idx, boundary)
    }
}
