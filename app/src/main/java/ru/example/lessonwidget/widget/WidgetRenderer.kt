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
 * справа — список уроков.
 *
 *  • «Идёт урок» / «Перемена» / «До уроков»: 2–3 следующих урока, КАЖДЫЙ на своей стеклянной плашке
 *    (карточка из двух строк или, если не помещается, строка с бейджем кабинета).
 *  • «После уроков»: ВСЕ уроки на завтра внутри ОДНОЙ общей стеклянной плашки (строки без своего фона);
 *    если не помещаются в одну колонку — вторая колонка внутри той же плашки.
 *  • Размер шрифта не уменьшается: карточка 11/13 sp, строка 12 sp, бейдж 11 sp.
 *  • Ширина < 200 dp → только левая часть; «После уроков» на маленьком виджете (ширина < 200 dp или
 *    высота < 125 dp) → левая часть скрыта, список на завтра занимает весь виджет.
 */
object WidgetRenderer {
    private const val COMPACT_WIDTH_DP = 200
    private const val SHORT_HEIGHT_DP = 125
    private const val PAD_DP = 8        // = android:padding в widget_split.xml
    private const val HEADER_DP = 17    // заголовок правой колонки
    private const val NOTE_DP = 16      // строка «… ещё N»
    private const val GLASS_PAD_DP = 4  // внутренний отступ общей плашки

    // Оценки высоты элемента (dp, вместе с отступом между элементами)
    private const val CARD_DP = 45      // стеклянная карточка: 2 строки (11 + 13 sp) + padding + зазор 4
    private const val ROW_BOXED_DP = 22 // строка 12 sp на собственной плашке
    private const val ROW_LINE_DP = 17  // строка 12 sp без фона (внутри общей плашки)
    private const val MAX_EXTRA_DP = 10 // насколько можно «раздуть» плашки, чтобы заполнить колонку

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
        val showAll: Boolean, // true — «После уроков»: весь список на завтра в одной плашке
    )

    fun build(ctx: Context, snap: Snapshot, widthDp: Int, heightDp: Int, ap: WidgetAppearance): RemoteViews {
        val density = ctx.resources.displayMetrics.density
        val w = widthDp.coerceAtLeast(110)
        val h = heightDp.coerceAtLeast(60)
        val compactWidth = w < COMPACT_WIDTH_DP
        val short = h < SHORT_HEIGHT_DP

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

        val inner = w - 2 * PAD_DP
        if (showLeft) {
            val leftWidth = if (showRight) (inner * LEFT_PART / (LEFT_PART + RIGHT_PART)).toInt() - 6 else inner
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

        if (right.lessons.isEmpty()) {
            rv.setViewVisibility(R.id.list_glass, View.GONE)
            showNote(rv, right.note, p)
            return
        }
        rv.setViewVisibility(R.id.list_glass, View.VISIBLE)

        // Вся высота виджета за вычетом отступов и заголовка — под список.
        // fontScale: при крупном системном шрифте элементы выше.
        val avail = heightDp - 2 * PAD_DP - (if (headerText.isBlank()) 0 else HEADER_DP)
        val fs = ctx.resources.configuration.fontScale.coerceAtLeast(1f)
        if (right.showAll) {
            bindTomorrow(ctx, rv, right.lessons, p, avail, fs, rightWidthDp, density)
        } else {
            bindNext(ctx, rv, right.lessons, p, avail, fs, rightWidthDp, density)
        }
    }

    /** «Идёт урок» / «Перемена»: каждый из 2–3 следующих уроков — на своей стеклянной плашке с кабинетом. */
    private fun bindNext(
        ctx: Context, rv: RemoteViews, lessons: List<Lesson>, p: Palette,
        avail: Int, fs: Float, rightWidthDp: Int, density: Float,
    ) {
        setGlassContainer(rv, p, density, shared = false)
        val n = lessons.size
        val range = rightWidthDp >= SHOW_RANGE_MIN_DP
        when {
            n * CARD_DP * fs <= avail -> {
                val extra = extraFor(avail.toFloat(), n, CARD_DP * fs)
                lessons.forEach { rv.addView(R.id.cards, card(ctx, it, p, extra, density)) }
            }
            n * ROW_BOXED_DP * fs <= avail -> {
                val extra = extraFor(avail.toFloat(), n, ROW_BOXED_DP * fs)
                lessons.forEach { rv.addView(R.id.cards, row(ctx, it, p, boxed = true, range, extra, density)) }
            }
            else -> { // даже строки не помещаются: сколько влезает (минимум одна)
                val cap = (avail / (ROW_BOXED_DP * fs)).toInt().coerceAtLeast(1)
                lessons.take(cap).forEach { rv.addView(R.id.cards, row(ctx, it, p, boxed = true, range, 0, density)) }
            }
        }
    }

    /** «После уроков»: все уроки на завтра внутри ОДНОЙ общей стеклянной плашки. */
    private fun bindTomorrow(
        ctx: Context, rv: RemoteViews, lessons: List<Lesson>, p: Palette,
        avail: Int, fs: Float, rightWidthDp: Int, density: Float,
    ) {
        setGlassContainer(rv, p, density, shared = true)
        val inner = (avail - 2 * GLASS_PAD_DP).toFloat()
        val rowH = ROW_LINE_DP * fs
        val n = lessons.size
        val twoCols = rightWidthDp >= TWO_COLUMNS_MIN_DP

        fun range(cols: Int) = (rightWidthDp - 2 * GLASS_PAD_DP - (cols - 1) * 6) / cols >= SHOW_RANGE_MIN_DP

        when {
            n * rowH <= inner ->
                fillTomorrow(ctx, rv, lessons, p, 1, range(1), extraFor(inner, n, rowH), density)
            twoCols && ceil(n / 2.0) * rowH <= inner -> {
                val rows = ceil(n / 2.0).toInt()
                fillTomorrow(ctx, rv, lessons, p, 2, range(2), extraFor(inner, rows, rowH), density)
            }
            else -> {
                // совсем не помещается: сколько влезает + «… ещё N»
                val cols = if (twoCols) 2 else 1
                val rows = ((inner - NOTE_DP) / rowH).toInt().coerceAtLeast(1)
                val capacity = rows * cols
                fillTomorrow(ctx, rv, lessons.take(capacity), p, cols, range(cols), 0, density)
                if (n > capacity) showNote(rv, "… ещё ${n - capacity}", p)
            }
        }
    }

    private fun fillTomorrow(
        ctx: Context, rv: RemoteViews, items: List<Lesson>, p: Palette,
        cols: Int, showRange: Boolean, extraDp: Int, density: Float,
    ) {
        val perColumn = if (cols == 2) ceil(items.size / 2.0).toInt() else items.size
        items.take(perColumn).forEach {
            rv.addView(R.id.cards, row(ctx, it, p, boxed = false, showRange, extraDp, density))
        }
        val second = items.drop(perColumn)
        if (second.isNotEmpty()) {
            rv.setViewVisibility(R.id.cards2, View.VISIBLE)
            second.forEach { rv.addView(R.id.cards2, row(ctx, it, p, boxed = false, showRange, extraDp, density)) }
        }
    }

    /** Свободное место, делённое между элементами (dp), чтобы колонка заполнялась без пустот. */
    private fun extraFor(availDp: Float, count: Int, itemDp: Float): Int =
        ((availDp - count * itemDp) / count).toInt().coerceIn(0, MAX_EXTRA_DP)

    /**
     * shared=true — общая стеклянная плашка под весь список («После уроков»);
     * shared=false — контейнер без фона, у каждого урока своя плашка («Идёт урок/Перемена»).
     */
    private fun setGlassContainer(rv: RemoteViews, p: Palette, density: Float, shared: Boolean) {
        if (shared) {
            rv.setInt(R.id.list_glass, "setBackgroundResource", glassBackground(p))
            val pad = (GLASS_PAD_DP * density).toInt()
            rv.setViewPadding(R.id.list_glass, pad, pad, pad, pad)
        } else {
            rv.setInt(R.id.list_glass, "setBackgroundColor", Color.TRANSPARENT)
            rv.setViewPadding(R.id.list_glass, 0, 0, 0, 0)
        }
    }

    private fun showNote(rv: RemoteViews, text: String, p: Palette) {
        if (text.isBlank()) return
        rv.setViewVisibility(R.id.right_note, View.VISIBLE)
        rv.setTextViewText(R.id.right_note, text)
        rv.setTextColor(R.id.right_note, p.textSecondary)
    }

    /** Стеклянная карточка: время, название и цветной бейдж с кабинетом. */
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
     * Строка в одну линию: «08:30 Математика [204]».
     * boxed=true — на собственной стеклянной плашке; boxed=false — без фона (внутри общей плашки).
     */
    private fun row(
        ctx: Context, l: Lesson, p: Palette, boxed: Boolean, showRange: Boolean, extraDp: Int, density: Float,
    ): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_row)
        fun px(dp: Float) = (dp * density).toInt()

        if (boxed) {
            rv.setInt(R.id.row, "setBackgroundResource", glassBackground(p))
            val v = px(2f + extraDp / 2f)
            rv.setViewPadding(R.id.row, px(6f), v, px(6f), v)
        } else {
            rv.setInt(R.id.row, "setBackgroundColor", Color.TRANSPARENT)
            val v = px(extraDp / 2f)
            rv.setViewPadding(R.id.row, px(2f), v, px(2f), v)
        }

        val time = if (showRange) "${Presenter.hhmm(l.start)}–${Presenter.hhmm(l.end)}" else Presenter.hhmm(l.start)
        rv.setTextViewText(R.id.row_time, time)
        rv.setTextColor(R.id.row_time, p.textSecondary)
        rv.setTextViewText(R.id.row_subject, l.title)
        rv.setTextColor(R.id.row_subject, p.text)

        val room = l.room
        if (room != null) {
            rv.setViewVisibility(R.id.row_badge, View.VISIBLE)
            rv.setTextViewText(R.id.row_badge_text, room)
            rv.setInt(R.id.row_badge_bg, "setColorFilter", p.accent)
            rv.setTextColor(R.id.row_badge_text, onAccent(p))
        } else {
            rv.setViewVisibility(R.id.row_badge, View.GONE)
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
