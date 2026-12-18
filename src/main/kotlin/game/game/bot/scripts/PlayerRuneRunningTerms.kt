package game.bot.scripts

import api.bot.social.BotRequestWords
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.Position
import kotlin.math.roundToInt

/**
 * Recognizes marketplace runner pitches and quotes the cost of one delivery.
 *
 * @author lare96
 */
internal object PlayerRuneRunningTerms {
    private val greetings = listOf("Yo", "Hey", "Sup", "Hi", "Howdy", "Yoooo", "Lol", "Hiii", "Heyyy")
    private val fees = mapOf(
        Altar.AIR to 600..1_000,
        Altar.MIND to 800..1_400,
        Altar.WATER to 800..1_400,
        Altar.EARTH to 1_000..1_600,
        Altar.FIRE to 900..1_500,
        Altar.BODY to 1_000..1_800,
        Altar.COSMIC to 3_000..5_000,
        Altar.CHAOS to 4_000..7_000,
        Altar.NATURE to 10_000..14_000,
        Altar.LAW to 7_000..11_000,
        Altar.DEATH to 9_000..14_000
    )
    private val altars = fees.keys.associateBy { it.name.lowercase() }
    private val opener = BotRequestWords.prefix("""(?:\s+|:\s*)""", "looking for", "looking 4", "need", "want")
    private val altar = BotRequestWords.alternatives(*altars.keys.toTypedArray())
    private val request = Regex(
        """^(?:(?:an?|one|[1-3])\s+)?(?:rune\s+)?runners?\s+(?:@\s*|(?:at|in|for)\s+)?(?:the\s+)?($altar)(?:\s+altar)?[.!?]*$"""
    )
    private val rehire = Regex(
        """^(?:(?:can|could|cud|would|wud|will) (?:you|u|yu) |(?:need|want) (?:you|u) to )?(?:(?:please|pls|plz) )?(?:rune )?(?:run|runn|rn)\b(.*)$"""
    )
    private val rehireFiller = Regex(
        """\b(?:(?:for|4|fr) (?:me|m)|again|agin|agn|please|pls|plz)\b"""
    )
    private val rehireAltar = Regex("""^(?:(?:at|in|for) |@\s*)?(?:the )?([a-z]+)(?: (?:altar|alter|altr))?$""")
    private val altarAliases = altars + mapOf(
        "airs" to Altar.AIR,
        "minds" to Altar.MIND,
        "waters" to Altar.WATER, "watr" to Altar.WATER,
        "earths" to Altar.EARTH, "erth" to Altar.EARTH,
        "fires" to Altar.FIRE, "fir" to Altar.FIRE,
        "bodies" to Altar.BODY, "bdy" to Altar.BODY,
        "cosmics" to Altar.COSMIC, "cos" to Altar.COSMIC, "cosmik" to Altar.COSMIC,
        "chao" to Altar.CHAOS,
        "nats" to Altar.NATURE, "nat" to Altar.NATURE, "natur" to Altar.NATURE, "natre" to Altar.NATURE,
        "laws" to Altar.LAW,
        "deaths" to Altar.DEATH, "dth" to Altar.DEATH
    )
    private val statusQuestion = Regex(
        """(?:where (?:(?:are|r) )?(?:you|u)(?: at| now)?|wru|wyd|what (?:(?:are|r) )?(?:you|u) (?:doing|doin)|why (?:(?:(?:are|r) )?(?:you|u) taking |(?:is it|it is) taking |taking )?(?:so )?long)"""
    )
    private val yes = Regex("""(?:yes+|ye+s*|y|yep+|yeah+|yup+|ya|sure|ok(?:ay)?|alright)[.!]*""")
    private val no = Regex("""(?:no+|n|nope+|nah+|naa+|na|not+)[.!]*""")
    private val outOfEssence = Regex(
        """(?:(?:(?:i (?:have|got)|i['’]?ve got) )?no (?:more )?|""" +
                """(?:(?:i['’]?m|i am) )?(?:all )?out of |(?:i )?ran out of |""" +
                """(?:i )?don['’]?t have any )(?:noted )?(?:(?:pure|rune) )?ess(?:ence)?(?: left)?[.!]*"""
    )

    fun parse(text: String): Altar? {
        val normalized = BotRequestWords.normalize(text) ?: return null
        val prefix = opener.find(normalized) ?: return null
        val match = request.matchEntire(normalized.substring(prefix.range.last + 1)) ?: return null
        return altars[match.groupValues[1]]
    }

    /**
     * Matches a direct re-hire or the existing marketplace pitch. An omitted altar may use a known route.
     */
    fun parseRehire(text: String, impliedAltar: Altar?): Altar? {
        parse(text)?.let { return it }
        val normalized = BotRequestWords.normalize(text.replace(',', ' '))?.trimEnd('.', '!', '?') ?: return null
        val match = rehire.matchEntire(normalized) ?: return null
        val tail = match.groupValues[1].trim()
        val remainder = rehireFiller.replace(tail, "").trim().replace(Regex("""\s+"""), " ")
        if (remainder.isEmpty()) {
            return impliedAltar.takeIf { normalized !in setOf("run", "runn", "rn", "rune run") }
        }
        if (remainder in setOf("here", "there", "at the altar", "at altar", "same altar", "at the same altar"))
            return impliedAltar
        val requested = rehireAltar.matchEntire(remainder)?.groupValues?.get(1) ?: return null
        return altarAliases[requested]
    }

    fun isStatusQuestion(text: String): Boolean {
        val normalized = BotRequestWords.normalize(text) ?: return false
        return Regex("""\?{2,}""").matches(normalized) ||
            statusQuestion.matches(normalized.trimEnd('?', '!', '.', ' '))
    }

    fun answer(text: String): Boolean? {
        val normalized = BotRequestWords.normalize(text) ?: return null
        return when {
            yes.matches(normalized) -> true
            no.matches(normalized) -> false
            else -> null
        }
    }

    fun isOutOfEssence(text: String): Boolean =
        BotRequestWords.normalize(text)?.let(outOfEssence::matches) == true

    fun hireQuote(altar: Altar, playerSuppliesEssence: Boolean): String {
        val greeting = greetings.random()
        val name = altar.name.lowercase().replaceFirstChar { it.uppercaseChar() }
        return if (playerSuppliesEssence) "$greeting, I can run $name for you, but you'll need to supply essence."
            else "$greeting, I can run $name altar for you."
    }

    fun quote(altar: Altar, kindness: Double, intelligence: Double, inside: Boolean): Int {
        val range = fees.getValue(altar)
        val savvy = intelligence.coerceIn(0.0, 1.0)
        val position = (1.0 - kindness.coerceIn(0.0, 1.0) + savvy) / 2
        val base = range.first + (range.last - range.first) * position
        val fee = if (inside) base else base * (0.50 + 0.40 * savvy)
        return fee.roundToInt().coerceAtLeast(if (altar == Altar.NATURE) 5_000 else 1)
    }

    fun supplyUnitCredit(fee: Int, guidePrice: Long): Int = guidePrice.coerceIn(1L, fee.toLong()).toInt()

    fun inside(altar: Altar, position: Position): Boolean = position in altar.zone.area

    fun outside(altar: Altar, position: Position): Boolean =
        position.z == altar.exit.z && position.isWithinDistance(altar.exit, 8)

    fun atAltar(altar: Altar, position: Position): Boolean = inside(altar, position) || outside(altar, position)
}
