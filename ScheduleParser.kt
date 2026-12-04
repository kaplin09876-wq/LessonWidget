package ru.example.lessonwidget.domain

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

data class ParseResult(val schedule: Schedule?, val errors: List<String>)

object ScheduleParser {
    private val TIME = DateTimeFormatter.ofPattern("H:mm")
    private val DAYS = DayOfWeek.values().associateBy { it.name.lowercase() }

    fun parse(text: String): ParseResult {
        val errors = mutableListOf<String>()
        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return ParseResult(null, listOf("Некорректный JSON: ${e.message}"))
        }

        val tzText = root.optString("timezone")
        val zone = try {
            ZoneId.of(tzText)
        } catch (e: Exception) {
            errors += "timezone: неизвестный часовой пояс «$tzText» (пример: Europe/Moscow)"
            ZoneId.systemDefault()
        }

        val days = mutableMapOf<DayOfWeek, List<Lesson>>()
        val daysObj = root.optJSONObject("days")
        if (daysObj == null) {
            errors += "Нет объекта \"days\""
        } else {
            for (key in daysObj.keys()) {
                val dow = DAYS[key.lowercase()]
                if (dow == null) {
                    errors += "days.$key: неизвестный день (monday … sunday)"
                    continue
                }
                days[dow] = parseDay("days.$key", daysObj.optJSONArray(key), errors)
            }
        }

        val overrides = mutableMapOf<LocalDate, List<Lesson>>()
        val ovObj = root.optJSONObject("overrides")
        if (ovObj != null) {
            for (key in ovObj.keys()) {
                val date = try {
                    LocalDate.parse(key)
                } catch (e: DateTimeParseException) {
                    errors += "overrides.$key: дата должна быть вида 2026-12-31"
                    continue
                }
                overrides[date] = parseDay("overrides.$key", ovObj.optJSONArray(key), errors)
            }
        }

        return if (errors.isEmpty()) ParseResult(Schedule(zone, days, overrides), emptyList())
        else ParseResult(null, errors)
    }

    private fun parseDay(path: String, arr: JSONArray?, errors: MutableList<String>): List<Lesson> {
        if (arr == null) {
            errors += "$path: ожидается массив уроков []"
            return emptyList()
        }
        val out = mutableListOf<Lesson>()
        for (i in 0 until arr.length()) {
            val p = "$path[${i + 1}]"
            val o = arr.optJSONObject(i)
            if (o == null) {
                errors += "$p: ожидается объект {…}"
                continue
            }
            val start = time(o, "start", p, errors)
            val end = time(o, "end", p, errors)
            val subject = o.str("subject")
            if (subject == null) errors += "$p: не задан subject"
            if (start != null && end != null && !end.isAfter(start)) errors += "$p: end должен быть позже start"
            if (start != null && end != null && subject != null) {
                out += Lesson(
                    start = start, end = end, subject = subject,
                    room = o.str("room"), teacher = o.str("teacher"),
                    cancelled = o.optBoolean("cancelled", false),
                    replacement = o.str("replacement"),
                )
            }
        }
        val sorted = out.sortedBy { it.start }
        for (i in 1 until sorted.size) {
            if (sorted[i].start < sorted[i - 1].end) {
                errors += "$path: уроки «${sorted[i - 1].subject}» и «${sorted[i].subject}» пересекаются"
            }
        }
        return sorted
    }

    private fun time(o: JSONObject, key: String, p: String, errors: MutableList<String>): LocalTime? {
        val s = o.str(key) ?: run {
            errors += "$p: не задан $key"
            return null
        }
        return try {
            LocalTime.parse(s, TIME)
        } catch (e: DateTimeParseException) {
            errors += "$p: $key «$s» — ожидается время вида 08:30"
            null
        }
    }

    private fun JSONObject.str(key: String): String? =
        if (has(key) && !isNull(key)) optString(key).trim().ifEmpty { null } else null
}
