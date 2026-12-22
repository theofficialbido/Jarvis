package app.jarvis.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.jarvis.JarvisApp

@Composable
fun ChatScreen(app: JarvisApp, modifier: Modifier, onMic: () -> Unit) {
    val conv = app.conversation
    val entries by conv.entries.collectAsState()
    val pending by conv.pending.collectAsState()
    val status by conv.status.collectAsState()
    var text by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val count = entries.size + pending.size + (if (status != null) 1 else 0)
    LaunchedEffect(count) { if (count > 0) list.animateScrollToItem(count - 1) }

    fun send() { if (text.isNotBlank()) { conv.send(text); text = "" } }

    Column(modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Chat", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            IconButton({ conv.reset() }) { Icon(Icons.Default.DeleteSweep, "New conversation") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            if (entries.isEmpty()) item {
                Text("Ask me to plan your day, set reminders, add todos, log spending, check your calendar, or reply to messages.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(entries) { ChatBubble(it) }
            items(pending, key = { it.id }) { a -> PendingCard(a, conv.draft(a.id), { conv.edit(a.id, it) }, { edited -> conv.confirm(a.id, edited) }, { conv.cancel(a.id) }) }
            status?.let { s -> item { Text("$s…", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 6.dp)) } }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 88.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f), placeholder = { Text("Message Jarvis") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
                maxLines = 4,
            )
            IconButton(::send, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    }
}
