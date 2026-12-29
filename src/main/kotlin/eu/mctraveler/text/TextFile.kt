package eu.mctraveler.text

/**
 * The format of `messages.txt` and `help.txt`: one `key = value` per line, with blank lines
 * and lines starting with `#` ignored.
 *
 * In a value `\n` starts a new line and `\s` is a space (needed only at the very start or
 * end, which are otherwise trimmed). `{name}` is a placeholder the server fills in.
 */
object TextFile {

    /** A file that cannot be used; [message] says which line and why. */
    class Invalid(message: String) : Exception(message)

    private val KEY = Regex("[a-z0-9_.-]+")
    private val PLACEHOLDER = Regex("\\{([a-zA-Z]+)}")

    fun parse(content: String): Map<String, String> {
        val entries = LinkedHashMap<String, String>()
        content.removePrefix("\uFEFF").lineSequence().forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val number = index + 1
            val separator = line.indexOf('=')
            if (separator < 0) throw Invalid("line $number has no '='")
            val key = line.substring(0, separator).trim()
            if (!KEY.matches(key)) throw Invalid("line $number: '$key' is not a valid key")
            val value = unescape(line.substring(separator + 1).trim())
            if (entries.put(key, value) != null) throw Invalid("line $number: '$key' is listed twice")
        }
        return entries
    }

    fun placeholders(value: String): Set<String> = PLACEHOLDER.findAll(value).map { it.groupValues[1] }.toSet()

    private fun unescape(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val next = value.getOrNull(i + 1)
            if (value[i] == '\\' && (next == 'n' || next == 's')) {
                out.append(if (next == 'n') '\n' else ' ')
                i += 2
            } else {
                out.append(value[i])
                i++
            }
        }
        return out.toString()
    }
}
