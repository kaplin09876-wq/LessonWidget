package ru.example.lessonwidget.domain

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.TreeMap

/**
 * Правки JSON расписания без потери остального содержимого:
 * блоки `timezone` и `days` (базовое расписание) не трогаются, меняется только `overrides` (замены на даты).
 * Результат форматируется с отступами; ключи замен сортируются по дате.
 */
object ScheduleEditor {
    private val DOTTED = DateTimeFormatter.ofPattern("d.M.yyyy")

    /** Понимает «2026-11-20» и «20.11.2026». */
    fun parseDate(text: String): LocalDate? {
        val t = text.trim()
        return try {
            LocalDate.parse(t)
        } catch (e: DateTimeParseException) {
            try {
                LocalDate.parse(t, DOTTED)
            } catch (e2: DateTimeParseException) {
                null
            }
        }
    }

    /**
     * Добавляет замену на [date] или обновляет существующую. Если блока `overrides` нет — создаёт его.
     * @throws JSONException если [json] — некорректный JSON (тогда ничего не перезаписываем)
     */
    @Throws(JSONException::class)
    fun upsertOverride(json: String, date: LocalDate, lessons: JSONArray): String {
        val root = JSONObject(json)
        val entries = TreeMap<String, Any>()
        root.optJSONObject("overrides")?.let { old ->
            for (key in old.keys()) entries[key] = old.get(key)
        }
        entries[date.toString()] = lessons
        val rebuilt = JSONObject()
        for ((key, value) in entries) rebuilt.put(key, value)
        root.put("overrides", rebuilt)
        return format(root)
    }

    /** Оставляет `"overrides": {}` — остаётся только базовое расписание. */
    @Throws(JSONException::class)
    fun clearOverrides(json: String): String {
        val root = JSONObject(json)
        root.put("overrides", JSONObject())
        return format(root)
    }

    /** Даты замен (ключи `overrides`) по возрастанию. */
    @Throws(JSONException::class)
    fun overrideDates(json: String): List<String> {
        val overrides = JSONObject(json).optJSONObject("overrides") ?: return emptyList()
        return overrides.keys().asSequence().sorted().toList()
    }

    // org.json экранирует «/» (Europe\/Moscow) — возвращаем обычный вид
    private fun format(root: JSONObject): String = root.toString(2).replace("\\/", "/")
}
