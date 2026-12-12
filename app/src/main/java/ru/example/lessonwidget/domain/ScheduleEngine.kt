package ru.example.lessonwidget.domain

import java.time.Instant
import java.time.LocalDate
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

/** Расписание на завтра (только неотменённые уроки — то, что нужно положить в рюкзак). */
data class TomorrowSchedule(val date: LocalDate, val lessons: List<Lesson>)

/**
 * @param lessons все уроки дня (включая отменённые)
 * @param currentIndex индекс идущего урока в [lessons] или -1
 * @param nextBoundary ближайший момент смены состояния: конец урока / конец перемены / начало первого урока / полночь.
 *                     Именно к нему привязывается обратный отсчёт Chronometer.
 * @param nextLessons NextLessons: до [ScheduleEngine.NEXT_LESSONS_COUNT] ближайших уроков, которые ещё не начались
 *                    (идёт урок — следующие за ним; перемена — следующий и за ним; до школы — первые).
 *                    Для правой части виджета.
 * @param tomorrow расписание на завтра; заполняется для AfterSchool, DayOff и EmptyDay
 */
data class Snapshot(
    val state: State,
    val lessons: List<Lesson>,
    val currentIndex: Int,
    val nextBoundary: Instant,
    val nextLessons: List<Lesson> = emptyList(),
    val tomorrow: TomorrowSchedule? = null,
)

/** Чистая функция «расписание + время → состояние». Без Android-зависимостей. */
object ScheduleEngine {
    /** Сколько следующих уроков показывать, пока идёт урок или перемена. */
    const val NEXT_LESSONS_COUNT = 3


    /**
     * Уроки на дату. Приоритет:
     *  1. замена на эту дату из блока `overrides` (пустой список [] = на эту дату уроков нет);
     *  2. базовое расписание по дню недели из блока `days`;
     *  3. null — день не описан (выходной).
     * Используется и для сегодня, и для «завтра» в виджете, и для уведомлений.
     */
    fun lessonsFor(schedule: Schedule, date: LocalDate): List<Lesson>? =
        schedule.overrides[date] ?: schedule.days[date.dayOfWeek]

    fun tomorrow(schedule: Schedule, today: LocalDate): TomorrowSchedule {
        val date = today.plusDays(1)
        val lessons = lessonsFor(schedule, date).orEmpty().filter { !it.cancelled }
        return TomorrowSchedule(date, lessons)
    }

    fun snapshot(schedule: Schedule?, nowAny: ZonedDateTime): Snapshot {
        if (schedule == null || schedule.isEmpty) {
            return Snapshot(State.NoSchedule, emptyList(), -1, nowAny.toInstant().plusSeconds(1800))
        }
        val zone = schedule.zone
        val now = nowAny.withZoneSameInstant(zone)
        val date = now.toLocalDate()
        val midnight = date.plusDays(1).atStartOfDay(zone).toInstant()
        val tomorrow = tomorrow(schedule, date)

        val lessons = lessonsFor(schedule, date)
            ?: return Snapshot(State.DayOff, emptyList(), -1, midnight, tomorrow = tomorrow)

        val active = lessons.filter { !it.cancelled }
        if (active.isEmpty()) {
            return Snapshot(State.EmptyDay, lessons, -1, midnight, tomorrow = tomorrow)
        }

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
        var nextLessons: List<Lesson> = emptyList()

        val state: State = when {
            t < sec(first.start) -> {
                nextLessons = active.take(NEXT_LESSONS_COUNT)
                State.BeforeSchool(first, sec(first.start) - t)
            }
            t >= sec(last.end) -> State.AfterSchool
            else -> {
                var s: State = State.AfterSchool
                for (i in active.indices) {
                    val l = active[i]
                    val n = active.getOrNull(i + 1)
                    if (t >= sec(l.start) && t < sec(l.end)) {
                        current = l
                        nextLessons = active.drop(i + 1).take(NEXT_LESSONS_COUNT)
                        s = State.InLesson(l, t - sec(l.start), sec(l.end) - sec(l.start), n)
                        break
                    }
                    if (n != null && t >= sec(l.end) && t < sec(n.start)) {
                        nextLessons = active.drop(i + 1).take(NEXT_LESSONS_COUNT) // начинается со следующего урока
                        s = State.InBreak(n, sec(n.start) - t, sec(n.start) - sec(l.end))
                        break
                    }
                }
                s
            }
        }
        val idx = current?.let { lessons.indexOf(it) } ?: -1
        return Snapshot(
            state, lessons, idx, boundary,
            nextLessons = nextLessons,
            tomorrow = if (state == State.AfterSchool) tomorrow else null,
        )
    }
}
