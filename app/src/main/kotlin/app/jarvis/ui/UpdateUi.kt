package app.jarvis.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.jarvis.BuildConfig
import app.jarvis.JarvisApp
import app.jarvis.update.Release
import app.jarvis.update.UpdateState
import app.jarvis.update.UpdateWorker
import app.jarvis.update.Updater
import kotlinx.coroutines.launch

/** The "Updates" block in Settings. */
@Composable
fun UpdatesSection(app: JarvisApp) {
    val s = app.settings
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()
    var auto by remember { mutableStateOf(s.autoUpdate) }
    var last by remember { mutableLongStateOf(s.lastUpdateCheck) }
    Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Text("Check for updates automatically", Modifier.weight(1f))
        Switch(auto, { auto = it; s.autoUpdate = it; UpdateWorker.schedule(app, it) })
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        OutlinedButton({ scope.launch { Updater.check(app); last = s.lastUpdateCheck } }, enabled = state !is UpdateState.Checking) { Text("Check now") }
        Text(
            when (val st = state) {
                is UpdateState.Checking -> "  Checking…"
                is UpdateState.UpToDate -> "  You're up to date"
                is UpdateState.Available -> "  Version ${st.release.version} is available"
                is UpdateState.Failed -> "  ${st.message}"
                else -> ""
            },
            Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium,
        )
    }
    Text(
        if (last == 0L) "Last checked: never" else "Last checked: " + DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
    )
    (state as? UpdateState.Available)?.let { st ->
        Button({ scope.launch { Updater.downloadAndInstall(app, st.release) } }, Modifier.padding(top = 8.dp)) { Text("Update to ${st.release.version}") }
    }
    Text("Updates come from GitHub Releases (${BuildConfig.UPDATE_REPO}). Nothing about you is sent.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
}

/** The in-app prompt: shows a found update with notes, download progress, and the install-permission explanation. */
@Composable
fun UpdatePrompt(app: JarvisApp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()
    var hidden by remember { mutableStateOf<String?>(null) }
    fun update(r: Release) = scope.launch { Updater.downloadAndInstall(app, r) }
    when (val st = state) {
        is UpdateState.Available -> if (hidden != st.release.version && app.settings.skippedVersion != st.release.version) {
            val r = st.release
            AlertDialog(
                onDismissRequest = { hidden = r.version },
                title = { Text("Jarvis ${r.version} is available") },
                text = {
                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        Text("You have ${BuildConfig.VERSION_NAME}.", style = MaterialTheme.typography.bodyMedium)
                        if (r.notes.isNotBlank()) Text(r.notes.trim(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                },
                confirmButton = { Button({ update(r) }) { Text("Update") } },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton({ Updater.skip(app, r) }) { Text("Skip this version") }
                        TextButton({ hidden = r.version }) { Text("Later") }
                    }
                },
            )
        }
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {}, title = { Text("Downloading ${st.release.version}") },
            text = {
                Column {
                    if (st.total > 0) LinearProgressIndicator(progress = { (st.done.toFloat() / st.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("%.1f MB".format(st.done / 1_048_576.0) + if (st.total > 0) " of %.1f MB".format(st.total / 1_048_576.0) else "",
                        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {},
        )
        is UpdateState.Installing -> AlertDialog(
            onDismissRequest = {}, title = { Text("Installing ${st.release.version}") },
            text = { Text("Verified. Confirm the install when Android asks. If nothing appears, close this and update again from Settings.") },
            confirmButton = { TextButton({ hidden = st.release.version; Updater.dismiss() }) { Text("Close") } },
        )
        is UpdateState.NeedsPermission -> AlertDialog(
            onDismissRequest = { Updater.dismiss() }, title = { Text("Allow installing updates") },
            text = { Text("Android needs your permission before Jarvis can install an update. On the next screen, turn on \"Allow from this source\", then come back and tap Update again.") },
            confirmButton = { Button({ Updater.openInstallPermission(ctx); Updater.dismiss() }) { Text("Open settings") } },
            dismissButton = { TextButton({ Updater.dismiss() }) { Text("Cancel") } },
        )
        is UpdateState.Failed -> if (st.updating) AlertDialog(
            onDismissRequest = { Updater.dismiss() }, title = { Text("Update problem") }, text = { Text(st.message) },
            confirmButton = { TextButton({ Updater.dismiss() }) { Text("OK") } },
        )
        else -> {}
    }
}
