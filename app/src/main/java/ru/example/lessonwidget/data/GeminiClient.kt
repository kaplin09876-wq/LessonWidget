package ru.example.lessonwidget.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Распознавание расписания ОДНОГО ДНЯ по фото таблицы через Gemini REST API (generateContent). */
object GeminiClient {
    /**
     * gemini-1.5-flash выведен из актуальных моделей (deprecated), поэтому по умолчанию — gemini-3.5-flash-lite.
     * Модель можно поменять в настройках приложения (например, на gemini-3.8-flash).
     */
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/"
    private val MODEL_REGEX = Regex("[A-Za-z0-9._-]{1,64}")
    private val FENCE = Regex("```(?:json)?\\s*(.*?)```", RegexOption.DOT_MATCHES_ALL)
    private val LESSON_FIELDS = listOf("start", "end", "subject", "room", "teacher")

    /** @param today сегодняшняя дата — подсказка модели на случай, если на фото не указан год. */
    private fun buildPrompt(today: LocalDate): String = """Ты — парсер расписания. На фото таблица расписания школы на один день. Вверху фото написан день недели и дата (например, «ПЯТНИЦА, 20.11.2026») — извлеки эту дату и верни её в формате ГГГГ-ММ-ДД. Найди колонку класса '8.2'. Извлеки из нее уроки: время начала (start), время конца (end), предмет (subject), кабинет (room), учителя (teacher).
При извлечении предметов, если предмет разделен на группы (например, Английский язык и Информатика), выбирай ТОЛЬКО группу учителя Ярковой (Английский, кабинет 11) и учителя Калининой (Информатика, кабинет 15). Вторую группу (например, Строкову или Казакову) полностью игнорируй, не добавляй в JSON. Если в ячейке две группы, в JSON должен попасть только один предмет.
Верни ответ СТРОГО в формате JSON, без лишнего текста, чтобы его можно было сразу вставить в приложение. Формат: {"date": "2026-11-20", "lessons": [{"start": "...", "end": "...", "subject": "...", "room": "...", "teacher": "..."}]}. Дата в примере — только образец формата, не копируй её. Если для этого класса на фото нет уроков, верни "lessons": [].
Дополнительные правила: время только в формате HH:mm (24 часа); уроки по порядку; если кабинета или учителя в таблице нет — не добавляй это поле. Сегодняшняя дата для справки (если год на фото не указан): $today."""

    sealed interface Result {
        /** @param date дата с фото как её вернула модель (может быть null/в другом формате — разберёт ScheduleEditor) */
        data class Ok(val date: String?, val lessons: JSONArray) : Result
        data class Error(val message: String) : Result
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun parseDay(
        apiKey: String, model: String, imageBase64: String, today: LocalDate = LocalDate.now(),
    ): Result = withContext(Dispatchers.IO) {
        if (!MODEL_REGEX.matches(model)) {
            return@withContext Result.Error("Некорректное название модели «$model»")
        }
        try {
            val body = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray()
                                .put(JSONObject().put("text", buildPrompt(today)))
                                .put(
                                    JSONObject().put(
                                        "inline_data",
                                        JSONObject().put("mime_type", "image/jpeg").put("data", imageBase64),
                                    ),
                                ),
                        ),
                    ),
                )
                .put(
                    "generationConfig",
                    JSONObject().put("temperature", 0).put("responseMimeType", "application/json"),
                )
            val request = Request.Builder()
                .url("$ENDPOINT$model:generateContent")
                .header("x-goog-api-key", apiKey) // ключ в заголовке, а не в URL
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) extract(raw) else Result.Error(describe(response.code, raw, model))
            }
        } catch (e: UnknownHostException) {
            Result.Error("Нет подключения к интернету")
        } catch (e: ConnectException) {
            Result.Error("Нет подключения к интернету")
        } catch (e: SocketTimeoutException) {
            Result.Error("Сервер не ответил вовремя. Проверьте сеть и повторите")
        } catch (e: IOException) {
            Result.Error("Ошибка сети: ${e.message ?: "неизвестная"}")
        }
    }

    private fun extract(raw: String): Result {
        val root = try {
            JSONObject(raw)
        } catch (e: JSONException) {
            return Result.Error("Неожиданный ответ сервера")
        }
        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val reason = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            return Result.Error(
                if (reason.isNotEmpty()) "Запрос отклонён моделью: $reason" else "Модель не вернула ответ",
            )
        }
        val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                if (!part.optBoolean("thought", false)) sb.append(part.optString("text"))
            }
        }
        val text = sb.toString().trim()
        if (text.isEmpty()) return Result.Error("Пустой ответ модели — возможно, фото нечитаемо")
        return parseDayJson(text)
    }

    /** Разбирает {"date": "...", "lessons": [...]} и оставляет у уроков только известные поля. */
    private fun parseDayJson(text: String): Result {
        val cleaned = FENCE.find(text)?.groupValues?.get(1)?.trim() ?: text
        val obj = try {
            JSONObject(cleaned)
        } catch (e: JSONException) {
            return Result.Error("Модель вернула не JSON. Попробуйте другое фото или другую модель")
        }
        val rawLessons = obj.optJSONArray("lessons")
            ?: return Result.Error("В ответе нет списка lessons — неожиданный формат ответа")

        val lessons = JSONArray()
        for (i in 0 until rawLessons.length()) {
            val src = rawLessons.optJSONObject(i) ?: continue
            val lesson = JSONObject()
            for (field in LESSON_FIELDS) {
                if (!src.has(field) || src.isNull(field)) continue
                val value = src.get(field).toString().trim()
                if (value.isNotEmpty()) lesson.put(field, value)
            }
            lessons.put(lesson)
        }
        val date = if (obj.has("date") && !obj.isNull("date")) obj.getString("date").trim().ifEmpty { null } else null
        return Result.Ok(date, lessons)
    }

    private fun describe(code: Int, body: String, model: String): String {
        val msg = try {
            JSONObject(body).getJSONObject("error").optString("message")
        } catch (e: Exception) {
            ""
        }
        return when {
            code == 400 && msg.contains("API key", ignoreCase = true) -> "Неверный API-ключ Gemini"
            code == 400 -> "Запрос отклонён (400): ${msg.take(160)}"
            code == 401 || code == 403 -> "Ключ не принят или доступ запрещён (HTTP $code). ${msg.take(120)}"
            code == 404 -> "Модель «$model» не найдена или отключена. Укажите другую в поле «Модель»"
            code == 429 -> "Лимит запросов исчерпан. Подождите или проверьте квоту ключа в Google AI Studio"
            code in 500..599 -> "Сервис Gemini временно недоступен (HTTP $code). Попробуйте позже"
            else -> "Ошибка Gemini (HTTP $code): ${msg.take(160)}"
        }
    }
}
