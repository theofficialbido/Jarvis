package app.jarvis.ui

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import app.jarvis.JarvisApp
import app.jarvis.data.InboxItem
import app.jarvis.triage.TriageWorker
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val SECTIONS = listOf("urgent" to "Urgent", "today" to "Today", "later" to "Later", null to "Not ranked yet", "noise" to "Noise")

@Composable
fun InboxScreen(app: JarvisApp, modifier: Modifier, onAsk: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by app.db.inbox().openFlow().collectAsState(initial = emptyList())
    val ranking by TriageWorker.busy.collectAsState()
    val rankProblem by TriageWorker.problem.collectAsState()
    val tick = rememberResumeTick()
    val hasAccess = remember(tick) { NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName) }
    var showNoise by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val visible = items.filter { it.snoozeUntil < now }

    LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp)) { // room for the mic button
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Inbox", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                TextButton({
                    if (items.any { it.priority == null }) TriageWorker.rankNow(app)
                    else Toast.makeText(ctx, "Everything is already ranked", Toast.LENGTH_SHORT).show()
                }, enabled = !ranking) { Icon(Icons.Default.Refresh, null); Text(if (ranking) " Ranking…" else " Rank") }
            }
            rankProblem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            Button({ onAsk("Brief me: what needs my attention right now?") }, Modifier.padding(vertical = 8.dp)) {
                Icon(Icons.AutoMirrored.Filled.PlaylistAddCheck, null); Text("  Brief me")
            }
            if (!hasAccess) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Jarvis can't see your notifications yet.", fontWeight = FontWeight.Bold)
                        Text("Give it notification access so it can rank them for you.")
                        OutlinedButton({ ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, Modifier.padding(top = 6.dp)) { Text("Allow access") }
                    }
                }
            }
            if (visible.isEmpty() && hasAccess) {
                Text("Nothing waiting. New notifications from the apps you chose in Settings show up here, ranked.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
            }
        }
        for ((key, title) in SECTIONS) {
            val section = visible.filter { it.priority == key }.sortedWith(compareByDescending<InboxItem> { it.needsAction }.thenByDescending { it.postedAt })
            if (section.isEmpty()) continue
            item(key = "h-$title") {
                Row(Modifier.padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$title · ${section.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                        color = if (key == "urgent") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    if (key == "noise") TextButton({ showNoise = !showNoise }) { Text(if (showNoise) "Hide" else "Show") }
                }
            }
            if (key == "noise" && !showNoise) continue
            items(section, key = { it.id }) { item ->
                InboxCard(item, onAsk,
                    onDone = { scope.launch { app.db.inbox().setStatus(item.id, InboxItem.STATUS_DONE) } },
                    onSnooze = { scope.launch { app.db.inbox().snooze(item.id, System.currentTimeMillis() + 3_600_000) } },
                    onDismiss = { scope.launch { app.db.inbox().setStatus(item.id, InboxItem.STATUS_DISMISSED) } })
            }
        }
    }
}

@Composable
private fun InboxCard(item: InboxItem, onAsk: (String) -> Unit, onDone: () -> Unit, onSnooze: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${item.appLabel} · ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.postedAt))}",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (item.needsAction) Text("Needs action", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
            if (item.title.isNotBlank()) Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
            Text(item.summary.ifBlank { item.text }, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            if (item.suggestedAction.isNotBlank()) {
                AssistChip(onClick = { onAsk("${item.suggestedAction} (this is about inbox item ${item.id})") },
                    label = { Text(item.suggestedAction) }, modifier = Modifier.padding(top = 6.dp))
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onDone) { Text("Done") }
                TextButton(onSnooze) { Text("1 h", Modifier.semantics { contentDescription = "Snooze for one hour" }) }
                TextButton(onDismiss) { Text("Dismiss") }
            }
        }
    }
}
