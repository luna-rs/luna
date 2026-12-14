package game.player.command

import api.predef.*
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerCredentials
import java.math.BigDecimal
import java.time.Duration

/**
 * Reads command arguments: amounts, item and NPC names, and player names.
 *
 * @author cbartram
 */
object CommandInput {

    /**
     * Multipliers for amounts written with a suffix, such as `10k`.
     */
    private val SUFFIXES = mapOf('k' to 1_000L, 'm' to 1_000_000L, 'b' to 1_000_000_000L)

    /**
     * The largest amount an item stack can hold.
     */
    private val MAX_AMOUNT = BigDecimal.valueOf(Int.MAX_VALUE.toLong())

    /**
     * Digits with an optional decimal part, such as `2.5`. Exponents like `1e3` are not amounts.
     */
    private val DIGITS = Regex("""\d{1,12}(\.\d{1,6})?""")

    /**
     * The most characters of item names one chatbox line can list.
     */
    private const val NAMES_LENGTH = 45

    /**
     * Returns the amount written in [text], such as `500`, `10k`, `2.5m` or `1b`, or `null` when it is not a whole
     * number from 1 to [Int.MAX_VALUE].
     */
    fun amount(text: String): Int? {
        val lower = text.trim().lowercase()
        val multiplier = lower.lastOrNull()?.let { SUFFIXES[it] }
        val digits = if (multiplier == null) lower else lower.dropLast(1)
        if (!DIGITS.matches(digits)) {
            return null
        }
        val number = digits.toBigDecimal()
        val total = number.multiply(BigDecimal.valueOf(multiplier ?: 1L))
        return if (total.signum() > 0 && total.stripTrailingZeros().scale() <= 0 && total <= MAX_AMOUNT)
            total.toInt() else null
    }

    /**
     * Splits [words] into an item and an optional amount at the end, as in `rune scimitar 5` or `995 10k`. The amount
     * is `null` when the last word is not an amount or is the only word.
     */
    fun itemAndAmount(words: List<String>): Pair<String, Int?> {
        if (words.size > 1) {
            val amount = amount(words.last())
            if (amount != null) {
                return words.dropLast(1).joinToString(" ") to amount
            }
        }
        return words.joinToString(" ") to null
    }

    /**
     * When several unnoted items share a name, the usual one comes first: stackable items (995 rather than the
     * single coin 617), then items with a noted form, then the lowest id.
     */
    private val USUAL_FIRST = compareBy<ItemDefinition>({ !it.isStackable }, { !it.notedId.isPresent }, { it.id() })

    /**
     * Finds an item by id, or by name ignoring case, where `_` may stand for a space. A full name wins. Otherwise
     * part of a name is accepted when only one name contains it. Names match unnoted items, ordered by [USUAL_FIRST].
     */
    fun item(input: String): Int? {
        val text = normalize(input)
        val id = text.toIntOrNull()
        if (id != null) {
            return id.takeIf { ItemDefinition.isIdValid(it) && ItemDefinition.ALL.get(it).isPresent }
        }
        if (text.isEmpty()) {
            return null
        }
        val items = namedItems()
        val exact = items.filter { it.name.lowercase() == text }
        if (exact.isNotEmpty()) {
            return exact.minWith(USUAL_FIRST).id()
        }
        val partial = items.filter { text in it.name.lowercase() }
        return if (partial.distinctBy { it.name.lowercase() }.size == 1) partial.minWith(USUAL_FIRST).id() else null
    }

    /**
     * A message for an item [input] that [item] did not find, listing as many names that contain it as fit on one
     * chatbox line.
     */
    fun unknownItem(input: String): String {
        val text = normalize(input)
        val names = if (text.isEmpty()) emptyList() else
            namedItems().filter { text in it.name.lowercase() }.map { it.name }.distinct()
        if (names.isEmpty()) {
            return "There is no item called '$input'."
        }
        val shown = ArrayList<String>()
        var length = 0
        for (name in names) {
            if (shown.isNotEmpty() && length + name.length + 2 > NAMES_LENGTH) break
            shown += name
            length += name.length + 2
        }
        return if (shown.size == names.size) "Did you mean ${shown.joinToString(", ")}?" else
            "${names.size} items match, such as ${shown.joinToString(", ")}."
    }

    /**
     * Every NPC id named [input] ignoring case, where `_` may stand for a space, or the id itself when [input] is a
     * number.
     */
    fun npcs(input: String): List<Int> {
        val text = normalize(input)
        val id = text.toIntOrNull()
        if (id != null) {
            return listOfNotNull(id.takeIf { it in 0 until NpcDefinition.SIZE && NpcDefinition.ALL.get(it).isPresent })
        }
        return NpcDefinition.ALL.filterNotNull().filter { it.name.lowercase() == text }.map { it.id() }
    }

    /**
     * The account name for [text], spelled the way logins store it. Spaces and `_` are the same in a name.
     */
    fun username(text: String): String {
        val name = text.lowercase().trim()
        return PlayerCredentials.canonicalUsername(name).orElse(name)
    }

    /**
     * The online player named [name], or `null` after telling [plr] that nobody by that name is online.
     */
    fun online(plr: Player, name: String): Player? {
        val target = world.getPlayer(username(name)).orElse(null)
        if (target == null) {
            plr.sendMessage("Player '${name.trim()}' is not online.")
        }
        return target
    }

    /**
     * Describes [millis] in days, hours and minutes, such as `2 days, 3 hours, 5 minutes`. Seconds are shown only
     * when the time is under an hour.
     */
    fun duration(millis: Long): String {
        val time = Duration.ofMillis(millis.coerceAtLeast(0))
        val parts = listOf(
            time.toDays() to "day",
            time.toHoursPart().toLong() to "hour",
            time.toMinutesPart().toLong() to "minute",
            (if (time.toHours() == 0L) time.toSecondsPart().toLong() else 0L) to "second"
        )
        return parts.filter { it.first > 0 }.joinToString(", ") { (count, unit) ->
            if (count == 1L) "1 $unit" else "$count ${unit}s"
        }.ifEmpty { "0 seconds" }
    }

    /**
     * Lower case, trimmed, with `_` read as a space.
     */
    private fun normalize(input: String) = input.replace('_', ' ').trim().lowercase()

    /**
     * Unnoted items with a real name. The repository yields `null` for ids without a definition.
     */
    private fun namedItems() =
        ItemDefinition.ALL.filterNotNull().filter { !it.isNoted && it.name.isNotBlank() && it.name != "null" }
}
