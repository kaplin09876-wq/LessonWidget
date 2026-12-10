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
import java.util.concurrent.TimeUnit

/** Распознавание таблицы расписания по фото через Gemini REST API (generateContent). */
object GeminiClient {
    /**
     * gemini-1.5-flash выведен из актуальных моделей (в списке deprecated), поэтому по умолчанию — gemini-3.5-flash-lite.
     * Модель можно поменять в настройках приложения (например, на gemini-3.8-flash).
     */
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/"
    private val MODEL_REGEX = Regex("[A-Za-z0-9._-]{1,64}")
    private val FENCE = Regex("```(?:json)?\\s*(.*?)```", RegexOption.DOT_MATCHES_ALL)

    private val PROMPT = """Ты — парсер расписания. На фото таблица расписания школы. Найди колонку класса '8.2'. Извлеки из нее уроки: время начала (start), время конца (end), предмет (subject), кабинет (room), учителя (teacher). Верни ответ СТРОГО в формате JSON, без лишнего текста, чтобы его можно было сразу вставить в приложение. Формат: {"timezone": "Europe/Saratov", "days": {"monday": [{"start": "...", "end": "...", "subject": "...", "room": "...", "teacher": "..."}]}} (Если в какой-то день уроков нет — оставляй пустой массив []).
Дополнительные правила: время только в формате HH:mm (24 часа); ключи дней только monday, tuesday, wednesday, thursday, friday, saturday, sunday; уроки внутри дня по порядку; если кабинета или учителя в таблице нет — не добавляй это поле."""

    sealed interface Result {
        data class Ok(val json: String) : Result
        data class Error(val message: String) : Result
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun parseSchedule(apiKey: String, model: String, imageBase64: String): Result =
        withContext(Dispatchers.IO) {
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
                                    .put(JSONObject().put("text", PROMPT))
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
        return Result.Ok(normalize(text))
    }

    /** Убирает ```-обёртку и форматирует JSON. Если это не JSON — возвращает как есть (ошибки покажет валидатор). */
    private fun normalize(text: String): String {
        val cleaned = FENCE.find(text)?.groupValues?.get(1)?.trim() ?: text
        return try {
            JSONObject(cleaned).toString(2).replace("\\/", "/") // org.json экранирует «/» в Europe/Saratov
        } catch (e: JSONException) {
            cleaned
        }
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
