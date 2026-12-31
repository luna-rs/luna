package game.content.familyCrest

import api.predef.ext.*
import api.quest.QuestProgress
import game.content.questRewards.FamilyCrest
import game.content.questRewards.QuestRewards
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.damage.CombatDamage
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The revision-377 Fitzharmon crest stages, fragment exchanges and completion.
 *
 * @author lare96
 */
object FamilyCrestQuest {
    const val STARTED = 1
    const val CALEB_MET = 2
    const val CALEB_PAID = 3
    const val AVAN_HINT = 4
    const val TRADER_MET = 5
    const val AVAN_MET = 6
    const val BOOT_MET = 7
    const val AVAN_PAID = 8
    const val JOHNATHON_MET = 9
    const val JOHNATHON_CURED = 10
    const val COMPLETE = 11

    const val BOOT = 665
    const val CHRONOZON = 667
    const val JOURNAL = 7357
    const val PERFECT_BAR = 2365
    const val PERFECT_RING = 773
    const val PERFECT_NECKLACE = 774
    const val CALEB_PART = 779
    const val AVAN_PART = 780
    const val JOHNATHON_PART = 781
    const val CREST = 782

    val fish = listOf(373, 365, 361, 329, 315)
    val jewellery = listOf(PERFECT_RING, PERFECT_NECKLACE)
    val parts = listOf(CALEB_PART, AVAN_PART, JOHNATHON_PART)
    val antipoisons = listOf(179, 177, 175, 2446)
    val blasts = listOf(CombatSpell.WIND_BLAST, CombatSpell.WATER_BLAST, CombatSpell.EARTH_BLAST, CombatSpell.FIRE_BLAST)

    private val progress = QuestProgress(PersistentVarp.FAMILY_CREST, COMPLETE, 1)
    private val flags = PersistentVarp.FAMILY_CREST_FLAGS
    private const val ALL_BLASTS = 15

    fun stage(player: Player) = progress.stage(player)

    fun canWorkPerfectGold(player: Player) = stage(player) in AVAN_MET..BOOT_MET

    internal fun advance(player: Player, npc: Npc, from: Int): Boolean {
        if (!near(player, npc) || stage(player) != from || !progress.advance(player, from + 1)) return false
        refresh(player)
        return true
    }

    internal fun handIn(player: Player, npc: Npc, from: Int, supplies: List<Int>, fragment: Int) {
        if (supplies.any { !player.inventory.contains(it) } || !advance(player, npc, from)) return
        supplies.forEach { player.inventory.remove(Item(it)) }
        player.inventory.add(Item(fragment))
    }

    internal fun near(player: Player, npc: Npc) =
        player.isAlive && npc.state == EntityState.ACTIVE && player.position.isWithinDistance(npc.position, 2)

    internal fun missing(player: Player, fragment: Int) =
        !QuestRewards.owns(player, fragment) && !QuestRewards.owns(player, CREST)

    internal fun restore(player: Player) {
        if (stage(player) != JOHNATHON_CURED || QuestRewards.owns(player, CREST)) return
        if (parts.any { !player.inventory.contains(it) }) {
            player.sendMessage("You need all three pieces to restore the crest.")
            return
        }
        parts.forEach { player.inventory.remove(Item(it)) }
        player.inventory.add(Item(CREST))
        player.sendMessage("You have restored the Family Crest.")
    }

    fun landed(player: Player, spell: CombatSpell): Boolean {
        val index = blasts.indexOf(spell)
        return index >= 0 && player.varpManager.getValue(flags) and (1 shl index) != 0
    }

    internal fun recordBlast(damage: CombatDamage, index: Int) {
        val player = damage.attacker as? Player ?: return
        if ((damage.victim as? Npc)?.id != CHRONOZON || stage(player) != JOHNATHON_CURED || !damage.isAccurate) return
        val varps = player.varpManager
        varps.setAndSendValue(flags, varps.getValue(flags) or (1 shl index))
        player.sendMessage("Chronozon weakens...")
    }

    internal fun dropFragment(player: Player, demon: Npc) {
        if (stage(player) != JOHNATHON_CURED || player.varpManager.getValue(flags) and ALL_BLASTS != ALL_BLASTS ||
            !missing(player, JOHNATHON_PART)) return
        val existing = player.world.locator.findItems(demon.position, 10) {
            it.id == JOHNATHON_PART && it is DeathGroundItem && it.view.isViewableFor(player)
        }
        if (existing.isNotEmpty()) return
        val view = ChunkUpdatableView.localView(player)
        player.world.addItem(DeathGroundItem(player.context, JOHNATHON_PART, 1, demon.position, view, demon))
    }

    internal fun finish(player: Player, npc: Npc) {
        if (!near(player, npc) || !player.inventory.contains(CREST) || !progress.complete(player, JOHNATHON_CURED)) return
        val crest = Item(CREST, player.inventory.computeAmountForId(CREST))
        player.inventory.remove(crest)
        val banked = player.bank.computeAmountForId(CREST)
        if (banked > 0) player.bank.remove(Item(CREST, banked))
        player.inventory.add(Item(FamilyCrest.STEEL_GAUNTLETS))
        val varps = player.varpManager
        varps.setAndSendValue(flags, varps.getValue(flags) and ALL_BLASTS.inv())
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nFamily Crest Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, FamilyCrest.STEEL_GAUNTLETS))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("Some Steel Gauntlets", 12151)
                plr.sendText("Gauntlet Skill Imbues", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to @dre@Dimintheis@dbl@ in @dre@East|")
                append("@dre@Varrock|")
                append("@dbl@To complete this quest I need:|")
                append("@dre@Level 40 Mining|")
                append("@dre@Level 40 Crafting|")
                append("@dre@Level 40 Smithing|")
                append("@dre@Level 59 Magic|")
                append("@dbl@I also need to be able to defeat a @dre@level 170 Demon")
                return@buildString
            }
            append("@str@I have agreed to restore Dimintheis' family crest to him.|")
            if (stage > STARTED) {
                append("@str@I found Caleb working as a Chef in Catherby and told him of|")
                append("@str@my Quest for his father to restore his Family Crest.|")
                append("@str@I discovered the Crest had been split into three with each|")
                append("@str@of Dimintheis' three sons taking a piece each.|")
            } else if (stage == STARTED) {
                append("@dbl@I need to find his son @dre@Caleb@dbl@. The last Dimintheis heard of|")
                append("@dbl@him he was a great @dre@chef@dbl@ beyond @dre@White Wolf Mountain")
            }

            if (stage > CALEB_MET) {
                append("@str@I gave Caleb the Swordfish, Bass, Tuna, Salmon and Shrimp|")
                append("@str@he needed for his salad in return for his crest piece.|")
            } else if (stage == CALEB_MET) {
                append("@dre@Caleb@dbl@ will let me have @dre@his piece@dbl@ in return for:|")
                if (player.inventory.contains(361)) {
                    append("@str@I have cooked Tuna with me|")
                } else {
                    append("@dre@one cooked Tuna|")
                }
                if (player.inventory.contains(365)) {
                    append("@str@I have cooked Bass with me|")
                } else {
                    append("@dre@one cooked Bass|")
                }
                if (player.inventory.contains(329)) {
                    append("@str@I have cooked Salmon with me|")
                } else {
                    append("@dre@one cooked Salmon|")
                }
                if (player.inventory.contains(315)) {
                    append("@str@I have cooked Shrimp with me|")
                } else {
                    append("@dre@one cooked Shrimp|")
                }
                if (player.inventory.contains(373)) {
                    append("@str@I have cooked Swordfish with me")
                } else {
                    append("@dre@one cooked Swordfish")
                }
            }

            if (stage == CALEB_PAID) {
                append("@dbl@I have @dre@one@dbl@ crest piece, I need to find the other @dre@two")
            }

            if (stage == AVAN_HINT) {
                append("@dre@Caleb@dbl@ told me his brother @dre@Avan@dbl@ is on a treasure hunt in the|")
                append("@dre@desert@dbl@ somewhere - I should search for him there")
            }

            if (stage == TRADER_MET) {
                append("@dbl@The @dre@Al-Kharid Gem Trader@dbl@ told me that @dre@Avan@dbl@ is wearing a|")
                append("@dre@yellow cape@dbl@, and headed into the @dre@desert@dbl@ by the @dre@scorpions")
            }

            if (stage > AVAN_MET) {
                append("@str@I found Avan by some gold rocks North of Al-Kharid.|")
            } else if (stage == AVAN_MET) {
                append("@dbl@I should find a dwarf named @dre@Boot@dbl@ who lives somewhere in|")
                append("@dre@the mountains@dbl@ and knows where to find @dre@'Perfect Gold'")
            }

            if (stage > BOOT_MET) {
                append("@str@Avan gave me his crest piece in return for a ruby ring and|")
                append("@str@ruby necklace made of high quality 'perfect gold'.|")
            } else if (stage == BOOT_MET) {
                append("@dre@Avan@dbl@ will give me his @dre@crest piece@dbl@ if I can bring him a @dre@ruby|")
                append("@dre@ring@dbl@ and @dre@ruby necklace@dbl@ made from @dre@'perfect gold'|")
                append("@dre@Boot@dbl@ told me @dre@'perfect gold'@dbl@ can be found @dre@underground|")
                append("@dbl@somewhere @dre@East@dbl@ of @dre@Ardougne@dbl@, but is difficult to get to|")
                if (player.inventory.contains(PERFECT_RING)) {
                    append("@str@I have a ruby ring made of 'perfect gold' with me|")
                } else {
                    append("@dbl@I need to make a @dre@ruby ring@dbl@ made of @dre@'perfect gold'|")
                }
                if (player.inventory.contains(PERFECT_NECKLACE)) {
                    append("@str@I have a ruby necklace made of 'perfect gold' with me|")
                } else {
                    append("@dbl@I need to make a @dre@ruby necklace@dbl@ made of @dre@'perfect gold'|")
                }
            }

            if (stage == AVAN_PAID) {
                append("@dbl@The @dre@final crest@dbl@ piece is with their brother @dre@Johnathon@dbl@ who is|")
                append("@dbl@a magical demon hunter at a @dre@tavern@dbl@ near the @dre@wilderness")
            }

            if (stage > JOHNATHON_MET) {
                append("@str@I found Johnathan looking very ill at the Jolly Boar Inn.|")
                append("@str@He soon recovered when I used an antipoison potion on|")
                append("@str@him.|")
            } else if (stage == JOHNATHON_MET) {
                append("@dbl@I found @dre@Johnathon@dbl@ looking very ill at the @dre@Jolly Boar Inn")
            }

            if (stage > JOHNATHON_CURED) {
                append("@str@I took all three pieces of the crest back to Dimintheis in|")
                append("@str@Varrock. As a reward Dimintheis gave me some magical|")
                append("@str@gauntlets that could be enchanted by his sons to give|")
                append("@str@them bonuses in specific skills, and would always return|")
                append("@str@to Dimintheis for me to reclaim if I ever lost them||")
                append("@red@QUEST COMPLETE!")
            } else if (stage == JOHNATHON_CURED) {
                append("@dre@Johnathon@dbl@ lost his piece of the family crest to a demon|")
                append("@dbl@named @dre@Chronozon@dbl@ under the @dre@Air Obelisk@dbl@ in the @dre@Wilderness|")
                append("@dre@Chronozon@dbl@ is very powerful. I need to hit him with each of|")
                append("@dbl@the @dre@four spells of death@dbl@ before he can be defeated")
            }
        }
        val journal = QuestJournalInterface("Family Crest")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
