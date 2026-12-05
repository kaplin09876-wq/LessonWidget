package ru.example.lessonwidget.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class Lesson(
    val start: LocalTime,
    val end: LocalTime,
    val subject: String,
    val room: String? = null,
    val teacher: String? = null,
    val cancelled: Boolean = false,
    val replacement: String? = null,
) {
    /** Что реально будет на уроке: замена, если она задана. */
    val title: String get() = replacement ?: subject
}

data class Schedule(
    val zone: ZoneId,
    val days: Map<DayOfWeek, List<Lesson>>,
    val overrides: Map<LocalDate, List<Lesson>>,
) {
    val isEmpty: Boolean get() = days.isEmpty() && overrides.isEmpty()
}
