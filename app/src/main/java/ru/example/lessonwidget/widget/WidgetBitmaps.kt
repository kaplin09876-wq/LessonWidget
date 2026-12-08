package ru.example.lessonwidget.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * RemoteViews не умеет менять радиус скругления и цвет шкалы одинаково на всех версиях Android,
 * поэтому фон, фото и шкала рисуются в Bitmap и кладутся в ImageView (fitXY).
 * Размер bitmap ограничен (~2,5 МБ), иначе RemoteViews превысит лимит памяти.
 */
object WidgetBitmaps {
    private const val MAX_BYTES = 2_500_000

    fun scaleFor(wDp: Int, hDp: Int): Float {
        var s = 2f
        while (s > 0.5f && wDp * s * hDp * s * 4 > MAX_BYTES) s -= 0.25f
        return s
    }

    /** Однотонный скруглённый фон (цвет уже с альфой). */
    fun background(wDp: Int, hDp: Int, cornerDp: Int, color: Int, scale: Float): Bitmap {
        val w = (wDp * scale).toInt().coerceAtLeast(2)
        val h = (hDp * scale).toInt().coerceAtLeast(2)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val r = (cornerDp * scale).coerceAtMost(min(w, h) / 2f)
        Canvas(bmp).drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, paint)
        return bmp
    }

    /**
     * Фото на фон: center-crop под размер виджета → затемняющий слой → скругление (BitmapShader, со сглаживанием).
     * Прозрачность фона применяется и к фото.
     */
    fun photoBackground(
        src: Bitmap, wDp: Int, hDp: Int, cornerDp: Int, dimPct: Int, transparencyPct: Int, scale: Float,
    ): Bitmap {
        val w = (wDp * scale).toInt().coerceAtLeast(2)
        val h = (hDp * scale).toInt().coerceAtLeast(2)

        val cropped = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(cropped)
        val k = max(w / src.width.toFloat(), h / src.height.toFloat())
        val dw = src.width * k
        val dh = src.height * k
        c.drawBitmap(
            src, null,
            RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        c.drawColor(Color.argb(dimPct.coerceIn(0, 100) * 255 / 100, 0, 0, 0)) // затемнение

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(cropped, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            alpha = (100 - transparencyPct.coerceIn(0, 100)) * 255 / 100
        }
        val r = (cornerDp * scale).coerceAtMost(min(w, h) / 2f)
        Canvas(out).drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, paint)
        cropped.recycle()
        return out
    }

    /** Шкала высотой 4 dp и заданной шириной (dp). */
    fun progress(barWidthDp: Int, fraction: Float, track: Int, fill: Int, scale: Float): Bitmap {
        val w = (barWidthDp * scale).toInt().coerceAtLeast(8)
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

    // ---- загрузка картинок из внутреннего хранилища ----

    private var cachedKey: String? = null
    private var cachedBitmap: Bitmap? = null

    /** Фото фона; последний декодированный файл кэшируется между минутными обновлениями. */
    @Synchronized
    fun loadPhoto(path: String): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        val key = path + file.lastModified()
        if (key == cachedKey) return cachedBitmap
        val bmp = BitmapFactory.decodeFile(path) ?: return null
        cachedKey = key
        cachedBitmap = bmp
        return bmp
    }

    /** Стикер, вписанный в квадрат sizeDp×sizeDp (в пикселях экрана), с сохранением прозрачности. */
    fun sticker(path: String, sizeDp: Int, density: Float): Bitmap? {
        if (!File(path).exists()) return null
        val src = BitmapFactory.decodeFile(path) ?: return null
        val target = (sizeDp * density).toInt().coerceAtLeast(16)
        val k = target.toFloat() / max(src.width, src.height)
        if (k >= 1f) return src
        return Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), true)
    }
}
