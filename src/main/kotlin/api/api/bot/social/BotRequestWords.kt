package api.bot.social

import java.util.Locale

/**
 * Shared bounded normalization and anchored phrase matching for public bot requests.
 *
 * @author lare96
 */
internal object BotRequestWords {
    private val spaces = Regex("""\s+""")

    fun normalize(text: String): String? =
        text.takeIf { it.length <= 256 && '\n' !in it && '\r' !in it }
            ?.lowercase(Locale.ROOT)?.trim()?.replace(spaces, " ")

    fun alternatives(vararg phrases: String): String =
        phrases.joinToString("|", "(?:", ")") { Regex.escape(it) }

    fun prefix(separator: String, vararg phrases: String): Regex =
        Regex("^${alternatives(*phrases)}$separator")
}
