package ru.example.lessonwidget.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import kotlin.math.ceil

/**
 * Split-layout: слева статус (заголовок, предмет, обратный отсчёт Chronometer, шкала),
 * справа — следующие уроки; после уроков — ВСЕ уроки на завтра.
 *
 * Правила адаптации:
 *  • ширина < 200 dp  → только левая часть (в состоянии «После уроков» — только список на завтра);
 *  • высота < 125 dp  → левая часть сжимается; в «После уроков» левая часть скрывается,
 *                       список на завтра занимает весь виджет (в две колонки);
 *  • список на завтра подбирает плотность: крупные плашки → строки → мини-строки (10 sp) →
 *    две колонки → «… ещё N», если не помещается совсем.
 */
object WidgetRenderer {
    private const val COMPACT_WIDTH_DP = 200
    private const val SHORT_HEIGHT_DP = 125
    private const val PADDING_DP = 12
    private const val HEADER_DP = 20
    private const val NOTE_DP = 16
    private const val CARD_DP = 48 // две строки + плашка
    private const val ROW_DP = 24  // одна строка 12 sp на плашке
    private const val MINI_DP = 15 // одна строка 10 sp
    private const val MAX_NEXT = 3 // сколько «следующих» уроков показывать, пока уроки идут
    private const val TWO_COLUMNS_MIN_DP = 180
    private const val SHOW_RANGE_MIN_DP = 150
    private const val SHORT_HEADER_MAX_DP = 140
    private const val LEFT_PART = 11f
    private const val RIGHT_PART = 9f

    private data class Right(
        val header: String,
        val shortHeader: String,
        val lessons: List<Lesson>,
        val note: String,
        val showAll: Boolean, // true — выводим весь список (завтра), false — до 3 крупных плашек
    )

    fun build(ctx: Context, snap: Snapshot, widthDp: Int, heightDp: Int, ap: WidgetAppearance): RemoteViews {
        val density = ctx.resources.displayMetrics.density
        val w = widthDp.coerceAtLeast(110)
        val h = heightDp.coerceAtLeast(60)
        val compactWidth = w < COMPACT_WIDTH_DP
        val short = h < SHORT_HEIGHT_DP

        // «После уроков» на маленьком виджете: приоритет — список на завтра, а не текст
        val listOnly = snap.state == State.AfterSchool && (compactWidth || short)
        val showLeft = !listOnly
        val showRight = listOnly || !compactWidth

        val photo = ap.photoPath?.let { WidgetBitmaps.loadPhoto(it) }
        val palette = AppearanceResolver.resolve(ctx, ap, onPhoto = photo != null)
        val panel = Presenter.panel(snap.state)
        val scale = WidgetBitmaps.scaleFor(w, h)

        val rv = RemoteViews(ctx.packageName, R.layout.widget_split)
        rv.setOnClickPendingIntent(R.id.root, openApp(ctx))
        applyBackground(rv, ap, photo, palette, w, h, scale)

        val inner = w - 2 * PADDING_DP
        if (showLeft) {
            val leftWidth = if (showRight) (inner * LEFT_PART / (LEFT_PART + RIGHT_PART)).toInt() - 8 else inner
            bindLeft(rv, snap, panel, palette, leftWidth, scale, short)
            if (!showRight) rv.setViewPadding(R.id.left, 0, 0, 0, 0)
        } else {
            rv.setViewVisibility(R.id.left, View.GONE)
        }

        if (showRight) {
            val rightWidth = if (showLeft) (inner * RIGHT_PART / (LEFT_PART + RIGHT_PART)).toInt() else inner
            bindRight(ctx, rv, snap, palette, h, rightWidth, density)
        } else {
            rv.setViewVisibility(R.id.right, View.GONE)
        }
        return rv
    }

    // ───────────── фон ─────────────

    private fun applyBackground(
        rv: RemoteViews, ap: WidgetAppearance, photo: Bitmap?, p: Palette, w: Int, h: Int, scale: Float,
    ) {
        when {
            photo != null -> {
                rv.setViewVisibility(R.id.bg, View.VISIBLE)
                rv.setImageViewBitmap(
                    R.id.bg,
                    WidgetBitmaps.photoBackground(photo, w, h, ap.cornerDp, ap.dimPct, ap.bgTransparencyPct, scale),
                )
            }
            ap.cornerDp <= 0 -> {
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
        rv.setViewVisibility(R.id.left, View.VISIBLE)
        rv.setTextViewText(R.id.title, panel.title)
        rv.setTextColor(R.id.title, p.accent)

        rv.setTextViewText(R.id.subject, panel.subject)
        rv.setTextColor(R.id.subject, p.text)
        rv.setInt(R.id.subject, "setMaxLines", if (short) 1 else 2)

        if (panel.showTimer) {
            // Обратный отсчёт до конца урока/перемены (или до начала первого урока).
            // Chronometer тикает каждую секунду силами лаунчера — без updateAppWidget.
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
        State.NoSchedule -> Right("", "", emptyList(), "Добавьте расписание в приложении", false)
        is State.InLesson, is State.InBreak, is State.BeforeSchool ->
            Right("Дальше", "Дальше", snap.upcoming, "Это последний урок на сегодня", false)
        State.AfterSchool, State.DayOff, State.EmptyDay -> {
            val t = snap.tomorrow
            if (t != null) {
                Right(
                    Presenter.tomorrowHeader(t.date), Presenter.tomorrowHeaderShort(t.date),
                    t.lessons, "Завтра уроков нет", true,
                )
            } else {
                Right("", "", emptyList(), "", false)
            }
        }
    }

    private fun bindRight(
        ctx: Context, rv: RemoteViews, snap: Snapshot, p: Palette, heightDp: Int, rightWidthDp: Int, density: Float,
    ) {
        val right = rightContent(snap)
        rv.setViewVisibility(R.id.right, View.VISIBLE)

        val headerText = if (rightWidthDp < SHORT_HEADER_MAX_DP) right.shortHeader else right.header
        rv.setViewVisibility(R.id.right_header, if (headerText.isBlank()) View.GONE else View.VISIBLE)
        rv.setTextViewText(R.id.right_header, headerText)
        rv.setTextColor(R.id.right_header, p.textSecondary)

        rv.removeAllViews(R.id.cards)
        rv.removeAllViews(R.id.cards2)
        rv.setViewVisibility(R.id.cards2, View.GONE)
        rv.setViewVisibility(R.id.right_note, View.GONE)

        val lessons = right.lessons
        if (lessons.isEmpty()) {
            showNote(rv, right.note, p)
            return
        }
        val avail = heightDp - 2 * PADDING_DP - (if (headerText.isBlank()) 0 else HEADER_DP)

        if (!right.showAll) {
            // Пока уроки идут: 1–3 крупные плашки (сколько влезает по высоте)
            val cap = (avail / CARD_DP).coerceIn(1, MAX_NEXT)
            lessons.take(cap).forEach { rv.addView(R.id.cards, card(ctx, it, p)) }
            return
        }

        // Расписание на завтра: выводим ВСЕ уроки, подбирая плотность
        val n = lessons.size
        val twoCols = rightWidthDp >= TWO_COLUMNS_MIN_DP
        val range = rightWidthDp >= SHOW_RANGE_MIN_DP
        when {
            n * CARD_DP <= avail -> lessons.forEach { rv.addView(R.id.cards, card(ctx, it, p)) }
            n * ROW_DP <= avail ->
                lessons.forEach { rv.addView(R.id.cards, row(ctx, it, p, mini = false, showRange = range, density)) }
            n * MINI_DP <= avail ->
                lessons.forEach { rv.addView(R.id.cards, row(ctx, it, p, mini = true, showRange = false, density)) }
            twoCols && ceil(n / 2.0).toInt() * MINI_DP <= avail ->
                fillColumns(ctx, rv, lessons, p, 2, density)
            else -> {
                // совсем не помещается: показываем сколько влезает + «… ещё N»
                val cols = if (twoCols) 2 else 1
                val rows = ((avail - NOTE_DP) / MINI_DP).coerceAtLeast(1)
                val capacity = rows * cols
                fillColumns(ctx, rv, lessons.take(capacity), p, cols, density)
                if (n > capacity) showNote(rv, "… ещё ${n - capacity}", p)
            }
        }
    }

    private fun fillColumns(ctx: Context, rv: RemoteViews, items: List<Lesson>, p: Palette, cols: Int, density: Float) {
        val perColumn = if (cols == 2) ceil(items.size / 2.0).toInt() else items.size
        items.take(perColumn).forEach {
            rv.addView(R.id.cards, row(ctx, it, p, mini = true, showRange = false, density))
        }
        val second = items.drop(perColumn)
        if (second.isNotEmpty()) {
            rv.setViewVisibility(R.id.cards2, View.VISIBLE)
            second.forEach { rv.addView(R.id.cards2, row(ctx, it, p, mini = true, showRange = false, density)) }
        }
    }

    private fun showNote(rv: RemoteViews, text: String, p: Palette) {
        if (text.isBlank()) return
        rv.setViewVisibility(R.id.right_note, View.VISIBLE)
        rv.setTextViewText(R.id.right_note, text)
        rv.setTextColor(R.id.right_note, p.textSecondary)
    }

    /** Крупная плашка: время, название и цветной бейдж с кабинетом. */
    private fun card(ctx: Context, l: Lesson, p: Palette): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_card)
        rv.setInt(R.id.card, "setBackgroundResource", cardBackground(p))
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

    /**
     * Компактная строка в одну линию: «08:30 Математика 204».
     * mini=false — 12 sp на полупрозрачной плашке; mini=true — 10 sp без фона.
     */
    private fun row(
        ctx: Context, l: Lesson, p: Palette, mini: Boolean, showRange: Boolean, density: Float,
    ): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_row)
        val size = if (mini) 10f else 12f
        fun px(dp: Int) = (dp * density).toInt()

        if (mini) {
            rv.setInt(R.id.row, "setBackgroundColor", Color.TRANSPARENT)
            rv.setViewPadding(R.id.row, px(2), 0, px(2), 0)
        } else {
            rv.setInt(R.id.row, "setBackgroundResource", cardBackground(p))
            rv.setViewPadding(R.id.row, px(6), px(2), px(6), px(2))
        }

        val time = if (showRange) "${Presenter.hhmm(l.start)}–${Presenter.hhmm(l.end)}" else Presenter.hhmm(l.start)
        rv.setTextViewText(R.id.row_time, time)
        rv.setTextColor(R.id.row_time, p.textSecondary)
        rv.setTextViewTextSize(R.id.row_time, TypedValue.COMPLEX_UNIT_SP, size)

        rv.setTextViewText(R.id.row_subject, l.title)
        rv.setTextColor(R.id.row_subject, p.text)
        rv.setTextViewTextSize(R.id.row_subject, TypedValue.COMPLEX_UNIT_SP, size)

        val room = l.room
        if (room != null) {
            rv.setViewVisibility(R.id.row_room, View.VISIBLE)
            rv.setTextViewText(R.id.row_room, room)
            rv.setTextColor(R.id.row_room, p.accent)
            rv.setTextViewTextSize(R.id.row_room, TypedValue.COMPLEX_UNIT_SP, size)
        } else {
            rv.setViewVisibility(R.id.row_room, View.GONE)
        }
        return rv
    }

    private fun cardBackground(p: Palette) =
        if (p.lightText) R.drawable.bg_card_on_dark else R.drawable.bg_card_on_light

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
