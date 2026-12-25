package app.jarvis.data

import android.content.Context
import app.jarvis.agent.ToolError
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Long-lived facts about the user ("rent is due on the 1st", "Sam = my brother Samir"), one per line. They go into
 *  the agent's system prompt, so they stay short. You can edit them in Settings. */
class Memory internal constructor(private val file: File) {
    constructor(ctx: Context) : this(File(ctx.filesDir, "memory.txt"))

    @Synchronized fun read(): String = if (file.exists()) file.readText() else ""

    /** Written next to the old file and then swapped in, so a crash halfway never leaves half a memory. */
    @Synchronized fun write(text: String) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(if (text.isBlank()) "" else text.trim() + "\n")
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Adds one fact. It goes into every request, so [ToolError] says no to long ones and to a memory that is full. */
    @Synchronized fun append(fact: String) {
        val clean = fact.replace(Regex("\\s+"), " ").trim()
        if (clean.length > MAX_FACT) throw ToolError("That is too long to remember. Keep it to one sentence of at most $MAX_FACT characters.")
        val current = read()
        if (clean.isEmpty() || current.lines().any { it.equals(clean, ignoreCase = true) }) return
        if (current.length + clean.length > MAX_TOTAL) throw ToolError("Jarvis's memory is full. The user can remove old facts in Settings.")
        write(current.trimEnd() + "\n" + clean)
    }

    companion object {
        const val MAX_FACT = 300
        const val MAX_TOTAL = 20_000

        /** The user's [edited] text plus any facts saved to [current] since the editor loaded [loaded]. */
        internal fun merge(edited: String, loaded: String, current: String): String {
            val before = loaded.lines().toSet()
            val added = current.lines().filter { it.isNotBlank() && it !in before }
            return (listOf(edited.trimEnd()) + added).joinToString("\n")
        }
    }
}
