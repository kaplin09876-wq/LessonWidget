package ru.example.lessonwidget.domain

/** Пример расписания: показывается, пока пользователь ничего не сохранил. */
object DefaultSchedule {
    private val DAY = """[
      {"start": "08:30", "end": "09:15", "subject": "Математика", "room": "204", "teacher": "Иванов"},
      {"start": "09:25", "end": "10:10", "subject": "Русский язык", "room": "301", "teacher": "Петрова"},
      {"start": "10:20", "end": "11:05", "subject": "Физика", "room": "112", "teacher": "Сидоров"},
      {"start": "11:25", "end": "12:10", "subject": "История", "room": "208"},
      {"start": "12:20", "end": "13:05", "subject": "Английский", "room": "305", "teacher": "Смирнова"}
    ]"""

    val JSON: String = run {
        val days = listOf("monday", "tuesday", "wednesday", "thursday", "friday")
            .joinToString(",\n") { "    \"$it\": $DAY" }
        """{
  "timezone": "Europe/Moscow",
  "days": {
$days
  },
  "overrides": {
    "2027-01-01": []
  }
}"""
    }
}
