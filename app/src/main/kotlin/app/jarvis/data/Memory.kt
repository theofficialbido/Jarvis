package app.jarvis.data

import android.content.Context
import java.io.File

/** Long-lived facts about the user ("rent is due on the 1st", "Sam = my brother Samir"), one per line. They go into
 *  the agent's system prompt, so they stay short. You can edit them in Settings. */
class Memory(ctx: Context) {
    private val file = File(ctx.filesDir, "memory.txt")

    @Synchronized fun read(): String = if (file.exists()) file.readText() else ""
    @Synchronized fun write(text: String) = file.writeText(if (text.isBlank()) "" else text.trim() + "\n")
    @Synchronized fun append(fact: String) {
        val clean = fact.trim().replace('\n', ' ')
        if (clean.isEmpty() || read().lines().any { it.equals(clean, ignoreCase = true) }) return
        file.appendText(clean + "\n")
    }

    companion object {
        /** The user's [edited] text plus any facts saved to [current] since the editor loaded [loaded]. */
        internal fun merge(edited: String, loaded: String, current: String): String {
            val before = loaded.lines().toSet()
            val added = current.lines().filter { it.isNotBlank() && it !in before }
            return (listOf(edited.trimEnd()) + added).joinToString("\n")
        }
    }
}
