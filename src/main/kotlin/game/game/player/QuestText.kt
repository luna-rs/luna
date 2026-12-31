package game.player

/**
 * Text measurements for the p12_full font used on revision 377 quest parchment.
 *
 * @author lare96
 */
internal object QuestText {

    // Glyph advances for ASCII 32 through 126 from the 377 title archive.
    private val advances = intArrayOf(
        3, 3, 5, 13, 8, 11, 11, 4, 4, 4, 9, 7, 4, 6, 3, 6,
        8, 6, 8, 7, 7, 7, 8, 6, 8, 8, 3, 4, 6, 8, 6, 8,
        13, 8, 7, 7, 7, 6, 6, 8, 7, 3, 7, 7, 6, 9, 8, 8,
        7, 8, 7, 7, 5, 8, 7, 9, 7, 7, 7, 5, 6, 5, 8, 9,
        4, 7, 7, 6, 7, 7, 6, 7, 7, 3, 6, 6, 3, 9, 7, 7,
        7, 7, 5, 7, 5, 7, 7, 7, 7, 7, 7, 5, 3, 5, 11
    )
    private val tag = Regex("@[a-z0-9]{3}@")

    fun width(text: String): Int = tag.replace(text, "").sumOf { advances.getOrElse(it.code - 32) { 13 } }

    /**
     * Each widget starts a new formatting context. Carry the current colour and strike state across soft wraps.
     */
    fun wrap(text: String, limit: Int): List<String> {
        if (width(text) <= limit) return listOf(text)

        val rows = mutableListOf<String>()
        var colour = ""
        var strike = ""
        var pixels = 0
        val row = StringBuilder()
        for (word in text.split(' ')) {
            val wordWidth = width(word)
            if (pixels > 0 && pixels + advances[0] + wordWidth > limit) {
                rows.add(row.toString().trimEnd())
                row.clear().append(colour).append(strike)
                pixels = 0
            }
            if (pixels > 0) {
                row.append(' ')
                pixels += advances[0]
            }
            row.append(word)
            pixels += wordWidth
            for (match in tag.findAll(word)) {
                when (match.value) {
                    "@str@" -> strike = "@str@"
                    "@end@" -> strike = ""
                    else -> colour = match.value
                }
            }
        }
        rows.add(row.toString().trimEnd())
        return rows
    }
}
