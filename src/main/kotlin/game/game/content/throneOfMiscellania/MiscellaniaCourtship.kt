package game.content.throneOfMiscellania

import engine.widget.settings.Emote
import game.content.throneOfMiscellania.ThroneOfMiscellania as Quest
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * The two courtships, including their native conversation, gift and emote requirements.
 *
 * @author lare96
 */
object MiscellaniaCourtship {
    const val FLOWERS = 25
    const val SECOND_GIFT = 26
    const val FIRST_EMOTE = 27
    const val KISS = 28

    private const val AFFECTION_START = 25
    private const val AFFECTION_MASK = 127
    private const val ENGAGED = 40
    private const val FIANCE_FLAG = 29
    private const val ACCEPTED_FLAG = 28

    val flowerItems = setOf(2460, 2462, 2464, 2466, 2468, 2470, 2472, 2474, 2476)
    val bowItems = setOf(839, 841, 843, 845, 847, 849, 851, 853, 855, 857, 859, 861)
    val cakeItems = setOf(1891, 1893, 1895, 1897, 1899, 1901)
    private val commonRings = setOf(1635, 1637, 1639, 1641, 1643, 2570)
    val brandRings = commonRings + setOf(1645, 2572)
    val astridRings = commonRings

    /**
     * A courtship question and the three replies that can appear in any order.
     *
     * @author lare96
     */
    private data class Question(val bit: Int, val prompt: String, val preferred: String,
                                val alternatives: List<String>)

    private val brandQuestions = listOf(
        Question(16, "The prince settles in to recite one of his poems.", "Be still, my heart.",
            listOf("And then what happened?", "That doesn't even rhyme!")),
        Question(17, "Nobody understands my poetry.", "They don't understand your poetry as I do.",
            listOf("No-one's ever heard of you.", "They're all already married.")),
        Question(18, "My father thinks I should give up the life of a bard.", "You will be the greatest bard!",
            listOf("You should listen to your father.", "You're an awful bard.")),
        Question(19, "I prefer poetry to the sword and the affairs of state.", "A much nobler pursuit, to be sure.",
            listOf("If only you were any good at them...", "You're just afraid of responsibility.")),
        Question(20, "The prince recites a saga that he composed himself.", "How inspiring!",
            listOf("I think my ears are bleeding.", "That's not a saga!")),
        Question(21, "The prince likens his inspiration to a moth drawn to a mage.", "How poetic.",
            listOf("Wait, are you the moth or the mage?", "That's a strange metaphor...")),
        Question(22, "The prince reads you a love poem about sailing.", "That was lovely. I'm touched!",
            listOf("Eyes...ship...sail...what?", "That was awful!")),
        Question(23, "Would you care to compose a poem for me?", "I wouldn't presume to have the skill...",
            listOf("Not really, but it can't be that hard.", "There once was a man from Varrock...")),
        Question(24, "At last, I've found someone who understands my art.", "I'm glad to hear it.",
            listOf("What art is that?", "You should listen to your father."))
    )

    private val astridQuestions = listOf(
        Question(16, "Father thinks anyone with a bow is a coward.", "Archery is a noble art!",
            listOf("Archers are all cowards!", "You should listen to your father.")),
        Question(17, "They don't trouble me when I'm using the courtyard for target practice.", "Hahahaha!",
            listOf("I don't know why they bother...", "You monster!")),
        Question(18, "What do you make of Advisor Ghrim?", "He's been very helpful.",
            listOf("I think he's far too grumpy.", "No wonder you turned out like this...")),
        Question(19, "You know what I like most? Archery.", "I'm quite fond of it myself.",
            listOf("You should stick to knitting.", "You should try swordfighting instead.")),
        Question(20, "I think there could be an archery competition here.", "That sounds like a good idea.",
            listOf("That's not very enterprising.", "What a silly idea!")),
        Question(21, "Did you ever hear the story of our ancestors and the first archery contest?", "What happened next?",
            listOf("Hahahaha!", "He probably deserved it.")),
        Question(22, "My brother has his heart set on being a bard.", "And what a great bard he makes!",
            listOf("I have heard better drains!", "I really don't like him.")),
        Question(23, "I rarely go hunting these days.", "I suppose you don't have much opportunity to.",
            listOf("And you call yourself an archer?", "Hunting the mighty rabbits outside the castle?")),
        Question(24, "What do you think of Miscellania?", "It's a lovely little country.",
            listOf("It's boring.", "Well, I've seen better..."))
    )

    fun affection(player: Player): Int = Quest.field(player, Quest.rating, AFFECTION_START, AFFECTION_MASK)
    fun engaged(player: Player): Boolean = affection(player) >= ENGAGED
    fun flag(player: Player, bit: Int): Boolean = Quest.field(player, Quest.flags, bit, 1) != 0
    fun prospectivePartner(player: Player): Int = if (player.appearance.isMale) Quest.ASTRID else Quest.BRAND

    private fun partner(player: Player): Int = if (engaged(player)) {
        if (flag(player, FIANCE_FLAG)) Quest.BRAND else Quest.ASTRID
    } else prospectivePartner(player)

    fun partnerName(player: Player): String = if (partner(player) == Quest.ASTRID) "Princess Astrid" else "Prince Brand"

    private fun setAffection(player: Player, value: Int) =
        Quest.setField(player, Quest.rating, AFFECTION_START, AFFECTION_MASK, value)

    private fun addFlag(player: Player, bit: Int) {
        if (flag(player, bit)) return
        Quest.setField(player, Quest.flags, bit, 1, 1)
        setAffection(player, affection(player) + 1)
    }

    private fun available(player: Player, npc: Npc): Boolean =
        Quest.stage(player) in Quest.MET_VARGAS until Quest.COMPLETE && !engaged(player) &&
            npc.id == prospectivePartner(player) && Quest.nearby(player, npc)

    private fun question(player: Player): Question? {
        val group = affection(player) / 10
        if (group !in 1..3) return null
        val questions = if (prospectivePartner(player) == Quest.ASTRID) astridQuestions else brandQuestions
        return questions.subList((group - 1) * 3, group * 3).firstOrNull { !flag(player, it.bit) }
    }

    fun goodReply(player: Player): String? = question(player)?.preferred

    fun talk(player: Player, npc: Npc) {
        val current = affection(player)
        val dialogue = player.newDialogue()
        val id = npc.id
        if (engaged(player) && id == partner(player)) {
            if (id == prospectivePartner(player)) dialogue.npc(id, "Hello, my darling. It's good to see you again.")
            else dialogue.npc(id, "Darling, what happened? Please find a way to change back.")
        } else if (!available(player, npc)) {
            dialogue.npc(id, "Good day.")
        } else if (current == 0) {
            dialogue.npc(id, "If you seek my hand, show me we have something in common. I'll give you a chance.")
                .then { if (available(it, npc) && affection(it) == 0) setAffection(it, 10) }
        } else if (current == 15 || current == 24) {
            val next = if (current == 15) 20 else 30
            dialogue.npc(id, "I've enjoyed our time together. You may call me by my name.")
                .then { if (available(it, npc) && affection(it) == current) setAffection(it, next) }
        } else {
            val question = question(player)
            if (question != null) {
                val replies = (question.alternatives + question.preferred).shuffled() + "I'm a little teapot."
                val options = replies.map { reply ->
                    DialogueOption(reply) {
                        val response = when (reply) {
                            question.preferred -> "I'm glad you understand."
                            "I'm a little teapot." -> "...What?"
                            else -> "I don't think you understand me at all."
                        }
                        it.newDialogue().player(reply).npc(id, response).then { visitor ->
                            if (reply == question.preferred && available(visitor, npc) &&
                                question(visitor) == question) addFlag(visitor, question.bit)
                        }.open()
                    }
                }
                dialogue.npc(id, question.prompt).options(options)
            } else {
                val prompt = when (current / 10) {
                    1 -> if (id == Quest.ASTRID) "I hear you can dance." else "I do enjoy a little applause."
                    2 -> if (id == Quest.ASTRID) "I'd love to add to my collection of bows." else "I'm quite fond of cake."
                    else -> "Is there something you'd like to ask me, darling?"
                }
                dialogue.npc(id, prompt)
            }
        }
        dialogue.openQueued()
    }

    fun offer(player: Player, npc: Npc, slot: Int, item: Int) {
        val bit = gift(player, npc, item)
        if (bit == null) {
            player.newDialogue().npc(npc.id, "I couldn't possibly accept this.").open()
            return
        }
        player.newDialogue().npc(npc.id, "Is this really for me?").options("Yes", {
            if (gift(it, npc, item) == bit && it.inventory.removeFromIndex(slot, Item(item))) {
                val speech = it.newDialogue()
                if (bit == ACCEPTED_FLAG && affection(it) == 34) {
                    setAffection(it, ENGAGED)
                    Quest.setField(it, Quest.treasury, ACCEPTED_FLAG, 1, 1)
                    Quest.setField(it, Quest.flags, FIANCE_FLAG, 1, if (npc.id == Quest.BRAND) 1 else 0)
                    speech.player("Will you marry me?")
                        .npc(npc.id, "Yes! We'll have the wedding when we can find a priest.",
                            "You can tell my father I've agreed to marry you.")
                } else {
                    addFlag(it, bit)
                    speech.npc(npc.id, "Thank you! It's lovely.")
                }
                speech.open()
            }
        }, "No", { it.newDialogue().player("I was just showing you.").open() }).open()
    }

    private fun gift(player: Player, npc: Npc, item: Int): Int? {
        if (!available(player, npc)) return null
        return when (affection(player) / 10) {
            1 -> FLOWERS.takeIf { item in flowerItems && !flag(player, FLOWERS) }
            2 -> SECOND_GIFT.takeIf {
                item in (if (npc.id == Quest.ASTRID) bowItems else cakeItems) && !flag(player, SECOND_GIFT)
            }
            3 -> ACCEPTED_FLAG.takeIf {
                affection(player) == 34 && item in (if (npc.id == Quest.ASTRID) astridRings else brandRings)
            }
            else -> null
        }
    }

    fun firstEmote(player: Player): Emote = if (prospectivePartner(player) == Quest.ASTRID) Emote.DANCE else Emote.CHEER

    fun emote(player: Player, animation: Int) {
        val id = prospectivePartner(player)
        val bit = when (affection(player) / 10) {
            1 -> FIRST_EMOTE.takeIf { animation == firstEmote(player).id || id == Quest.BRAND && animation == Emote.CLAP.id }
            3 -> KISS.takeIf { animation == Emote.BLOW_KISS.id }
            else -> null
        } ?: return
        if (flag(player, bit) || !inEmoteArea(player.position, id)) return
        val partner = player.world.locator.findNpcs(player.position, 10) {
            it.id == id && it.z == player.z && it.isAlive
        }.firstOrNull() ?: return
        if (Quest.stage(player) in Quest.MET_VARGAS until Quest.COMPLETE) {
            addFlag(player, bit)
            partner.speak(if (bit == KISS) "You flatter me, darling." else "Thank you!")
        }
    }

    private fun inEmoteArea(at: Position, id: Int): Boolean {
        if (at.z != 1) return false
        return if (id == Quest.BRAND) {
            at.x in 2498..2502 && at.y in 3849..3854 || at.x in 2503..2504 && at.y in 3851..3854
        } else {
            at.x in 2498..2502 && at.y in 3866..3871 || at.x in 2503..2504 && at.y in 3866..3869
        }
    }
}
