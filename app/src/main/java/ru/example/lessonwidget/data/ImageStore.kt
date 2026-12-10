package ru.example.lessonwidget.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

/**
 * Работа с картинками из галереи:
 *  - importPhoto: копия фото для фона виджета во внутреннем хранилище (лаунчер не видит content:// URI);
 *  - toJpegBase64: JPEG в Base64 для отправки в Gemini.
 * Оба варианта уменьшают картинку и поворачивают её по EXIF.
 */
object ImageStore {
    private const val PREFIX_PHOTO = "photo-"
    private const val LEGACY_PREFIX_STICKER = "sticker-" // старые файлы удалённой функции стикера

    /** @return абсолютный путь сохранённого файла или null, если картинку не удалось прочитать. */
    suspend fun importPhoto(ctx: Context, uri: Uri, maxPx: Int): String? = withContext(Dispatchers.IO) {
        val bmp = decode(ctx, uri, maxPx) ?: return@withContext null
        try {
            val file = File(ctx.filesDir, PREFIX_PHOTO + System.currentTimeMillis() + ".jpg")
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            file.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    /** JPEG (длинная сторона ≤ maxPx) → Base64 без переносов строк. */
    suspend fun toJpegBase64(ctx: Context, uri: Uri, maxPx: Int, quality: Int): String? =
        withContext(Dispatchers.IO) {
            val bmp = decode(ctx, uri, maxPx) ?: return@withContext null
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }

    /** Удаляет сохранённые фото, кроме перечисленных (и остатки старых стикеров). */
    suspend fun cleanup(ctx: Context, keep: Set<String>) = withContext(Dispatchers.IO) {
        ctx.filesDir.listFiles()?.forEach {
            val ours = it.name.startsWith(PREFIX_PHOTO) || it.name.startsWith(LEGACY_PREFIX_STICKER)
            if (ours && it.absolutePath !in keep) it.delete()
        }
    }

    private fun decode(ctx: Context, uri: Uri, maxPx: Int): Bitmap? = try {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (bmp != null) {
                val degrees = cr.openInputStream(uri)?.use { stream ->
                    when (ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                    )) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
                val k = maxPx.toFloat() / max(bmp.width, bmp.height)
                if (degrees != 0f || k < 1f) {
                    val m = Matrix().apply {
                        if (degrees != 0f) postRotate(degrees)
                        if (k < 1f) postScale(k, k)
                    }
                    bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                }
            }
            bmp
        }
    } catch (e: Exception) {
        null
    }
}
