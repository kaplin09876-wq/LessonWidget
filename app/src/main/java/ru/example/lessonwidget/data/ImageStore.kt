package ru.example.lessonwidget.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * Лаунчер не имеет доступа к content:// URI из галереи, а временное разрешение picker'а живёт недолго.
 * Поэтому выбранную картинку один раз уменьшаем, поворачиваем по EXIF и сохраняем в filesDir.
 * Путь к файлу и хранится в настройках.
 */
object ImageStore {
    private const val PREFIX_PHOTO = "photo-"
    private const val PREFIX_STICKER = "sticker-"

    /** @return абсолютный путь сохранённого файла или null, если картинку не удалось прочитать. */
    suspend fun import(ctx: Context, uri: Uri, isPhoto: Boolean, maxPx: Int): String? =
        withContext(Dispatchers.IO) {
            try {
                val cr = ctx.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    ?: return@withContext null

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

                val file = File(
                    ctx.filesDir,
                    (if (isPhoto) PREFIX_PHOTO else PREFIX_STICKER) + System.currentTimeMillis() +
                        if (isPhoto) ".jpg" else ".png",
                )
                file.outputStream().use {
                    if (isPhoto) bmp.compress(Bitmap.CompressFormat.JPEG, 90, it)
                    else bmp.compress(Bitmap.CompressFormat.PNG, 100, it) // PNG сохраняет прозрачность стикера
                }
                file.absolutePath
            } catch (e: Exception) {
                null
            }
        }

    /** Удаляет сохранённые картинки, кроме перечисленных. */
    suspend fun cleanup(ctx: Context, keep: Set<String>) = withContext(Dispatchers.IO) {
        ctx.filesDir.listFiles()?.forEach {
            val ours = it.name.startsWith(PREFIX_PHOTO) || it.name.startsWith(PREFIX_STICKER)
            if (ours && it.absolutePath !in keep) it.delete()
        }
    }
}
