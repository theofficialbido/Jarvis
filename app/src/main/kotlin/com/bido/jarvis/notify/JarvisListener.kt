package com.bido.jarvis.notify

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.bido.jarvis.JarvisApp
import com.bido.jarvis.data.InboxItem
import com.bido.jarvis.triage.TriageWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Sees every notification on the phone (once the user grants notification access). Keeps the ones from allowlisted
 * apps in the inbox, remembers their reply actions, and asks the triage worker to rank them.
 */
class JarvisListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = applicationContext as JarvisApp
        val n = sbn.notification ?: return
        if (sbn.packageName == packageName || sbn.isOngoing) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return // "5 new messages" roll-ups
        if (n.category in SKIP_CATEGORIES) return

        app.settings.markSeen(sbn.packageName)
        if (sbn.packageName !in app.settings.allowlist) return

        val content = Extracted.from(n) ?: return
        val reply = ReplyCache.replyAction(n)
        val convKey = reply?.let {
            ReplyCache.put(sbn.packageName, content.chat, it)
            ReplyCache.key(sbn.packageName, content.chat)
        }
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName)

        scope.launch {
            val dao = app.db.inbox()
            // apps re-post the same notification when anything changes; keep each distinct text once
            if (dao.findDuplicate(sbn.key, content.text, System.currentTimeMillis() - 6 * 3_600_000L) != null) return@launch
            dao.insert(
                InboxItem(
                    notifKey = sbn.key, pkg = sbn.packageName, appLabel = label, title = content.chat,
                    text = content.text, postedAt = sbn.postTime, conversationKey = convKey,
                )
            )
            TriageWorker.enqueue(app, immediate = reply != null)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Title and text of a notification. For chats the title is the chat (person or group), the text the new message(s). */
    private class Extracted(val chat: String, val text: String) {
        companion object {
            fun from(n: Notification): Extracted? {
                val e = n.extras
                val conversation = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                val messages = e.getParcelableArray(Notification.EXTRA_MESSAGES)
                    ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
                val text = if (!messages.isNullOrEmpty()) {
                    messages.takeLast(5).joinToString("\n") { m ->
                        val who = m.senderPerson?.name?.toString()
                        if (conversation != null && who != null) "$who: ${m.text}" else m.text.toString()
                    }
                } else {
                    (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString()
                }
                val chat = (conversation ?: title)?.replace(Regex("\\s*\\(\\d+ (new )?messages?\\)$"), "")?.trim()
                if (chat.isNullOrBlank() && text.isNullOrBlank()) return null
                return Extracted(chat ?: "", (text ?: "").take(2000))
            }
        }
    }

    companion object {
        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE, Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_STATUS,
        )
    }
}
