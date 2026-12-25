package app.jarvis

import android.app.Application
import app.jarvis.agent.Conversation
import app.jarvis.data.JarvisDb
import app.jarvis.data.Memory
import app.jarvis.data.Settings
import app.jarvis.notify.Notifs
import app.jarvis.reminders.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Holds the app-wide singletons. Everything runs in one process, so the notification listener, the triage worker and
 *  the voice overlay all share the same database, settings and conversation. */
class JarvisApp : Application() {
    val db by lazy { JarvisDb.get(this) }
    val settings by lazy { Settings(this) }
    val memory by lazy { Memory(this) }
    val conversation by lazy { Conversation(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Notifs.createChannels(this)
        app.jarvis.update.Updater.restore(this)
        // Daily update check; KEEP means this does not reset the schedule on every start.
        app.jarvis.update.UpdateWorker.schedule(this, settings.autoUpdate)
        // Android drops all alarms when the app is force-stopped. Setting one again replaces it, so this is safe on every start.
        CoroutineScope(Dispatchers.IO).launch { runCatching { ReminderScheduler.rescheduleAll(this@JarvisApp) } }
    }

    companion object {
        lateinit var instance: JarvisApp
            private set
    }
}
