package ru.example.lessonwidget.domain

/**
 * Режим цветов: useSystemColors (Android 12+) > custom > авто (светлая/тёмная тема из resources).
 * bgTransparencyPct: 0 — фон непрозрачный, 100 — полностью прозрачный.
 */
data class WidgetAppearance(
    val cornerDp: Int = 22,
    val bgTransparencyPct: Int = 0,
    val useSystemColors: Boolean = false,
    val custom: Boolean = false,
    val bgColor: Int = 0xFFFFFBFE.toInt(),
    val textColor: Int = 0xFF1C1B1F.toInt(),
    val progressColor: Int = 0xFF6750A4.toInt(),
)
