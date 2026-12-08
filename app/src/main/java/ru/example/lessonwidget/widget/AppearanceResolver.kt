package ru.example.lessonwidget.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import ru.example.lessonwidget.R
import ru.example.lessonwidget.domain.WidgetAppearance

/** Итоговые цвета для отрисовки. bg уже содержит альфу (прозрачность фона). */
data class Palette(
    val bg: Int,
    val text: Int,
    val textSecondary: Int,
    val accent: Int,
    val track: Int,
    val highlight: Int,
) {
    /** Светлый текст → фон тёмный (или тёмное фото): плашки делаем «светлыми на тёмном». */
    val lightText: Boolean get() = ColorUtils.calculateLuminance(text) > 0.5
}

object AppearanceResolver {

    /** @param onPhoto true, если на фоне реально отображается фото (оно затемнено → нужен светлый текст) */
    fun resolve(ctx: Context, ap: WidgetAppearance, onPhoto: Boolean): Palette {
        val alpha = (100 - ap.bgTransparencyPct.coerceIn(0, 100)) * 255 / 100
        return when {
            ap.useSystemColors && Build.VERSION.SDK_INT >= 31 -> dynamic(ctx, alpha, forceNight = onPhoto)
            ap.custom -> make(ap.bgColor, ap.textColor, ap.progressColor, alpha)
            onPhoto -> make(Color.BLACK, Color.WHITE, 0xFFD0BCFF.toInt(), alpha)
            else -> make(
                ctx.getColor(R.color.widget_bg), ctx.getColor(R.color.widget_text), ctx.getColor(R.color.widget_accent),
                alpha,
                secondary = ctx.getColor(R.color.widget_text_secondary),
                track = ctx.getColor(R.color.widget_track),
                highlight = ctx.getColor(R.color.widget_highlight),
            )
        }
    }

    private fun make(
        bg: Int, text: Int, accent: Int, alpha: Int,
        secondary: Int? = null, track: Int? = null, highlight: Int? = null,
    ) = Palette(
        bg = ColorUtils.setAlphaComponent(bg, alpha),
        text = text,
        textSecondary = secondary ?: ColorUtils.setAlphaComponent(text, 0xB3),
        accent = accent,
        track = track ?: ColorUtils.setAlphaComponent(accent, 0x40),
        highlight = highlight ?: ColorUtils.setAlphaComponent(accent, 0x40),
    )

    /** Material You: палитра из обоев (Android 12+). */
    @RequiresApi(31)
    private fun dynamic(ctx: Context, alpha: Int, forceNight: Boolean): Palette {
        val night = forceNight || (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        fun c(id: Int) = ctx.getColor(id)
        return if (night) make(
            c(android.R.color.system_neutral1_900), c(android.R.color.system_neutral1_100),
            c(android.R.color.system_accent1_200), alpha,
            secondary = c(android.R.color.system_neutral2_200),
            track = c(android.R.color.system_neutral2_700),
            highlight = c(android.R.color.system_accent1_700),
        ) else make(
            c(android.R.color.system_neutral1_10), c(android.R.color.system_neutral1_900),
            c(android.R.color.system_accent1_600), alpha,
            secondary = c(android.R.color.system_neutral2_700),
            track = c(android.R.color.system_neutral2_100),
            highlight = c(android.R.color.system_accent1_100),
        )
    }
}
