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
                plr.sendText("Steel gauntlets", 12151)
                plr.sendText("Gauntlet skill imbues", 12152)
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
        val journal = QuestJournalInterface("Family Crest")
        val current = stage(player)
        if (current == 0) {
            journal.addLine("@dbl@Speak to @dre@Dimintheis@dbl@ in southeast @dre@Varrock@dbl@.")
            journal.newLine()
            journal.addLine("@dbl@I need level 40 Mining, Smithing and Crafting,")
            journal.addLine("@dbl@level 59 Magic, and to defeat a level 170 demon.")
        } else {
            val entries = listOf(
                STARTED to "I agreed to restore the Fitzharmon family crest.",
                CALEB_MET to "Caleb told me the three brothers each took one piece.",
                CALEB_PAID to "Caleb gave me his piece in return for cooked fish.",
                AVAN_HINT to "Caleb told me Avan was looking for gold in the desert.",
                TRADER_MET to "The Gem trader saw Avan heading towards the scorpions.",
                AVAN_MET to "Avan asked for a ruby ring and necklace of perfect gold.",
                BOOT_MET to "Boot told me the gold is underground east of Ardougne.",
                AVAN_PAID to "Avan gave me his piece in return for the jewellery.",
                JOHNATHON_MET to "I found Johnathon poisoned at the Jolly Boar Inn.",
                JOHNATHON_CURED to "I cured Johnathon with an antipoison potion.")
            entries.filter { it.first <= current }.forEach { journal.addLine("@str@" + it.second) }
            journal.newLine()
            val next = when (current) {
                STARTED -> listOf("Find Caleb, a chef in Catherby.")
                CALEB_MET -> listOf("Bring Caleb cooked swordfish,\nbass, tuna, salmon and shrimps.")
                CALEB_PAID -> listOf("Ask Caleb where his brothers went.")
                AVAN_HINT -> listOf("Ask the Al Kharid Gem trader about Avan.")
                TRADER_MET -> listOf("Find Avan at the mine north of Al Kharid.")
                AVAN_MET -> listOf("Ask Boot in the Dwarven Mine about perfect gold.")
                BOOT_MET -> listOf("Mine, smelt and craft the perfect ruby ring and necklace.")
                AVAN_PAID -> listOf("Find Johnathon upstairs in the Jolly Boar Inn.")
                JOHNATHON_MET -> listOf("Give Johnathon an antipoison potion.")
                JOHNATHON_CURED -> when {
                    QuestRewards.owns(player, CREST) -> listOf("Return the restored crest to Dimintheis.")
                    QuestRewards.owns(player, JOHNATHON_PART) -> listOf("Put the three fragments together.")
                    else -> listOf("Chronozon has the last piece, below the Air Obelisk.",
                        "Hit him with Wind, Water, Earth\nand Fire Blast, then defeat him.")
                }
                else -> listOf("I returned the crest and received steel gauntlets.", "I earned 1 Quest Point.")
            }
            next.forEach { journal.addLine("@dbl@$it") }
            if (current == COMPLETE) journal.addLine("@red@QUEST COMPLETE!")
        }
        player.overlays.open(journal)
    }
}
