package ru.example.lessonwidget.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * RemoteViews не умеет менять радиус скругления и тинт ProgressBar на всех версиях Android,
 * поэтому фон и шкала рисуются в Bitmap и кладутся в ImageView (scaleType=fitXY).
 * Размер bitmap ограничен (~2.5 МБ), иначе RemoteViews превысит лимит памяти.
 * Радиус считается пропорционально размеру, поэтому на экране он равен заданным dp.
 */
object WidgetBitmaps {
    private const val MAX_BYTES = 2_500_000

    fun scaleFor(wDp: Int, hDp: Int): Float {
        var s = 2f
        while (s > 0.5f && wDp * s * hDp * s * 4 > MAX_BYTES) s -= 0.25f
        return s
    }

    fun background(wDp: Int, hDp: Int, cornerDp: Int, color: Int, scale: Float): Bitmap {
        val w = (wDp * scale).toInt().coerceAtLeast(2)
        val h = (hDp * scale).toInt().coerceAtLeast(2)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val r = (cornerDp * scale).coerceAtMost(minOf(w, h) / 2f)
        Canvas(bmp).drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, paint)
        return bmp
    }

    /** Шкала высотой 4 dp на всю ширину контента (ширина виджета − 2×12 dp). */
    fun progress(wDp: Int, fraction: Float, track: Int, fill: Int, scale: Float): Bitmap {
        val w = ((wDp - 24) * scale).toInt().coerceAtLeast(8)
        val h = (4 * scale).toInt().coerceAtLeast(2)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val r = h / 2f
        paint.color = track
        canvas.drawRoundRect(rect, r, r, paint)
        if (fraction > 0f) {
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) })
            paint.color = fill
            canvas.drawRect(0f, 0f, w * fraction.coerceAtMost(1f), h.toFloat(), paint)
            canvas.restore()
        }
        return bmp
    }
}
