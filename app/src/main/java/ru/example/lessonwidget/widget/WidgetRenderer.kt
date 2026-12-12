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
 *  • правая колонка занимает всю доступную высоту: плотность подбирается автоматически —
 *    стеклянные карточки → стеклянные строки с бейджем кабинета → мини-строки (10 sp) →
 *    две колонки → «… ещё N»; оставшееся место распределяется между плашками;
 *  • пока идёт урок/перемена, справа 2–3 следующих урока (Snapshot.nextLessons), у каждого указан кабинет.
 */
object WidgetRenderer {
    private const val COMPACT_WIDTH_DP = 200
    private const val SHORT_HEIGHT_DP = 125
    private const val PAD_H_DP = 10 // совпадает с paddingHorizontal в widget_split.xml
    private const val PAD_V_DP = 6  // совпадает с paddingVertical в widget_split.xml
    private const val HEADER_DP = 17
    private const val NOTE_DP = 16
    private const val MAX_EXTRA_DP = 10 // насколько можно «раздуть» плашку, чтобы заполнить колонку
    private const val TWO_COLUMNS_MIN_DP = 180
    private const val SHOW_RANGE_MIN_DP = 150
    private const val SHORT_HEADER_MAX_DP = 140
    private const val LEFT_PART = 11f
    private const val RIGHT_PART = 9f

    /** Плотность списка; itemDp — оценка высоты одного элемента вместе с отступом. */
    private enum class Tier(val itemDp: Int) { CARD(46), ROW(24), MINI(15) }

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

        val inner = w - 2 * PAD_H_DP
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
            Right("Дальше", "Дальше", snap.nextLessons, "Это последний урок на сегодня", false)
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

        // вся высота виджета за вычетом отступов и заголовка — под список
        val avail = heightDp - 2 * PAD_V_DP - (if (headerText.isBlank()) 0 else HEADER_DP)
        val range = rightWidthDp >= SHOW_RANGE_MIN_DP
        val twoCols = right.showAll && rightWidthDp >= TWO_COLUMNS_MIN_DP
        val n = lessons.size

        // 1) самая «богатая» плотность, при которой помещаются ВСЕ элементы
        val tier = Tier.values().firstOrNull { n * it.itemDp <= avail }
        if (tier != null) {
            val extra = ((avail - n * tier.itemDp) / n).coerceIn(0, MAX_EXTRA_DP) // растягиваем плашки на свободное место
            lessons.forEach { l ->
                val view = when (tier) {
                    Tier.CARD -> card(ctx, l, p, extra, density)
                    Tier.ROW -> row(ctx, l, p, mini = false, showRange = range, extraDp = extra, density = density)
                    Tier.MINI -> row(ctx, l, p, mini = true, showRange = false, extraDp = 0, density = density)
                }
                rv.addView(R.id.cards, view)
            }
            return
        }
        // 2) мини-строки в две колонки (список на завтра на широком виджете)
        if (twoCols && ceil(n / 2.0).toInt() * Tier.MINI.itemDp <= avail) {
            fillColumns(ctx, rv, lessons, p, 2, density)
            return
        }
        // 3) совсем не помещается: сколько влезает (+ «… ещё N» для списка на завтра)
        val cols = if (twoCols) 2 else 1
        val rows = ((avail - (if (right.showAll) NOTE_DP else 0)) / Tier.MINI.itemDp).coerceAtLeast(1)
        val capacity = rows * cols
        fillColumns(ctx, rv, lessons.take(capacity), p, cols, density)
        if (right.showAll && n > capacity) showNote(rv, "… ещё ${n - capacity}", p)
    }

    private fun fillColumns(ctx: Context, rv: RemoteViews, items: List<Lesson>, p: Palette, cols: Int, density: Float) {
        val perColumn = if (cols == 2) ceil(items.size / 2.0).toInt() else items.size
        items.take(perColumn).forEach {
            rv.addView(R.id.cards, row(ctx, it, p, mini = true, showRange = false, extraDp = 0, density = density))
        }
        val second = items.drop(perColumn)
        if (second.isNotEmpty()) {
            rv.setViewVisibility(R.id.cards2, View.VISIBLE)
            second.forEach {
                rv.addView(R.id.cards2, row(ctx, it, p, mini = true, showRange = false, extraDp = 0, density = density))
            }
        }
    }

    private fun showNote(rv: RemoteViews, text: String, p: Palette) {
        if (text.isBlank()) return
        rv.setViewVisibility(R.id.right_note, View.VISIBLE)
        rv.setTextViewText(R.id.right_note, text)
        rv.setTextColor(R.id.right_note, p.textSecondary)
    }

    /** Крупная стеклянная плашка: время, название и цветной бейдж с кабинетом. */
    private fun card(ctx: Context, l: Lesson, p: Palette, extraDp: Int, density: Float): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_card)
        rv.setInt(R.id.card, "setBackgroundResource", glassBackground(p))
        val v = ((5 + extraDp / 2) * density).toInt()
        rv.setViewPadding(R.id.card, (8 * density).toInt(), v, (8 * density).toInt(), v)
        rv.setTextViewText(R.id.card_time, "${Presenter.hhmm(l.start)}–${Presenter.hhmm(l.end)}")
        rv.setTextColor(R.id.card_time, p.textSecondary)
        rv.setTextViewText(R.id.card_subject, l.title)
        rv.setTextColor(R.id.card_subject, p.text)

        val room = l.room
        if (room != null) {
            rv.setViewVisibility(R.id.badge, View.VISIBLE)
            rv.setTextViewText(R.id.badge_text, room)
            rv.setInt(R.id.badge_bg, "setColorFilter", p.accent) // белая shape-заготовка → цвет акцента
            rv.setTextColor(R.id.badge_text, onAccent(p))
        } else {
            rv.setViewVisibility(R.id.badge, View.GONE)
        }
        return rv
    }

    /**
     * Компактная строка в одну линию: «08:30 Математика 204».
     * mini=false — 12 sp на стеклянной плашке, кабинет бейджем; mini=true — 10 sp без фона, кабинет цветным текстом.
     */
    private fun row(
        ctx: Context, l: Lesson, p: Palette, mini: Boolean, showRange: Boolean, extraDp: Int, density: Float,
    ): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_row)
        val size = if (mini) 10f else 12f
        fun px(dp: Float) = (dp * density).toInt()

        if (mini) {
            rv.setInt(R.id.row, "setBackgroundColor", Color.TRANSPARENT)
            rv.setViewPadding(R.id.row, px(2f), 0, px(2f), 0)
        } else {
            rv.setInt(R.id.row, "setBackgroundResource", glassBackground(p))
            val v = px(2f + extraDp / 2f)
            rv.setViewPadding(R.id.row, px(6f), v, px(6f), v)
        }

        val time = if (showRange) "${Presenter.hhmm(l.start)}–${Presenter.hhmm(l.end)}" else Presenter.hhmm(l.start)
        rv.setTextViewText(R.id.row_time, time)
        rv.setTextColor(R.id.row_time, p.textSecondary)
        rv.setTextViewTextSize(R.id.row_time, TypedValue.COMPLEX_UNIT_SP, size)

        rv.setTextViewText(R.id.row_subject, l.title)
        rv.setTextColor(R.id.row_subject, p.text)
        rv.setTextViewTextSize(R.id.row_subject, TypedValue.COMPLEX_UNIT_SP, size)

        val room = l.room
        rv.setViewVisibility(R.id.row_room, View.GONE)
        rv.setViewVisibility(R.id.row_badge, View.GONE)
        if (room != null) {
            if (mini) {
                rv.setViewVisibility(R.id.row_room, View.VISIBLE)
                rv.setTextViewText(R.id.row_room, room)
                rv.setTextColor(R.id.row_room, p.accent)
                rv.setTextViewTextSize(R.id.row_room, TypedValue.COMPLEX_UNIT_SP, size)
            } else {
                rv.setViewVisibility(R.id.row_badge, View.VISIBLE)
                rv.setTextViewText(R.id.row_badge_text, room)
                rv.setInt(R.id.row_badge_bg, "setColorFilter", p.accent)
                rv.setTextColor(R.id.row_badge_text, onAccent(p))
            }
        }
        return rv
    }

    /** Светлый текст (тёмный фон, фото, прозрачный виджет) → белое стекло; светлый фон → матовое стекло с тёмной обводкой. */
    private fun glassBackground(p: Palette) =
        if (p.lightText) R.drawable.bg_glass_plaque else R.drawable.bg_glass_plaque_on_light

    private fun onAccent(p: Palette) =
        if (ColorUtils.calculateLuminance(p.accent) > 0.5) Color.BLACK else Color.WHITE

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
