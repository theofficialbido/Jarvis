package app.jarvis.notify

/** Chat notifications repeat the earlier messages each time a new one arrives. These pick out what is new. Pure, unit-tested. */
internal object ChatText {
    private const val MAX = 2000

    class Message(val sender: String?, val text: String, val own: Boolean)

    /** The other people's messages, oldest first, as they are kept in the inbox. Only the latest few count. */
    fun lines(messages: List<Message>, group: Boolean): List<String> = messages.takeLast(5)
        .filter { !it.own && it.text.isNotBlank() }
        .map { m -> (if (group && m.sender != null) "${m.sender}: ${m.text}" else m.text).take(MAX) }

    /** The [lines] that are not in the [known] inbox texts yet. A message sent twice counts twice. */
    fun fresh(lines: List<String>, known: List<String>): List<String> {
        val left = HashMap<String, Int>()
        return lines.filter { line ->
            val n = left[line] ?: known.sumOf { count(it, line) }
            left[line] = n - 1
            n <= 0
        }
    }

    /** One text of at most [MAX] characters. The oldest messages go first when it is too long. */
    fun join(lines: List<String>): String {
        var from = lines.size
        var size = 0
        while (from > 0 && size + lines[from - 1].length <= MAX) { from--; size += lines[from].length + 1 }
        return lines.drop(from).joinToString("\n")
    }

    /** How often [line] stands in [text] as a whole message (a message can itself have several lines). */
    private fun count(text: String, line: String): Int {
        val hay = "\n$text\n"
        val needle = "\n$line\n"
        var n = 0
        var at = hay.indexOf(needle)
        while (at >= 0) { n++; at = hay.indexOf(needle, at + needle.length - 1) }
        return n
    }
}
