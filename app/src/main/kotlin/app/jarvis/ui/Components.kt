package app.jarvis.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.jarvis.agent.ChatEntry
import app.jarvis.agent.PendingAction

private val Cyan = Color(0xFF2BB3E6)
private val Navy = Color(0xFF0E1B2C)

@Composable
fun JarvisTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme(primary = Cyan, secondary = Cyan, background = Color(0xFF0F141A), surface = Color(0xFF151C24))
        else -> lightColorScheme(primary = Color(0xFF0B7FAE), secondary = Navy)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun ChatBubble(entry: ChatEntry) {
    val mine = entry.fromUser
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Surface(
            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 320.dp).padding(vertical = 3.dp),
        ) {
            Text(entry.text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** A risky action waiting for approval: what will happen, an editable text (the message, say), Confirm / Cancel. */
@Composable
fun PendingCard(action: PendingAction, draft: String?, onEdit: (String) -> Unit, onConfirm: (edited: String?) -> Unit, onCancel: () -> Unit) {
    var editing by remember(action.id) { mutableStateOf(draft != null) }
    var text by remember(action.id) { mutableStateOf(draft ?: action.editableValue ?: "") }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("Needs your OK", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Text(action.summary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
            if (editing) {
                OutlinedTextField(text, { text = it; onEdit(it) }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Edit") })
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { onConfirm(if (editing) text else null) }) { Text("Confirm") }
                if (action.tool.editableField != null && !editing) OutlinedButton(onClick = { editing = true }) { Text("Edit") }
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}
