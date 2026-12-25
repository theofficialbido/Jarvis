package app.jarvis.agent.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import app.jarvis.JarvisApp
import app.jarvis.agent.JarvisTool
import app.jarvis.agent.Risk
import app.jarvis.agent.ToolError
import app.jarvis.notify.ReplyCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val WHATSAPP = setOf("com.whatsapp", "com.whatsapp.w4b")

class WhatsAppReply(private val app: JarvisApp) : JarvisTool(
    "whatsapp_reply",
    "Reply in an existing chat, through its notification's reply box: a WhatsApp chat by name, or a chat in any messaging app by inbox_id. Only works for chats with a recent notification (inbox_query canReply). Needs the user's confirmation.",
    """{"type":"object","properties":{
        "chat":{"type":"string","description":"Chat name as shown in the notification (person or group)"},
        "inbox_id":{"type":"integer","description":"Alternatively, the inbox item id to reply to"},
        "message":{"type":"string","description":"The exact message to send"}},"required":["message"]}""",
    Risk.CONFIRM,
) {
    override val label = "Sending your reply"
    override val editableField = "message"

    override suspend fun precheck(input: JSONObject): String? {
        val entry = if (input.has("inbox_id")) {
            val item = app.db.inbox().byId(input.getLong("inbox_id")) ?: return "No inbox item ${input.getLong("inbox_id")}."
            item.conversationKey?.let { ReplyCache.get(it) }
                ?: return "That notification can't be replied to any more." + (if (item.pkg in WHATSAPP) " Use whatsapp_send_new instead." else "")
        } else {
            val chat = input.optString("chat").takeIf { it.isNotBlank() } ?: return "Give either chat or inbox_id."
            val matches = ReplyCache.findByChat(chat, WHATSAPP)
            when {
                matches.isEmpty() -> return "No recent WhatsApp notification from \"$chat\", so I can't reply in that chat. Use whatsapp_send_new instead."
                matches.map { it.chat }.distinct().size > 1 -> return "Several chats match \"$chat\": ${matches.map { it.chat }.distinct().joinToString()}. Ask the user which one."
                matches.size > 1 -> return "${matches.size} different chats are called \"${matches.first().chat}\". Find the right message with inbox_query, or ask the user, and reply with its inbox_id."
                else -> matches.first()
            }
        }
        input.put("_key", entry.key).put("_chat", entry.chat).put("_app", appLabel(entry.pkg))
        return null
    }

    private fun appLabel(pkg: String): String = when (pkg) {
        "com.whatsapp" -> "WhatsApp"
        "com.whatsapp.w4b" -> "WhatsApp Business"
        else -> runCatching { app.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)
    }

    override fun describe(input: JSONObject) = "Reply to ${input.optString("_chat")} on ${input.optString("_app")}: \"${input.getString("message")}\""

    override suspend fun run(input: JSONObject): String {
        val key = input.getString("_key")
        val entry = ReplyCache.get(key) ?: throw ToolError("That chat's notification expired before you confirmed. Ask me to send it as a new message.")
        val msg = input.getString("message").trim()
        if (msg.isEmpty()) throw ToolError("The message is empty.")
        withContext(Dispatchers.Main) { ReplyCache.send(app, entry, msg) }
        app.db.inbox().closeConversation(key)
        return "Sent to ${entry.chat}."
    }
}

class WhatsAppSendNew(private val app: JarvisApp) : JarvisTool(
    "whatsapp_send_new",
    "Start a WhatsApp message to a contact (looked up in the phone's contacts) or a phone number. Opens WhatsApp with the text filled in; the user taps send. Needs the user's confirmation.",
    """{"type":"object","properties":{
        "contact":{"type":"string","description":"Contact name as saved in the phone"},
        "phone":{"type":"string","description":"Alternatively a phone number in international format, e.g. +447700900123"},
        "message":{"type":"string"}},"required":["message"]}""",
    Risk.CONFIRM,
) {
    override val label = "Opening WhatsApp"
    override val editableField = "message"

    override suspend fun precheck(input: JSONObject): String? = withContext(Dispatchers.IO) {
        if (whatsappPackage(app) == null) return@withContext "WhatsApp isn't installed."
        val phone = input.optString("phone").takeIf { it.isNotBlank() }
        if (phone != null) {
            val digits = phoneDigits(phone)
                ?: return@withContext "phone must be a number in international format, like +447700900123."
            input.put("_phone", digits); input.put("_name", "+$digits") // the card shows the number that is really opened
            return@withContext null
        }
        val name = input.optString("contact").takeIf { it.isNotBlank() } ?: return@withContext "Give either contact or phone."
        if (app.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return@withContext "Contacts permission isn't granted. Open Jarvis, Settings, and allow Contacts."
        val found = lookup(name)
        val names = found.map { it.first }.distinct()
        when {
            found.isEmpty() -> "No contact matches \"$name\"."
            names.size > 1 && names.none { it.equals(name, ignoreCase = true) } ->
                "Several contacts match \"$name\": ${names.take(6).joinToString()}. Ask the user which one."
            else -> {
                val best = found.firstOrNull { it.first.equals(name, ignoreCase = true) } ?: found.first()
                val digits = phoneDigits(best.second) ?: return@withContext "The number saved for ${best.first} can't be used with WhatsApp."
                input.put("_name", best.first); input.put("_phone", digits)
                if (!best.second.trim().startsWith("+") && !best.second.trim().startsWith("00"))
                    input.put("_note", "The saved number has no country code, so WhatsApp may not find it.")
                null
            }
        }
    }

    override fun describe(input: JSONObject) = "Open WhatsApp to ${input.optString("_name")} with: \"${input.getString("message")}\""

    override suspend fun run(input: JSONObject): String {
        val pkg = whatsappPackage(app) ?: throw ToolError("WhatsApp isn't installed.")
        val uri = Uri.parse("https://api.whatsapp.com/send?phone=${input.getString("_phone")}&text=${Uri.encode(input.getString("message"))}")
        withContext(Dispatchers.Main) {
            app.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return "Opened WhatsApp with the message to ${input.optString("_name")} ready. Tap send." +
            (input.optString("_note").takeIf { it.isNotBlank() }?.let { " $it" } ?: "")
    }

    /** (display name, number), mobile numbers first. */
    private fun lookup(name: String): List<Pair<String, String>> {
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(name))
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
        )
        val out = mutableListOf<Triple<String, String, Int>>()
        app.contentResolver.query(uri, proj, null, null, null)?.use { c ->
            while (c.moveToNext() && out.size < 30) out += Triple(c.getString(0) ?: "", c.getString(1) ?: "", c.getInt(2))
        }
        return out.filter { it.second.isNotBlank() }
            .sortedBy { if (it.third == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) 0 else 1 }
            .map { it.first to it.second }
    }
}

/** The digits of a phone number as WhatsApp's link wants them, or null when [s] is not one. */
internal fun phoneDigits(s: String): String? {
    // address books add spaces, brackets and invisible direction marks
    val t = s.filterNot { it.isWhitespace() || it in "()-./" || it.category == CharCategory.FORMAT }.removePrefix("+")
    if (t.isEmpty() || !t.all { it.isDigit() }) return null
    return t.map { it.digitToInt() }.joinToString("").removePrefix("00").takeIf { it.length in 7..15 }
}

private fun whatsappPackage(ctx: Context): String? = WHATSAPP.firstOrNull {
    runCatching { ctx.packageManager.getPackageInfo(it, 0) }.isSuccess
}
