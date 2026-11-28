package ir.ghezijoon.app.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import ir.ghezijoon.app.ui.ReminderActivity

object NotificationHelper {
    const val CHANNEL = "medication_reminders"
    const val FOREGROUND_ID = 7102

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(CHANNEL, "یادآوری دارو", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "یادآوری فوری زمان مصرف دارو"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(false)
                // Audio is played by the foreground service; the notification must not mask it.
                setSound(null, null)
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
            AlarmDiagnostics.record(context, "notification_channel_ready", detail = "id=$CHANNEL importance=HIGH")
        }
    }

    fun show(context: Context, key: String, name: String, followUp: Boolean = false, isTest: Boolean = false) {
        createChannels(context)
        val fullScreen = PendingIntent.getActivity(
            context, requestCode(key, "SCREEN"),
            Intent(context, ReminderActivity::class.java)
                .setAction("ir.ghezijoon.app.REMINDER:$key")
                .setData(Uri.parse("ghezijoon://reminder/${Uri.encode(key)}"))
                .putExtra(ReminderScheduler.EXTRA_KEY, key)
                .putExtra(ReminderScheduler.EXTRA_NAME, name)
                .putExtra("is_test", isTest)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (isTest) "تست یادآوری قزی جون" else "مامان جان، وقت داروهاته ❤️"
        val body = when {
            isTest -> "آزمون واقعی آلارم اندروید؛ برای پایان، یکی از گزینه‌ها را بزنید."
            followUp -> "$name • هنوز پاسخی ثبت نشده؛ یادآوری دوباره"
            else -> name
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .setOngoing(true)
            .setShowWhen(true)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .addAction(action(context, key, name, "TAKEN", "مصرف کردم", android.R.drawable.checkbox_on_background, isTest))
            .addAction(action(context, key, name, "SNOOZE", "۱۰ دقیقه بعد", android.R.drawable.ic_menu_recent_history, isTest))
            .addAction(action(context, key, name, "DECLINED", "مصرف نکردم", android.R.drawable.ic_delete, isTest))
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(notificationId(key), notification)
            AlarmDiagnostics.record(context, "notification_displayed", key, "followUp=$followUp test=$isTest")
        } catch (e: Exception) {
            AlarmDiagnostics.error(context, "notification_display_failed", key, e)
            throw e
        }
    }

    fun foreground(context: Context, key: String?, name: String?): Notification {
        createChannels(context)
        val open = PendingIntent.getActivity(
            context, 7103,
            Intent(context, ReminderActivity::class.java)
                .setAction("ir.ghezijoon.app.FOREGROUND_REMINDER")
                .putExtra(ReminderScheduler.EXTRA_KEY, key)
                .putExtra(ReminderScheduler.EXTRA_NAME, name ?: "دارو"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("یادآوری دارو")
            .setContentText(name ?: "در حال آماده‌سازی یادآوری")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun action(context: Context, key: String, name: String, status: String, title: String, icon: Int, isTest: Boolean): NotificationCompat.Action {
        val intent = Intent(context, ActionReceiver::class.java)
            .setAction("ir.ghezijoon.app.ACTION:$status:$key")
            .setData(Uri.parse("ghezijoon://action/$status/${Uri.encode(key)}"))
            .putExtra(ReminderScheduler.EXTRA_KEY, key)
            .putExtra(ReminderScheduler.EXTRA_NAME, name)
            .putExtra("status", status)
            .putExtra("is_test", isTest)
        val pending = PendingIntent.getBroadcast(
            context, requestCode(key, status), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Action.Builder(icon, title, pending).build()
    }

    fun clear(context: Context, key: String) {
        try {
            context.getSystemService(NotificationManager::class.java).cancel(notificationId(key))
            AlarmDiagnostics.record(context, "notification_canceled", key)
        } catch (e: Exception) { AlarmDiagnostics.error(context, "notification_cancel_failed", key, e) }
    }

    private fun notificationId(key: String) = key.hashCode()
    private fun requestCode(key: String, action: String) = 31 * key.hashCode() + action.hashCode()
}
