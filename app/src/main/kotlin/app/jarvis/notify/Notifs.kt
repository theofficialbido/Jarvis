package app.jarvis.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.app.Notification
import androidx.core.app.NotificationManagerCompat
import app.jarvis.R
import app.jarvis.data.InboxItem
import app.jarvis.data.Reminder
import app.jarvis.reminders.ReminderReceiver
import app.jarvis.ui.MainActivity

/** Jarvis's own notifications: urgent inbox alerts and reminders. */
object Notifs {
    const val CH_URGENT = "urgent"
    const val CH_REMINDERS = "reminders"
    const val CH_UPDATES = "updates"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_URGENT, "Urgent notifications", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "When Jarvis ranks something as urgent" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Reminders you set with Jarvis" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_UPDATES, "App updates", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "When a new version of Jarvis is available" }
        )
    }

    fun postUpdate(ctx: Context, version: String) {
        if (!allowed(ctx)) return
        val n = Notification.Builder(ctx, CH_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Jarvis $version is available")
            .setContentText("Tap to see what is new and update.")
            .setContentIntent(PendingIntent.getActivity(
                ctx, 7001, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_SETTINGS),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(7001, n)
    }

    /** Whether Jarvis may show notifications. The permission only exists from Android 13; this works on every version. */
    fun allowed(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private fun openInbox(ctx: Context, request: Int) = PendingIntent.getActivity(
        ctx, request, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_INBOX),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun postUrgent(ctx: Context, item: InboxItem) {
        if (!allowed(ctx)) return
        val n = Notification.Builder(ctx, CH_URGENT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Urgent · ${item.appLabel}: ${item.title}")
            .setContentText(item.summary.ifBlank { item.text })
            .setStyle(Notification.BigTextStyle().bigText(listOf(item.summary, item.suggestedAction).filter { it.isNotBlank() }.joinToString("\n")))
            .setContentIntent(openInbox(ctx, item.id.toInt()))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(("u" + item.id).hashCode(), n)
    }

    fun postReminder(ctx: Context, r: Reminder) {
        if (!allowed(ctx)) return
        val snooze = PendingIntent.getBroadcast(
            ctx, r.id.toInt(),
            Intent(ctx, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_SNOOZE).putExtra(ReminderReceiver.EXTRA_ID, r.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Reminder")
            .setContentText(r.text)
            .setStyle(Notification.BigTextStyle().bigText(r.text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .addAction(Notification.Action.Builder(null, "Snooze 10 min", snooze).build())
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(reminderNotifId(r.id), n)
    }

    fun reminderNotifId(id: Long) = ("r$id").hashCode()
}
