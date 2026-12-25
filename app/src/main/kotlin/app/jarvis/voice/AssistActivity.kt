package app.jarvis.voice

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.jarvis.JarvisApp
import app.jarvis.data.Settings as JarvisSettings
import app.jarvis.ui.ChatBubble
import app.jarvis.ui.JarvisTheme
import app.jarvis.ui.MainActivity
import app.jarvis.ui.PendingCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The push-to-talk sheet. Opened by the assistant gesture (long-press power/home once Jarvis is the default
 * assistant), the Quick Settings tile, the widget or the launcher shortcut. It starts listening straight away,
 * speaks the reply, and listens again when Jarvis asked a question or an action waits for a yes/no.
 *
 * On a locked phone nothing is sent until the user unlocks, so nobody can read messages or send anything from the
 * lock screen.
 */
class AssistActivity : ComponentActivity() {
    private val app get() = application as JarvisApp
    private lateinit var listener: Listener
    private lateinit var speaker: Speaker

    private var partial by mutableStateOf("")
    private var listening by mutableStateOf(false)
    private var level by mutableFloatStateOf(0f)
    private var hint by mutableStateOf<String?>(null)
    private var arabic by mutableStateOf(false)
    private var lastActivity = System.currentTimeMillis()
    /** [locked], as state the sheet can draw from. */
    private var lockedView by mutableStateOf(true)
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) { lockedView = locked }
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening() else hint = "Jarvis needs microphone access to hear you. You can still type."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        listener = Listener(
            this,
            onPartial = { partial = it },
            onFinal = { text -> listening = false; partial = ""; submit(text) },
            onError = { msg -> listening = false; partial = ""; hint = msg },
            onLevel = { level = it },
        )
        lockedView = locked
        ContextCompat.registerReceiver(this, unlockReceiver, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED)
        speaker = Speaker(this) { msg -> runOnUiThread { hint = msg } }
        arabic = app.settings.voiceLanguage == JarvisSettings.LANG_AR

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.conversation.replies.collect { onReply(it) }
            }
        }
        // close by itself after a minute with nothing happening
        lifecycleScope.launch {
            while (true) {
                delay(5_000)
                val idle = System.currentTimeMillis() - lastActivity > IDLE_CLOSE_MS
                if (idle && !listening && app.conversation.status.value == null) finish()
            }
        }

        setContent { JarvisTheme { Sheet() } }
        if (savedInstanceState?.getBoolean(STATE_LISTENING) != false) listen()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_LISTENING, listening) // turning the phone restarts the recording
    }

    override fun onResume() {
        super.onResume()
        lockedView = locked
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        lockedView = locked
        listen() // pressed the shortcut again while open
    }

    override fun onStop() {
        super.onStop()
        // Leaving the sheet (home, or Jarvis opened WhatsApp) ends the session.
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        unregisterReceiver(unlockReceiver)
        listener.destroy()
        speaker.shutdown()
        super.onDestroy()
    }

    private fun touch() { lastActivity = System.currentTimeMillis() }

    private fun listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListening()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startListening() {
        touch()
        speaker.stop()
        hint = null
        partial = ""
        listening = true
        listener.start(app.settings.recognitionTag)
    }

    private fun stopListening() {
        listener.stop()
        listening = false
    }

    /** The user chose to type or tap instead: whatever the mic heard must not be sent as well. */
    private fun cancelListening() {
        listener.cancel()
        listening = false
        partial = ""
    }

    private val locked get() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** Runs [block] now, or after the user unlocks the phone. */
    private fun whenUnlocked(block: () -> Unit) {
        if (!locked) return block()
        hint = "Unlock to continue"
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { hint = null; lockedView = false; block() }
            override fun onDismissCancelled() { hint = "Unlock your phone so Jarvis can help." }
            override fun onDismissError() { hint = "Unlock your phone so Jarvis can help." }
        })
    }

    private fun submit(text: String) {
        touch()
        whenUnlocked { app.conversation.send(text) }
    }

    private fun submitTyped(text: String) {
        cancelListening()
        submit(text)
    }

    private fun onReply(reply: String) {
        touch()
        if (locked) return // shown once unlocked, never read out on the lock screen
        val followUp = reply.trim().endsWith("?") || app.conversation.pending.value.isNotEmpty()
        if (app.settings.speakReplies) {
            speaker.speak(reply) { runOnUiThread { if (followUp && !isFinishing) listen() } }
        } else if (followUp) listen()
    }

    @Composable
    private fun Sheet() {
        val entries by app.conversation.entries.collectAsState()
        val pending by app.conversation.pending.collectAsState()
        val status by app.conversation.status.collectAsState()
        var typed by rememberSaveable { mutableStateOf("") }
        val scroll = rememberScrollState()
        LaunchedEffect(entries.size, pending.size, partial) { scroll.animateScrollTo(scroll.maxValue) }

        Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { finish() },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                tonalElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
                    .clickable(remember { MutableInteractionSource() }, null) {} // taps inside don't close
                    .imePadding(),
            ) {
                Column(Modifier.navigationBarsPadding().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Jarvis", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            when {
                                listening -> if (arabic) "  أسمعك…" else "  Listening…"
                                status != null -> "  $status…"
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        // which language to listen for; tapping while listening restarts in the new language
                        FilterChip(
                            selected = arabic,
                            onClick = {
                                arabic = !arabic
                                app.settings.voiceLanguage = if (arabic) JarvisSettings.LANG_AR else JarvisSettings.LANG_EN
                                if (listening) { cancelListening(); listen() }
                            },
                            label = { Text(if (arabic) "عربي" else "EN") },
                        )
                        IconButton(onClick = {
                            startActivity(Intent(this@AssistActivity, MainActivity::class.java)
                                .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_CHAT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Icon(Icons.Default.OpenInFull, "Open Jarvis") }
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.Close, "Close") }
                    }

                    // weight: the header and the input row get their space first
                    Column(Modifier.weight(1f, fill = false).heightIn(max = 380.dp).verticalScroll(scroll)) {
                        if (!lockedView) entries.takeLast(6).forEach { ChatBubble(it) }
                        else if (entries.isNotEmpty() || pending.isNotEmpty()) {
                            Text("Unlock to see your conversation.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp))
                        }
                        if (partial.isNotBlank()) {
                            Text(partial, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                        }
                        if (!lockedView) pending.forEach { a ->
                            PendingCard(a, app.conversation.draft(a.id),
                                onEdit = { touch(); if (listening) cancelListening(); app.conversation.edit(a.id, it) },
                                onConfirm = { edited -> touch(); cancelListening(); whenUnlocked { app.conversation.confirm(a.id, edited) } },
                                onCancel = { touch(); cancelListening(); whenUnlocked { app.conversation.cancel(a.id) } })
                        }
                        if (entries.isEmpty() && partial.isBlank() && !listening && hint == null) {
                            Text("Tap the mic and ask me anything: plans, reminders, your inbox, your budget.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                        }
                    }
                    hint?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 6.dp))
                    }

                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            typed, { typed = it; touch(); if (listening) cancelListening() }, Modifier.weight(1f),
                            placeholder = { Text(if (arabic) "أو اكتب…" else "Or type…") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { if (typed.isNotBlank()) { submitTyped(typed); typed = "" } }),
                            trailingIcon = if (typed.isNotBlank()) { { IconButton({ submitTyped(typed); typed = "" }) { Icon(Icons.AutoMirrored.Filled.Send, "Send") } } } else null,
                        )
                        MicButton(listening, level) { if (listening) stopListening() else listen() }
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_LISTEN = "app.jarvis.LISTEN"
        private const val STATE_LISTENING = "listening"
        private const val IDLE_CLOSE_MS = 60_000L
    }
}

@Composable
fun MicButton(listening: Boolean, level: Float, onClick: () -> Unit) {
    val pulse by animateFloatAsState(if (listening) 1f + level * 0.25f else 1f, label = "mic")
    Box(contentAlignment = Alignment.Center) {
        if (listening) {
            Box(Modifier.size(64.dp).scale(pulse).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), CircleShape))
        }
        FilledIconButton(onClick = onClick, modifier = Modifier.size(56.dp),
            colors = IconButtonDefaults.filledIconButtonColors()) {
            Icon(if (listening) Icons.Default.Stop else Icons.Default.Mic, if (listening) "Stop" else "Talk")
        }
    }
}
