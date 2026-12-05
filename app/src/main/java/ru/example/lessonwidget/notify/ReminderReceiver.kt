package ru.example.lessonwidget.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import ru.example.lessonwidget.widget.WidgetUpdater

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ReminderScheduler.ACTION_REMIND -> {
                val subject = intent.getStringExtra(ReminderScheduler.EXTRA_SUBJECT) ?: return
                NotificationHelper.showLessonReminder(
                    context, subject,
                    intent.getStringExtra(ReminderScheduler.EXTRA_ROOM),
                    intent.getIntExtra(ReminderScheduler.EXTRA_ID, 0),
                )
            }
            ReminderScheduler.ACTION_ROLLOVER -> {
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                    try {
                        WidgetUpdater.updateAll(context, rescheduleReminders = true)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
