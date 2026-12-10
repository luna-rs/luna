package api.bot.social

/**
 * Wraps directed bot speech before encoding it. Fixed-mode 377 draws one line per message
 * and clips overflow at the right edge, including the sender label on private messages.
 *
 * @author lare96
 */
internal object BotNoticeLines {
    private const val LINE_CHARACTERS = 54

    fun wrap(text: String, firstPrefix: Int, nextPrefix: Int = 0): List<String> {
        if (text.isBlank() || '\n' in text || '\r' in text) return emptyList()
        val lines = ArrayList<String>()
        val line = StringBuilder()
        var width = (LINE_CHARACTERS - firstPrefix).coerceAtLeast(1)
        for (word in text.trim().split(' ').filter { it.isNotEmpty() }) {
            if (line.isNotEmpty() && line.length + 1 + word.length > width) {
                lines += line.toString()
                line.clear()
                width = (LINE_CHARACTERS - nextPrefix).coerceAtLeast(1)
            }
            var start = 0
            while (word.length - start > width) {
                lines += word.substring(start, start + width)
                start += width
                width = (LINE_CHARACTERS - nextPrefix).coerceAtLeast(1)
            }
            if (line.isNotEmpty()) line.append(' ')
            line.append(word, start, word.length)
        }
        if (line.isNotEmpty()) lines += line.toString()
        return lines
    }
}
