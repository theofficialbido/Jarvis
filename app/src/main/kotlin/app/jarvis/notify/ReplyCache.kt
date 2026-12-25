package app.jarvis.notify

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import java.util.concurrent.ConcurrentHashMap

/**
 * The "Reply" actions of recent message notifications (WhatsApp and friends), kept in memory. Sending text through
 * one is exactly what typing into the notification's reply box does, so it works without any WhatsApp API. The
 * actions die with the process, which is fine: a reply only makes sense for a recent message anyway.
 */
object ReplyCache {
    /** [key] is the notification's own key, which stays the same for one chat. Names are not enough: two chats can share one. */
    class Entry(val key: String, val pkg: String, val chat: String, val action: Notification.Action, val at: Long)

    private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
    private val map = ConcurrentHashMap<String, Entry>()

    fun put(key: String, pkg: String, chat: String, action: Notification.Action, now: Long = System.currentTimeMillis()) {
        map.values.removeIf { now - it.at >= MAX_AGE_MS }
        map[key] = Entry(key, pkg, chat, action, now)
    }

    fun get(key: String): Entry? = map[key]?.takeIf { System.currentTimeMillis() - it.at < MAX_AGE_MS }
    fun has(key: String) = get(key) != null

    /** Chats whose name contains [name] (case-insensitive), newest first; an exact match wins outright. */
    fun findByChat(name: String, packages: Set<String>? = null): List<Entry> {
        val n = name.trim().lowercase()
        val live = map.values.filter { System.currentTimeMillis() - it.at < MAX_AGE_MS && (packages == null || it.pkg in packages) }
        return live.filter { it.chat.lowercase() == n }.ifEmpty { live.filter { it.chat.lowercase().contains(n) } }.sortedByDescending { it.at }
    }

    fun send(ctx: Context, entry: Entry, message: String) {
        val inputs = entry.action.remoteInputs ?: error("That notification has no reply box.")
        val results = Bundle()
        inputs.forEach { results.putCharSequence(it.resultKey, message) }
        val fill = Intent()
        RemoteInput.addResultsToIntent(inputs, fill, results)
        entry.action.actionIntent.send(ctx, 0, fill)
    }

    /** The free-text reply action of a notification, if it has one. */
    fun replyAction(n: Notification): Notification.Action? = n.actions?.firstOrNull { a ->
        a.remoteInputs?.any { it.allowFreeFormInput } == true
    }
}
