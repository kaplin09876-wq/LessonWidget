package ru.example.lessonwidget.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ru.example.lessonwidget.ui.MainActivity

object NotificationHelper {
    const val CHANNEL_ID = "lesson_reminders"
    private const val NOTIFICATION_BASE_ID = 2000

    fun ensureChannel(ctx: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID, "Напоминания об уроках", NotificationManager.IMPORTANCE_HIGH,
        ).apply { description = "Уведомление за 2 минуты до начала урока" }
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** @return true, если уведомление отправлено; false — нет разрешения/уведомления отключены. */
    @SuppressLint("MissingPermission") // разрешение проверяется вручную ниже
    fun showLessonReminder(ctx: Context, subject: String, room: String?, id: Int): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return false
        ensureChannel(ctx)

        val text = if (room != null) "Через 2 минуты начнется $subject в кабинете $room"
        else "Через 2 минуты начнется $subject"
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Скоро урок!")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nm.notify(NOTIFICATION_BASE_ID + id, notification)
        return true
    }
}
