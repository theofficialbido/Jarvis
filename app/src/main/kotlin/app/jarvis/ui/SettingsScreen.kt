package app.jarvis.ui

import android.Manifest
import android.app.AlarmManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.jarvis.JarvisApp
import app.jarvis.agent.tools.AppApi
import app.jarvis.data.Memory
import app.jarvis.data.Settings as JarvisSettings
import java.time.LocalDate

/** Increments every time the screen resumes, so permission states are re-read after visiting system settings. */
@Composable
fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return tick
}

@Composable
fun SettingsScreen(app: JarvisApp, modifier: Modifier, requestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    val s = app.settings
    val tick = rememberResumeTick()

    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)

        // ---- API key
        Section("Claude API key")
        var keySet by remember { mutableStateOf(s.apiKey.isNotBlank()) }
        var key by remember { mutableStateOf("") }
        val badKey = key.isNotBlank() && !JarvisSettings.usableKey(key)
        Text(if (keySet) "Saved (…${s.apiKey.takeLast(4)}). Paste a new one to replace it." else "Bring your own key from console.anthropic.com. It is stored encrypted on this phone and only ever sent to Anthropic.",
            style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(key, { key = it }, Modifier.weight(1f).padding(end = 8.dp), singleLine = true,
                placeholder = { Text("sk-ant-…") }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
            Button({ s.apiKey = key; key = ""; keySet = s.apiKey.isNotBlank() }, enabled = key.isNotBlank() && !badKey) { Text("Save") }
        }
        if (badKey) Text("That has a space or another character that doesn't belong in a key. Copy it again.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        var removing by remember { mutableStateOf(false) }
        if (keySet) TextButton({ removing = true }) { Text("Remove key") }
        if (removing) AlertDialog(
            onDismissRequest = { removing = false }, title = { Text("Remove the API key?") },
            text = { Text("Jarvis stops working until you add a key again.") },
            confirmButton = { TextButton({ s.apiKey = ""; keySet = false; removing = false }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = false }) { Text("Cancel") } },
        )

        // ---- name
        Section("What should Jarvis call you?")
        var name by remember { mutableStateOf(s.userName) }
        OutlinedTextField(name, { name = it; s.userName = it }, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Optional, e.g. your first name") })

        // ---- model + voice
        Section("Brain")
        var model by remember { mutableStateOf(s.agentModel) }
        listOf(
            JarvisSettings.MODEL_SONNET to "Claude Sonnet 5.5: quick, and good for everyday requests",
            JarvisSettings.MODEL_OPUS to "Claude Opus 5.5: best at complex planning, about twice the cost",
        ).forEach { (id, label) ->
            Choice(label, model == id) { model = id; s.agentModel = id }
        }
        Text("Notifications are always ranked by Claude Haiku 5.5, the cheapest model.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        var speak by remember { mutableStateOf(s.speakReplies) }
        SwitchRow("Read replies aloud", speak) { speak = it; s.speakReplies = it }

        // ---- language
        Section("Language")
        var lang by remember { mutableStateOf(s.voiceLanguage) }
        var dialect by remember { mutableStateOf(s.arabicDialect) }
        listOf(JarvisSettings.LANG_EN to "English", JarvisSettings.LANG_AR to "العربية (Arabic)").forEach { (id, name) ->
            Choice(name, lang == id) { lang = id; s.voiceLanguage = id }
        }
        if (lang == JarvisSettings.LANG_AR) {
            Text("Your dialect (for better recognition):", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            JarvisSettings.ARABIC_DIALECTS.forEach { (tag, name) ->
                Choice(name, dialect == tag) { dialect = tag; s.arabicDialect = tag }
            }
        }
        Text("This is the language Jarvis listens for. You can also switch it with the EN / عربي button on the voice sheet. " +
            "Jarvis always replies in the language you spoke, and reads Arabic replies with an Arabic voice if the phone has one " +
            "(Settings, Text-to-speech).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))

        // ---- setup checklist
        Section("Setup")
        val perms = remember(tick) { permissionStates(ctx) }
        perms.forEach { (label, ok) -> CheckRow(label, ok, "Allow", requestPermissions) }
        CheckRow("Notification access (to read and rank notifications)",
            remember(tick) { NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName) }, "Open") {
            ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        CheckRow("Default assistant (long-press power or home to talk)", remember(tick) { isAssistant(ctx) }, "Open") {
            val i = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            runCatching { ctx.startActivity(i) }.onFailure { ctx.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
        }
        if (Build.VERSION.SDK_INT in 31..32) {
            CheckRow("Exact reminders", remember(tick) { ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }, "Allow") {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")))
            }
        }
        Text("Also handy: add the Jarvis tile to Quick Settings, or the Jarvis widget to your home screen.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))

        // ---- connected apps
        Section("Connected apps")
        var todo by remember { mutableStateOf("Checking…") }
        var budget by remember { mutableStateOf("Checking…") }
        LaunchedEffect(tick) {
            todo = AppApi.status(ctx, AppApi.TODO)
            budget = AppApi.status(ctx, AppApi.BUDGET)
        }
        Text("ToDo: $todo", style = MaterialTheme.typography.bodyMedium)
        Text("BudgetSync: $budget", style = MaterialTheme.typography.bodyMedium)
        Text("Calendar: the phone's own calendar. WhatsApp: through its notifications.", style = MaterialTheme.typography.bodyMedium)

        // ---- allowlist
        Section("Apps Jarvis watches")
        Text("Only notifications from these apps are kept and sent to Claude for ranking.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        var allow by remember { mutableStateOf(s.allowlist) }
        val candidates = remember(tick) {
            (JarvisSettings.DEFAULT_ALLOWLIST + s.seenPackages + allow).filter { installed(ctx, it) }
                .map { it to label(ctx, it) }.sortedBy { it.second.lowercase() }
        }
        candidates.forEach { (pkg, name) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(pkg in allow, role = Role.Checkbox) { on -> allow = if (on) allow + pkg else allow - pkg; s.allowlist = allow },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(pkg in allow, null, Modifier.padding(horizontal = 12.dp))
                Text(name)
            }
        }

        // ---- memory
        Section("What Jarvis knows about you")
        var loaded by rememberSaveable { mutableStateOf(app.memory.read()) }
        var mem by rememberSaveable { mutableStateOf(loaded) }
        var memSaved by remember { mutableStateOf(false) }
        LaunchedEffect(tick) { if (mem == loaded) { loaded = app.memory.read(); mem = loaded } } // Jarvis may have learned something
        OutlinedTextField(mem, { mem = it }, Modifier.fillMaxWidth(), minLines = 3,
            placeholder = { Text("One fact per line, e.g. \"Sam is my brother Samir\"") })
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            OutlinedButton({
                app.memory.write(Memory.merge(mem, loaded, app.memory.read()))
                loaded = app.memory.read(); mem = loaded; memSaved = true
            }, enabled = mem != loaded) { Text("Save") }
            if (memSaved && mem == loaded) Text("  Saved", style = MaterialTheme.typography.bodyMedium)
        }

        // ---- updates
        Section("Updates")
        UpdatesSection(app)

        // ---- usage
        Section("API usage")
        val today = LocalDate.now()
        val day by app.db.usage().flow(today.toString()).collectAsState(initial = null)
        val month by app.db.usage().monthCostFlow(today.toString().take(7)).collectAsState(initial = 0L)
        val d = day
        Text(
            if (d == null) "Nothing today yet." else
                "Today: about $%.3f (%,d in / %,d out tokens, %,d cached)".format(d.costMicros / 1e6, d.inputTokens, d.outputTokens, d.cacheReadTokens),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("This month: about $%.2f".format(month / 1e6), style = MaterialTheme.typography.bodyMedium)
        Text("Estimates from list prices.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One option of a list. The whole row can be tapped and is read out as one item. */
@Composable
private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, Modifier.padding(horizontal = 12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(on, null)
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 20.dp, bottom = 12.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun CheckRow(label: String, ok: Boolean, action: String, onFix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(if (ok) "✓" else "•", color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(end = 8.dp).semantics { contentDescription = if (ok) "Done" else "Not set up" }, fontWeight = FontWeight.Bold)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (!ok) OutlinedButton(onFix) { Text(action) }
    }
}

private fun permissionStates(ctx: Context): List<Pair<String, Boolean>> {
    fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    return buildList {
        add("Microphone" to has(Manifest.permission.RECORD_AUDIO))
        add("Calendar" to (has(Manifest.permission.READ_CALENDAR) && has(Manifest.permission.WRITE_CALENDAR)))
        add("Contacts (to find WhatsApp numbers)" to has(Manifest.permission.READ_CONTACTS))
        if (Build.VERSION.SDK_INT >= 33) add("Show notifications (reminders, urgent alerts)" to has(Manifest.permission.POST_NOTIFICATIONS))
    }
}

private fun isAssistant(ctx: Context): Boolean = if (Build.VERSION.SDK_INT >= 29) {
    ctx.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
} else {
    Settings.Secure.getString(ctx.contentResolver, "assistant")?.contains(ctx.packageName) == true
}

private fun installed(ctx: Context, pkg: String) = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
private fun label(ctx: Context, pkg: String) =
    runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
