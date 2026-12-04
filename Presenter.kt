package ru.example.lessonwidget.domain

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Texts(
    val title: String,
    val shortTitle: String,
    val detail: String,
    val next: String,
    val progress: Int,
    val max: Int,
)

/** Все пользовательские строки статуса — общие для виджета и экрана приложения. */
object Presenter {
    private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

    fun hhmm(t: LocalTime): String = HHMM.format(t)

    fun minutes(m: Long): String = if (m >= 60) "${m / 60} ч ${m % 60} мин" else "$m мин"

    fun clock(sec: Long): String {
        val h = sec / 3600
        val m = sec % 3600 / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%02d:%02d", m, s)
    }

    /** live=true — с секундами (экран приложения), иначе минуты с округлением вверх (виджет). */
    private fun left(sec: Long, live: Boolean) = if (live) clock(sec) else minutes((sec + 59) / 60)
    private fun passed(sec: Long, live: Boolean) = if (live) clock(sec) else minutes(sec / 60)

    fun texts(state: State, live: Boolean = false): Texts = when (state) {
        State.NoSchedule -> Texts(
            "Расписание не задано", "Расписание не задано",
            "Откройте приложение и вставьте JSON", "", 0, 1,
        )
        State.DayOff -> Texts("Выходной", "Выходной", "Сегодня уроков нет", "", 0, 1)
        State.EmptyDay -> Texts(
            "Сегодня нет уроков", "Сегодня нет уроков",
            "День пуст или все уроки отменены", "", 0, 1,
        )
        State.AfterSchool -> Texts(
            "Уроки закончились", "Уроки на сегодня закончились",
            "Занятия на сегодня завершены", "", 0, 1,
        )
        is State.BeforeSchool -> Texts(
            "Уроки ещё не начались",
            "До школы: ещё ${left(state.untilSec, live)}",
            "До первого урока: ${left(state.untilSec, live)}",
            "Первый: ${state.first.title} в ${hhmm(state.first.start)}",
            0, 1,
        )
        is State.InLesson -> {
            val rem = state.totalSec - state.elapsedSec
            Texts(
                title = "Идёт урок: ${state.lesson.title}",
                shortTitle = "Идёт урок: ${state.lesson.title}, до конца ${left(rem, live)}",
                detail = "Прошло ${passed(state.elapsedSec, live)} · осталось ${left(rem, live)}",
                next = state.next?.let { "Дальше: ${it.title} в ${hhmm(it.start)}" } ?: "Это последний урок",
                progress = state.elapsedSec.toInt(),
                max = state.totalSec.toInt().coerceAtLeast(1),
            )
        }
        is State.InBreak -> Texts(
            title = "Перемена",
            shortTitle = "Перемена, ещё ${left(state.remainingSec, live)}",
            detail = "До конца перемены: ${left(state.remainingSec, live)}",
            next = "Дальше: ${state.next.title} в ${hhmm(state.next.start)}",
            progress = (state.totalSec - state.remainingSec).toInt(),
            max = state.totalSec.toInt().coerceAtLeast(1),
        )
    }
}
