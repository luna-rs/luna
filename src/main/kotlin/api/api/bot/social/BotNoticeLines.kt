package api.bot.social

/**
 * Wraps directed bot messages to the fixed-mode 377 chatbox.
 *
 * @author lare96
 */
internal object BotNoticeLines {
    // The chatbox clips at x=463 and starts text at x=4.
    private const val LINE_PIXELS = 456

    // Printable ASCII advances from the 377 chatbox font (p12_full), starting at space.
    private val advances = intArrayOf(
        3, 3, 5, 13, 8, 11, 11, 4, 4, 4, 9, 7, 4, 6, 3, 6,
        8, 6, 8, 7, 7, 7, 8, 6, 8, 8, 3, 4, 6, 8, 6, 8,
        13, 8, 7, 7, 7, 6, 6, 8, 7, 3, 7, 7, 6, 9, 8, 8,
        7, 8, 7, 7, 5, 8, 7, 9, 7, 7, 7, 5, 6, 5, 8, 9,
        4, 7, 7, 6, 7, 7, 6, 7, 7, 3, 6, 6, 3, 9, 7, 7,
        7, 7, 5, 7, 5, 7, 7, 7, 7, 7, 7, 5, 3, 5, 11
    )

    private fun width(char: Char): Int = advances.getOrElse(char.code - 32) { advances['?'.code - 32] }

    internal fun width(text: String): Int = text.sumOf(::width)

    fun wrap(text: String, firstPrefix: String, nextPrefix: String = "",
             maxCharacters: Int = Int.MAX_VALUE): List<String> {
        if (text.isBlank() || '\n' in text || '\r' in text) return emptyList()
        val lines = ArrayList<String>()
        val line = StringBuilder()
        var remaining = LINE_PIXELS - width(firstPrefix)

        fun flush() {
            lines += line.toString()
            line.clear()
            remaining = LINE_PIXELS - width(nextPrefix)
        }

        for (word in text.trim().split(' ').filter { it.isNotEmpty() }) {
            val wordWidth = width(word)
            if (line.isNotEmpty()) {
                if (wordWidth + width(' ') > remaining || line.length + 1 + word.length > maxCharacters) {
                    flush()
                } else {
                    line.append(' ')
                    remaining -= width(' ')
                }
            }
            for (char in word) {
                val needed = width(char)
                if (line.isNotEmpty() && (needed > remaining || line.length == maxCharacters)) flush()
                line.append(char)
                remaining -= needed
            }
        }
        if (line.isNotEmpty()) flush()
        return lines
    }
}
