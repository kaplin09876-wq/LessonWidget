package ru.example.lessonwidget.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.view.View
import android.widget.RemoteViews
import ru.example.lessonwidget.R
import ru.example.lessonwidget.domain.Lesson
import ru.example.lessonwidget.domain.Presenter
import ru.example.lessonwidget.domain.Snapshot
import ru.example.lessonwidget.domain.State
import ru.example.lessonwidget.domain.WidgetAppearance
import ru.example.lessonwidget.ui.MainActivity

/**
 * Размер выбирается по высоте виджета (dp):
 *  < 150  → маленький  (статус + шкала + следующий урок)
 *  < 250  → средний    (+ детали, таймер + компактный список: время + предмет)
 *  ≥ 250  → большой    (+ полный список: начало–конец, кабинет, учитель, подсветка текущего)
 * Внешний вид (скругление, цвета, прозрачность) берётся из [WidgetAppearance].
 */
object WidgetRenderer {
    private const val SMALL_MAX_DP = 150
    private const val MEDIUM_MAX_DP = 250
    private const val HEADER_DP = 125
    private const val ROW_DP = 24

    fun build(ctx: Context, snap: Snapshot, widthDp: Int, heightDp: Int, ap: WidgetAppearance): RemoteViews {
        val p = AppearanceResolver.resolve(ctx, ap)
        val t = Presenter.texts(snap.state)
        val small = heightDp < SMALL_MAX_DP
        val large = heightDp >= MEDIUM_MAX_DP

        val rv = RemoteViews(ctx.packageName, if (small) R.layout.widget_small else R.layout.widget_list)
        rv.setOnClickPendingIntent(R.id.root, openApp(ctx))

        val w = widthDp.coerceAtLeast(110)
        val h = heightDp.coerceAtLeast(40)
        val scale = WidgetBitmaps.scaleFor(w, h)
        applyBackground(rv, w, h, scale, ap.cornerDp, p.bg)

        val fraction = if (t.max > 0) t.progress.toFloat() / t.max else 0f
        rv.setImageViewBitmap(R.id.progress, WidgetBitmaps.progress(w, fraction, p.track, p.accent, scale))

        rv.setTextViewText(R.id.next, t.next)
        rv.setTextColor(R.id.next, p.textSecondary)

        if (small) {
            rv.setTextViewText(R.id.status, t.shortTitle)
            rv.setTextColor(R.id.status, p.text)
            return rv
        }

        rv.setTextViewText(R.id.title, t.title)
        rv.setTextColor(R.id.title, p.text)
        rv.setTextViewText(R.id.detail, t.detail)
        rv.setTextColor(R.id.detail, p.textSecondary)
        rv.setTextColor(R.id.timer, p.accent)
        bindCountdown(rv, snap.state)

        rv.removeAllViews(R.id.list)
        val cap = ((heightDp - HEADER_DP) / ROW_DP).coerceIn(0, 12)
        for ((idx, lesson) in window(snap, cap)) {
            rv.addView(R.id.list, row(ctx, lesson, idx == snap.currentIndex, large, p))
        }
        return rv
    }

    /**
     * Скругление 0 → обычный setBackgroundColor (без bitmap).
     * Скругление > 0 → закруглённый прямоугольник в ImageView под содержимым.
     */
    private fun applyBackground(rv: RemoteViews, wDp: Int, hDp: Int, scale: Float, cornerDp: Int, color: Int) {
        if (cornerDp <= 0) {
            rv.setViewVisibility(R.id.bg, View.GONE)
            rv.setInt(R.id.root, "setBackgroundColor", color)
        } else {
            rv.setViewVisibility(R.id.bg, View.VISIBLE)
            rv.setImageViewBitmap(R.id.bg, WidgetBitmaps.background(wDp, hDp, cornerDp, color, scale))
        }
    }

    /** Chronometer в обратном отсчёте тикает раз в секунду силами лаунчера, без updateAppWidget. */
    private fun bindCountdown(rv: RemoteViews, state: State) {
        val remaining: Long? = when (state) {
            is State.InLesson -> state.totalSec - state.elapsedSec
            is State.InBreak -> state.remainingSec
            is State.BeforeSchool -> state.untilSec
            else -> null
        }
        if (remaining != null) {
            rv.setViewVisibility(R.id.timer, View.VISIBLE)
            rv.setChronometerCountDown(R.id.timer, true)
            rv.setChronometer(R.id.timer, SystemClock.elapsedRealtime() + remaining * 1000, null, true)
        } else {
            rv.setChronometer(R.id.timer, SystemClock.elapsedRealtime(), null, false)
            rv.setViewVisibility(R.id.timer, View.GONE)
        }
    }

    private fun window(snap: Snapshot, cap: Int): List<IndexedValue<Lesson>> {
        if (cap <= 0) return emptyList()
        val all = snap.lessons.withIndex().toList()
        if (all.size <= cap) return all
        val anchor = if (snap.currentIndex >= 0) snap.currentIndex else 0
        val from = (anchor - 1).coerceIn(0, all.size - cap)
        return all.subList(from, from + cap)
    }

    private fun row(ctx: Context, l: Lesson, current: Boolean, full: Boolean, p: Palette): RemoteViews {
        val rv = RemoteViews(ctx.packageName, if (full) R.layout.widget_row_full else R.layout.widget_row_compact)
        rv.setTextViewText(
            R.id.time,
            if (full) "${Presenter.hhmm(l.start)}–${Presenter.hhmm(l.end)}" else Presenter.hhmm(l.start),
        )
        rv.setTextColor(R.id.time, p.textSecondary)
        rv.setTextViewText(R.id.subject, subjectText(l))
        rv.setTextColor(R.id.subject, p.text)
        if (full) {
            rv.setTextViewText(
                R.id.meta,
                listOfNotNull(l.room?.let { "каб. $it" }, l.teacher).joinToString(" · "),
            )
            rv.setTextColor(R.id.meta, p.textSecondary)
        }
        rv.setInt(R.id.row, "setBackgroundColor", if (current) p.highlight else Color.TRANSPARENT)
        return rv
    }

    private fun subjectText(l: Lesson): CharSequence = when {
        l.cancelled -> SpannableString("${l.subject} (отмена)").apply {
            setSpan(StrikethroughSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        l.replacement != null -> "${l.replacement} · замена"
        else -> l.subject
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
