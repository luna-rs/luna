/* Adapted from LostCityRS/Content quest_murder at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.murderMystery

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Tracks the Sinclair investigation and presents its journal and one-time reward.
 *
 * @author lare96
 */
object MurderMystery {
    const val STARTED = 1
    const val COMPLETE = 2
    const val JOURNAL = 7370
    const val GUARD = 812
    const val SALESMAN = 820

    const val SALESMAN_INTERVIEWED = 1
    const val SUSPECT_INTERVIEWED = 2
    const val POISON_DISPROVED = 3
    private const val THREAD_FOUND = 1 shl 1
    private const val PRINT_MATCHED = 1 shl 2

    const val COINS = 995
    const val COIN_REWARD = 2_000
    const val CRAFTING_XP = 1_406.0

    private val progress = QuestProgress(PersistentVarp.MURDER_MYSTERY, COMPLETE, 3)

    fun stage(player: Player) = progress.stage(player)
    fun investigating(player: Player) = stage(player) == STARTED
    fun poisonProgress(player: Player) = player.varpManager.getValue(PersistentVarp.MURDER_POISON_PROOF)
    fun foundThread(player: Player) = hasEvidence(player, THREAD_FOUND)
    fun matchedPrint(player: Player) = hasEvidence(player, PRINT_MATCHED)
    fun hasProof(player: Player) = foundThread(player) && matchedPrint(player) && poisonProgress(player) == POISON_DISPROVED

    private fun evidence(player: Player) = player.varpManager.getValue(PersistentVarp.MURDER_EVIDENCE)
    private fun hasEvidence(player: Player, bit: Int) = evidence(player) and bit != 0

    internal fun culprit(player: Player): Sinclair? =
        Sinclair.entries.getOrNull(player.varpManager.getValue(PersistentVarp.MURDER_SUSPECT) - 1)

    internal fun start(player: Player) {
        if (!progress.advance(player, STARTED)) return
        val suspect = Sinclair.entries.random()
        player.varpManager.setAndSendValue(PersistentVarp.MURDER_SUSPECT, suspect.ordinal + 1)
        refresh(player)
    }

    internal fun recordPoisonProgress(player: Player, stage: Int) {
        if (investigating(player) && poisonProgress(player) + 1 == stage) {
            player.varpManager.setAndSendValue(PersistentVarp.MURDER_POISON_PROOF, stage)
        }
    }

    internal fun recordThread(player: Player) = recordEvidence(player, THREAD_FOUND)
    internal fun recordPrint(player: Player) = recordEvidence(player, PRINT_MATCHED)

    private fun recordEvidence(player: Player, bit: Int) {
        if (investigating(player) && !hasEvidence(player, bit)) {
            player.varpManager.setAndSendValue(PersistentVarp.MURDER_EVIDENCE, evidence(player) or bit)
        }
    }

    internal fun finish(player: Player) {
        if (!player.isAlive || !hasProof(player)) return
        val reward = Item(COINS, COIN_REWARD)
        val inv = player.inventory
        if (inv.computeAmountForId(COINS) > Int.MAX_VALUE - COIN_REWARD ||
            !inv.hasSpaceFor(reward) && MurderEvidence.caseItems.none { inv.contains(it) }) {
            player.sendMessage("Make room in your inventory for the family's reward.")
            return
        }
        if (!progress.complete(player, STARTED)) return
        for (container in listOf(inv, player.bank, player.equipment)) {
            for (id in MurderEvidence.caseItems) {
                val amount = container.computeAmountForId(id)
                if (amount > 0) container.remove(Item(id, amount))
            }
        }
        for (varp in listOf(PersistentVarp.MURDER_POISON_PROOF, PersistentVarp.MURDER_EVIDENCE,
                             PersistentVarp.MURDER_SUSPECT)) {
            player.varpManager.setAndSendValue(varp, 0)
        }
        inv.add(reward)
        player.skill(Skill.CRAFTING).let { it.experience += CRAFTING_XP }
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nMurder Mystery Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, COINS))
                plr.sendText("${progress.questPoints} Quest Points", 12150)
                plr.sendText("1,406 Crafting XP", 12151)
                plr.sendText("2,000 Coins", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            STARTED -> 0xffff00
            COMPLETE -> 0x00ff00
            else -> 0xff0000
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to one of the @dre@Guards@dbl@ at|")
                append("@dbl@the @dre@Sinclair Mansion@dbl@, North of the @dre@Seer's Village@dbl@")
                return@buildString
            }

            if (stage == STARTED) {
                append("@str@Lord Sinclair, a prominent nobleman, had been horribly|")
                append("@str@murdered at his mansion. The guards had been sent to|")
                append("@str@investigate his murder, but have been completely stuck.|")
                if (poisonProgress(player) < 3) {
                    append("@dbl@One of the @dre@guards@dbl@ has asked me for my help in solving the|")
                    append("@dbl@murder. I should @dre@examine the crime scene@dbl@ very closely for|")
                    append("@dbl@evidence, and @dre@investigate everybody@dbl@ in the area carefully||")
                    if (foundThread(player)) {
                        append("@dbl@I have found some @dre@coloured thread@dbl@. It might be useful.|")
                    } else {
                        append("|")
                    }
                    if (player.inventory.contains(MurderEvidence.DAGGER) || player.bank.contains(MurderEvidence.DAGGER)) {
                        append("@dbl@I have taken the @dre@murder weapon@dbl@. I think it might help me.|")
                    } else {
                        append("|")
                    }
                    if (player.inventory.contains(MurderEvidence.POISON_POT) || player.bank.contains(MurderEvidence.POISON_POT)) {
                        append("@dbl@I have a @dre@strange smelling pot@dbl@. It seems like a clue.")
                    }
                } else {
                    append("@str@One of the guards asked me for my help in solving the|")
                    append("@str@murder. After careful examination of the crime scene and|")
                    append("@str@interrogating all suspects, I worked out who was guilty.|")
                    append("@dbl@I have @dre@indisputable evidence@dbl@ of who the murderer must be.|")
                    append("@dbl@I should take it to one of the @dre@Guards@dbl@ immediately.")
                }
            }

            if (stage == COMPLETE) {
                append("@str@One of the guards asked me for my help in solving the|")
                append("@str@murder. After careful examination of the crime scene and|")
                append("@str@interrogating all suspects, I worked out who was guilty. I|")
                append("@str@took the evidence I had collected to the Guards and|")
                append("@str@explained how it could identify the killer. Impressed with|")
                append("@str@my deductions, the killer was arrested and I was given a|")
                append("@str@fair reward for my help in solving the crime.||")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Murder Mystery")
        journal.addText(text)
        player.overlays.open(journal)
    }
}

/**
 * Connects each family member to their room evidence and the use they claimed for their poison.
 *
 * @author lare96
 */
enum class Sinclair(val npcId: Int, val contact: Position, val displayName: String, val thread: Int,
                     val barrel: Int, val barrelTile: Position, val possession: Int, val print: Int,
                     val clue: Int, val clueTile: Position, val location: String,
                     val alibi: String, val poisonClaim: String, val innocentClue: String,
                     val incriminatingClue: String) {
    ANNA(814, Position(2734, 3575), "Anna", 1809, 2656, Position(2733, 3575), 1796, 1816,
        2650, Position(2730, 3572), "compost heap",
        "I was in the library. You will have to take my word for it.",
        "Stanford let the compost heap fester. I bought poison to kill what was living in it.",
        "You catch a faint smell of poison underneath the smell of compost.",
        "The compost is teeming with maggots. Nobody used poison here."),
    BOB(815, Position(2748, 3559), "Bob", 1808, 2657, Position(2733, 3578), 1798, 1817,
        2651, Position(2730, 3559), "beehive",
        "I was out walking in the grounds. There was nobody else with me.",
        "The bees were a nuisance. I bought poison to get rid of them.",
        "There are dead bees in the empty hive and a faint smell of poison.",
        "The hive is buzzing with activity. The bees were never poisoned."),
    CAROL(816, Position(2734, 3581, 1), "Carol", 1808, 2658, Position(2733, 3581, 1), 1800, 1818,
        2652, Position(2736, 3573), "kitchen drain",
        "I was in my room. I was by myself.",
        "The kitchen drain was blocked. I bought poison to clean it.",
        "The drain looks freshly cleaned and still smells faintly of poison.",
        "The drain is still blocked and smells awful. Nobody cleaned it recently."),
    DAVID(817, Position(2739, 3581), "David", 1809, 2659, Position(2733, 3578, 1), 1802, 1819,
        2653, Position(2740, 3574, 1), "spiders' nest",
        "That's none of your business. Are we finished here?",
        "I bought poison to kill the spiders upstairs. I can't stand them.",
        "You find a few dead spiders and catch a faint smell of poison.",
        "Hundreds of spiders are ready to hatch. Nobody poisoned this nest."),
    ELIZABETH(818, Position(2746, 3581, 1), "Elizabeth", 1810, 2660, Position(2747, 3581, 1), 1804, 1820,
        2654, Position(2747, 3563), "fountain",
        "I was out. I don't have to justify myself to you.",
        "I bought poison to get rid of the mosquitoes at the fountain.",
        "There are dead mosquitoes around the fountain and a faint smell of poison.",
        "Live mosquitoes swarm over the fountain. Nobody used poison here."),
    FRANK(819, Position(2742, 3577), "Frank", 1810, 2661, Position(2747, 3577, 1), 1806, 1821,
        2655, Position(2746, 3573), "family crest",
        "Somewhere around here, probably. Could you spare me a few coins?",
        "I bought some to polish the family crest. It was getting filthy.",
        "The crest is freshly polished and smells faintly of poison.",
        "Grime almost completely covers the crest. Nobody polished it recently.");

    val dusted get() = possession + 1
}
