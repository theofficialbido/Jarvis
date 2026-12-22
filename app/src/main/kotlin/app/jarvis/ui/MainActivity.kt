package app.jarvis.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.jarvis.JarvisApp
import app.jarvis.voice.AssistActivity

class MainActivity : ComponentActivity() {
    private var tab by mutableIntStateOf(TAB_INBOX)

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as JarvisApp
        tab = savedInstanceState?.getInt(EXTRA_TAB) ?: intent.getIntExtra(EXTRA_TAB, TAB_INBOX)

        // Ask once for everything up front; Settings shows what is still missing.
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (!prefs.getBoolean("asked_permissions", false)) {
            prefs.edit().putBoolean("asked_permissions", true).apply()
            askPermissions.launch(RUNTIME_PERMISSIONS)
        }

        setContent {
            JarvisTheme {
                val resumed = rememberResumeTick()
                var draft by rememberSaveable { mutableStateOf("") } // here, so it survives switching tabs
                val hasKey = remember(resumed, tab) { app.settings.apiKey.isNotBlank() }
                UpdatePrompt(app)
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(tab == TAB_INBOX, { tab = TAB_INBOX }, { Icon(Icons.Default.Inbox, null) }, label = { Text("Inbox") })
                            NavigationBarItem(tab == TAB_CHAT, { tab = TAB_CHAT }, { Icon(Icons.AutoMirrored.Filled.Chat, null) }, label = { Text("Chat") })
                            NavigationBarItem(tab == TAB_SETTINGS, { tab = TAB_SETTINGS }, { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
                        }
                    },
                    floatingActionButton = {
                        if (tab != TAB_SETTINGS && hasKey) FloatingActionButton(onClick = ::openVoice) { Icon(Icons.Default.Mic, "Talk to Jarvis") }
                    },
                ) { pad ->
                    val m = Modifier.padding(pad).consumeWindowInsets(pad)
                    when (tab) {
                        TAB_INBOX, TAB_CHAT -> when {
                            !hasKey -> WelcomeScreen(m) { tab = TAB_SETTINGS }
                            tab == TAB_INBOX -> InboxScreen(app, m) { ask -> app.conversation.send(ask); tab = TAB_CHAT }
                            else -> ChatScreen(app, m, draft, { draft = it }, onMic = ::openVoice)
                        }
                        else -> SettingsScreen(app, m, requestPermissions = { askPermissions.launch(RUNTIME_PERMISSIONS) })
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_TAB, tab)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_TAB)) tab = intent.getIntExtra(EXTRA_TAB, TAB_INBOX)
    }

    private fun openVoice() {
        startActivity(Intent(this, AssistActivity::class.java).setAction(AssistActivity.ACTION_LISTEN))
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_INBOX = 0
        const val TAB_CHAT = 1
        const val TAB_SETTINGS = 2

        val RUNTIME_PERMISSIONS: Array<String> = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_CALENDAR)
            add(Manifest.permission.WRITE_CALENDAR)
            add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
}
