package ru.example.lessonwidget.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import ru.example.lessonwidget.R
import ru.example.lessonwidget.domain.Lesson
import ru.example.lessonwidget.domain.Panel
import ru.example.lessonwidget.domain.Presenter
import ru.example.lessonwidget.domain.Snapshot
import ru.example.lessonwidget.domain.State
import ru.example.lessonwidget.domain.WidgetAppearance
import ru.example.lessonwidget.ui.MainActivity
import java.time.Duration
import java.time.Instant

/**
 * Split-layout: слева статус (заголовок, предмет, обратный отсчёт Chronometer, шкала),
 * справа 1–3 плашки следующих уроков (после уроков — расписание на завтра).
 * Адаптация: узкий виджет (< 200 dp) показывает только левую часть, низкий (< 125 dp) — сжатую.
 * Количество плашек зависит от высоты. Фон/фото, скругление, цвета и стикер — из [WidgetAppearance].
 */
object WidgetRenderer {
    private const val COMPACT_WIDTH_DP = 200
    private const val SHORT_HEIGHT_DP = 125
    private const val PADDING_DP = 12
    private const val RIGHT_HEADER_DP = 20
    private const val CARD_DP = 48
    private const val LEFT_PART = 11f
    private const val RIGHT_PART = 9f

    private data class Right(val header: String, val lessons: List<Lesson>, val note: String)

    fun build(ctx: Context, snap: Snapshot, widthDp: Int, heightDp: Int, ap: WidgetAppearance): RemoteViews {
        val density = ctx.resources.displayMetrics.density
        val w = widthDp.coerceAtLeast(110)
        val h = heightDp.coerceAtLeast(60)
        val showRight = w >= COMPACT_WIDTH_DP
        val short = h < SHORT_HEIGHT_DP

        val photo = ap.photoPath?.let { WidgetBitmaps.loadPhoto(it) }
        val palette = AppearanceResolver.resolve(ctx, ap, onPhoto = photo != null)
        val panel = Presenter.panel(snap.state)
        val sticker = ap.stickerPath?.let { WidgetBitmaps.sticker(it, ap.stickerSizeDp, density) }
        val scale = WidgetBitmaps.scaleFor(w, h)

        val rv = RemoteViews(ctx.packageName, R.layout.widget_split)
        rv.setOnClickPendingIntent(R.id.root, openApp(ctx))

        applyBackground(rv, ap, photo, palette, w, h, scale)

        // ширина полосы прогресса = ширина левой панели
        val inner = w - 2 * PADDING_DP
        val leftWidth = if (showRight) (inner * LEFT_PART / (LEFT_PART + RIGHT_PART)).toInt() - 8 else inner
        bindLeft(rv, snap, panel, palette, leftWidth, scale, short)
        if (!showRight) rv.setViewPadding(R.id.left, 0, 0, 0, 0)

        if (showRight) {
            val reserveDp = if (sticker != null) ap.stickerSizeDp + 4 else 0
            bindRight(ctx, rv, snap, palette, h, reserveDp, density)
        } else {
            rv.setViewVisibility(R.id.right, View.GONE)
        }

        if (sticker != null) {
            rv.setViewVisibility(R.id.sticker, View.VISIBLE)
            rv.setImageViewBitmap(R.id.sticker, sticker)
        } else {
            rv.setViewVisibility(R.id.sticker, View.GONE)
        }
        return rv
    }

    // ───────────── фон ─────────────

    private fun applyBackground(
        rv: RemoteViews, ap: WidgetAppearance, photo: android.graphics.Bitmap?, p: Palette,
        w: Int, h: Int, scale: Float,
    ) {
        when {
            photo != null -> {
                rv.setViewVisibility(R.id.bg, View.VISIBLE)
                rv.setImageViewBitmap(
                    R.id.bg,
                    WidgetBitmaps.photoBackground(photo, w, h, ap.cornerDp, ap.dimPct, ap.bgTransparencyPct, scale),
                )
            }
            ap.cornerDp <= 0 -> { // без скругления bitmap не нужен
                rv.setViewVisibility(R.id.bg, View.GONE)
                rv.setInt(R.id.root, "setBackgroundColor", p.bg)
            }
            else -> {
                rv.setViewVisibility(R.id.bg, View.VISIBLE)
                rv.setImageViewBitmap(R.id.bg, WidgetBitmaps.background(w, h, ap.cornerDp, p.bg, scale))
            }
        }
    }

    // ───────────── левая часть ─────────────

    private fun bindLeft(
        rv: RemoteViews, snap: Snapshot, panel: Panel, p: Palette, barWidthDp: Int, scale: Float, short: Boolean,
    ) {
        rv.setTextViewText(R.id.title, panel.title)
        rv.setTextColor(R.id.title, p.accent)

        rv.setTextViewText(R.id.subject, panel.subject)
        rv.setTextColor(R.id.subject, p.text)
        rv.setInt(R.id.subject, "setMaxLines", if (short) 1 else 2)

        if (panel.showTimer) {
            // Обратный отсчёт до конца урока/перемены (или до начала первого урока).
            // Лаунчер сам перерисовывает Chronometer каждую секунду — updateAppWidget не нужен.
            val remainingMs = Duration.between(Instant.now(), snap.nextBoundary).toMillis().coerceAtLeast(0)
            rv.setViewVisibility(R.id.timer, View.VISIBLE)
            rv.setChronometerCountDown(R.id.timer, true)
            rv.setChronometer(R.id.timer, SystemClock.elapsedRealtime() + remainingMs, null, true)
            rv.setTextColor(R.id.timer, p.text)
            rv.setTextViewTextSize(R.id.timer, TypedValue.COMPLEX_UNIT_SP, if (short) 22f else 28f)
        } else {
            rv.setChronometer(R.id.timer, SystemClock.elapsedRealtime(), null, false)
            rv.setViewVisibility(R.id.timer, View.GONE)
        }

        if (panel.hint.isNotBlank() && !short && panel.showTimer) {
            rv.setViewVisibility(R.id.hint, View.VISIBLE)
            rv.setTextViewText(R.id.hint, panel.hint)
            rv.setTextColor(R.id.hint, p.textSecondary)
        } else {
            rv.setViewVisibility(R.id.hint, View.GONE)
        }

        val fraction = if (panel.max > 0) panel.progress.toFloat() / panel.max else 0f
        rv.setImageViewBitmap(R.id.progress, WidgetBitmaps.progress(barWidthDp, fraction, p.track, p.accent, scale))
    }

    // ───────────── правая часть ─────────────

    private fun rightContent(snap: Snapshot): Right = when (snap.state) {
        State.NoSchedule -> Right("", emptyList(), "Добавьте расписание в приложении")
        is State.InLesson, is State.InBreak, is State.BeforeSchool ->
            Right("Дальше", snap.upcoming, "Это последний урок на сегодня")
        State.AfterSchool, State.DayOff, State.EmptyDay -> {
            val t = snap.tomorrow
            if (t != null) Right(Presenter.tomorrowHeader(t.date), t.lessons, "Завтра уроков нет")
            else Right("", emptyList(), "")
        }
    }

    private fun bindRight(
        ctx: Context, rv: RemoteViews, snap: Snapshot, p: Palette, heightDp: Int, reserveDp: Int, density: Float,
    ) {
        val right = rightContent(snap)
        rv.setViewVisibility(R.id.right, View.VISIBLE)
        // место под стикер в правом нижнем углу
        rv.setViewPadding(R.id.right, 0, 0, 0, (reserveDp * density).toInt())

        rv.setViewVisibility(R.id.right_header, if (right.header.isBlank()) View.GONE else View.VISIBLE)
        rv.setTextViewText(R.id.right_header, right.header)
        rv.setTextColor(R.id.right_header, p.textSecondary)

        rv.removeAllViews(R.id.cards)
        val cap = ((heightDp - 2 * PADDING_DP - RIGHT_HEADER_DP - reserveDp) / CARD_DP).coerceIn(1, 3)
        right.lessons.take(cap).forEach { rv.addView(R.id.cards, card(ctx, it, p)) }

        if (right.lessons.isEmpty() && right.note.isNotBlank()) {
            rv.setViewVisibility(R.id.right_note, View.VISIBLE)
            rv.setTextViewText(R.id.right_note, right.note)
            rv.setTextColor(R.id.right_note, p.textSecondary)
        } else {
            rv.setViewVisibility(R.id.right_note, View.GONE)
        }
    }

    /** Плашка урока: время, название и цветной бейдж с кабинетом. */
    private fun card(ctx: Context, l: Lesson, p: Palette): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_card)
        rv.setInt(
            R.id.card, "setBackgroundResource",
            if (p.lightText) R.drawable.bg_card_on_dark else R.drawable.bg_card_on_light,
        )
        rv.setTextViewText(R.id.card_time, "${Presenter.hhmm(l.start)}–${Presenter.hhmm(l.end)}")
        rv.setTextColor(R.id.card_time, p.textSecondary)
        rv.setTextViewText(R.id.card_subject, l.title)
        rv.setTextColor(R.id.card_subject, p.text)

        val room = l.room
        if (room != null) {
            rv.setViewVisibility(R.id.badge, View.VISIBLE)
            rv.setTextViewText(R.id.badge_text, room)
            rv.setInt(R.id.badge_bg, "setColorFilter", p.accent) // белая shape-заготовка → цвет акцента
            val onAccent = if (ColorUtils.calculateLuminance(p.accent) > 0.5) Color.BLACK else Color.WHITE
            rv.setTextColor(R.id.badge_text, onAccent)
        } else {
            rv.setViewVisibility(R.id.badge, View.GONE)
        }
        return rv
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
