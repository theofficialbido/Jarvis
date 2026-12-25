package app.jarvis.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Settings(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The Claude API key, encrypted with an AES key that never leaves the Android Keystore. */
    var apiKey: String
        get() = prefs.getString("api_key", null)?.let { runCatching { decrypt(it) }.getOrNull() } ?: ""
        set(v) = prefs.edit().putString("api_key", if (v.isBlank()) null else encrypt(v.trim())).apply()

    var agentModel: String
        get() = prefs.getString("agent_model", MODEL_SONNET) ?: MODEL_SONNET
        set(v) = prefs.edit().putString("agent_model", v).apply()

    /** Optional: what Jarvis should call the user. Empty means no name is used. */
    var userName: String
        get() = prefs.getString("user_name", "") ?: ""
        set(v) = prefs.edit().putString("user_name", v.trim()).apply()

    var speakReplies: Boolean
        get() = prefs.getBoolean("speak", true)
        set(v) = prefs.edit().putBoolean("speak", v).apply()

    /** The language Jarvis listens for: [LANG_EN] or [LANG_AR]. Replies follow whatever language you actually speak. */
    var voiceLanguage: String
        get() = prefs.getString("voice_lang", LANG_EN) ?: LANG_EN
        set(v) = prefs.edit().putString("voice_lang", v).apply()

    /** Recognition locale used for Arabic. Recognition is much better when it matches the dialect you speak. */
    var arabicDialect: String
        get() = prefs.getString("ar_dialect", ARABIC_DIALECTS.first().first) ?: ARABIC_DIALECTS.first().first
        set(v) = prefs.edit().putString("ar_dialect", v).apply()

    /** The BCP-47 tag handed to the speech recognizer. */
    val recognitionTag: String
        get() = if (voiceLanguage == LANG_AR) arabicDialect else {
            val l = java.util.Locale.getDefault()
            if (l.language == "en") l.toLanguageTag() else "en-US"
        }

    /** Apps whose notifications Jarvis keeps and sends to Claude for ranking. Everything else is ignored. */
    var allowlist: Set<String>
        get() = prefs.getStringSet("allowlist", null)?.toSet() ?: DEFAULT_ALLOWLIST
        set(v) = prefs.edit().putStringSet("allowlist", v).apply()

    /** Every app that posted a notification since install, so Settings can offer it for the allowlist. */
    val seenPackages: Set<String>
        get() = prefs.getStringSet("seen", emptySet())?.toSet() ?: emptySet()

    fun markSeen(pkg: String) {
        val s = seenPackages
        if (pkg !in s) prefs.edit().putStringSet("seen", s + pkg).apply()
    }

    /** Update checks: automatic checking (default on), when we last checked, the version the user skipped, and the latest release found. */
    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto_update", true)
        set(v) = prefs.edit().putBoolean("auto_update", v).apply()
    var lastUpdateCheck: Long
        get() = prefs.getLong("update_checked", 0L)
        set(v) = prefs.edit().putLong("update_checked", v).apply()
    var skippedVersion: String
        get() = prefs.getString("update_skipped", "") ?: ""
        set(v) = prefs.edit().putString("update_skipped", v).apply()
    /** The latest release JSON, when it is newer than the installed version. */
    var availableUpdate: String?
        get() = prefs.getString("update_available", null)
        set(v) = prefs.edit().putString("update_available", v).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(c.doFinal(bytes, 12, bytes.size - 12))
    }

    companion object {
        private const val ALIAS = "jarvis_api_key"

        /** Whether [key] can be sent as a header. Hidden characters from copying would make every request fail. */
        fun usableKey(key: String): Boolean = key.trim().let { k -> k.isNotEmpty() && k.all { it in '!'..'~' } }
        const val MODEL_SONNET = "claude-sonnet-5-5"
        const val MODEL_OPUS = "claude-opus-5-5"
        const val MODEL_HAIKU = "claude-haiku-5-5"

        const val LANG_EN = "en"
        const val LANG_AR = "ar"
        val ARABIC_DIALECTS = listOf(
            "ar-SA" to "Saudi / Gulf",
            "ar-AE" to "Emirati",
            "ar-KW" to "Kuwaiti",
            "ar-EG" to "Egyptian",
            "ar-JO" to "Jordanian / Palestinian",
            "ar-LB" to "Lebanese / Syrian",
            "ar-IQ" to "Iraqi",
            "ar-MA" to "Moroccan",
        )

        val DEFAULT_ALLOWLIST = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "com.google.android.gm", "com.microsoft.office.outlook",
            "com.google.android.apps.messaging", "com.samsung.android.messaging", "org.telegram.messenger",
            "com.instagram.android", "com.facebook.orca", "com.Slack", "com.microsoft.teams", "com.discord",
            "com.snapchat.android", "com.linkedin.android", "com.google.android.calendar",
            "com.samsung.android.calendar", "app.todo", "app.budgetsync",
        )
    }
}
