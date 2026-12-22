package app.jarvis.notify

import android.app.Notification
import android.app.Person
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.jarvis.JarvisApp
import app.jarvis.data.InboxItem
import app.jarvis.triage.TriageWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sees every notification on the phone (once the user grants notification access). Keeps the ones from allowlisted
 * apps in the inbox, remembers their reply actions, and asks the triage worker to rank them.
 */
class JarvisListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storing = Mutex()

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
            val since = System.currentTimeMillis() - 6 * 3_600_000L
            storing.withLock {
                // apps re-post the same notification when anything changes; keep each distinct text, or chat message, once
                val text = if (content.messages != null) {
                    ChatText.join(ChatText.fresh(content.messages, dao.recentTexts(sbn.key, since))).ifEmpty { return@launch }
                } else {
                    if (dao.findDuplicate(sbn.key, content.text, since) != null) return@launch
                    content.text
                }
                dao.insert(
                    InboxItem(
                        notifKey = sbn.key, pkg = sbn.packageName, appLabel = label, title = content.chat,
                        text = text, postedAt = sbn.postTime, conversationKey = convKey,
                    )
                )
            }
            TriageWorker.enqueue(app, immediate = reply != null)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Title and text of a notification. For chats the title is the chat (person or group), and [messages] what others wrote. */
    private class Extracted(val chat: String, val text: String, val messages: List<String>?) {
        companion object {
            fun from(n: Notification): Extracted? {
                val e = n.extras
                val conversation = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                val messages = readMessages(e).takeIf { list -> list.any { it.text.isNotBlank() } }
                    ?.let { ChatText.lines(it, group = conversation != null) }
                val text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString()
                val chat = (conversation ?: title)?.replace(Regex("\\s*\\(\\d+ (new )?messages?\\)$"), "")?.trim()
                if (chat.isNullOrBlank() && text.isNullOrBlank()) return null
                return Extracted(chat ?: "", (text ?: "").take(2000), messages)
            }

            /** The messages of a chat notification. One without a sender, or sent by the phone's owner, is the user's own. */
            private fun readMessages(e: Bundle): List<ChatText.Message> {
                val raw = e.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
                if (Build.VERSION.SDK_INT >= 30) {
                    @Suppress("DEPRECATION")
                    val me = e.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON)
                    return Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw).map { m ->
                        val who = m.senderPerson
                        val own = who == null || (me != null &&
                            if (who.key != null && me.key != null) who.key == me.key else who.name != null && who.name.toString() == me.name?.toString())
                        ChatText.Message(who?.name?.toString(), m.text?.toString().orEmpty(), own)
                    }
                }
                // before Android 11 there is no public way to read them, but the bundles have the same fields
                val me = e.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()
                return raw.filterIsInstance<Bundle>().map { m ->
                    val who = m.getCharSequence("sender")?.toString()
                    ChatText.Message(who, m.getCharSequence("text")?.toString().orEmpty(), who == null || who == me)
                }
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
