package com.bido.jarvis.reminders

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.bido.jarvis.JarvisApp
import com.bido.jarvis.data.Reminder
import com.bido.jarvis.notify.Notifs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object ReminderScheduler {
    private fun intent(ctx: Context, id: Long) = PendingIntent.getBroadcast(
        ctx, id.toInt(),
        Intent(ctx, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_FIRE).putExtra(ReminderReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Returns false when the alarm could only be inexact (exact alarms not allowed on this Android 12 phone). */
    fun schedule(ctx: Context, r: Reminder): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, intent(ctx, r.id))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, intent(ctx, r.id))
        return exact
    }

    fun cancel(ctx: Context, id: Long) = ctx.getSystemService(AlarmManager::class.java).cancel(intent(ctx, id))

    suspend fun rescheduleAll(app: JarvisApp) {
        val now = System.currentTimeMillis()
        for (r in app.db.reminders().upcoming()) {
            // missed while the phone was off: fire it now rather than never
            schedule(app, if (r.at < now) r.copy(at = now + 5_000) else r)
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext as JarvisApp
        val id = intent.getLongExtra(EXTRA_ID, -1)
        if (id < 0) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = app.db.reminders()
                val r = dao.byId(id) ?: return@launch
                when (intent.action) {
                    ACTION_FIRE -> {
                        if (r.done) return@launch
                        dao.markDone(id)
                        Notifs.postReminder(app, r)
                    }
                    ACTION_SNOOZE -> {
                        app.getSystemService(NotificationManager::class.java).cancel(Notifs.reminderNotifId(id))
                        val again = r.copy(at = System.currentTimeMillis() + 10 * 60_000, done = false)
                        dao.update(again)
                        ReminderScheduler.schedule(app, again)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "com.bido.jarvis.REMINDER_FIRE"
        const val ACTION_SNOOZE = "com.bido.jarvis.REMINDER_SNOOZE"
        const val EXTRA_ID = "id"
    }
}

/** Alarms do not survive a reboot, so they are set again at boot (and when exact-alarm permission changes). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderScheduler.rescheduleAll(ctx.applicationContext as JarvisApp)
            } finally {
                pending.finish()
            }
        }
    }
}
