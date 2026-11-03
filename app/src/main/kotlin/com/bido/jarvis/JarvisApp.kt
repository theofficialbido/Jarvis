package com.bido.jarvis

import android.app.Application
import com.bido.jarvis.agent.Conversation
import com.bido.jarvis.data.JarvisDb
import com.bido.jarvis.data.Memory
import com.bido.jarvis.data.Settings
import com.bido.jarvis.notify.Notifs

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
    }

    companion object {
        lateinit var instance: JarvisApp
            private set
    }
}
