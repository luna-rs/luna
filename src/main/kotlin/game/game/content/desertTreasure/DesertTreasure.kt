package game.content.desertTreasure

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.questRewards.QuestRewards
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import api.quest.QuestProgress
import game.content.priestInPeril.PriestInPeril
import game.content.quests.QuestGates
import game.content.templeOfIkov.TempleOfIkov
import game.content.waterfallQuest.WaterfallQuest
import game.obj.entrances.Entrance
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.varp.Varbit
import io.luna.game.model.mob.varp.PersistentVarp.*
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Revision 377 packs the pyramid and mirrors alongside the low fifteen stage bits.
 *
 * @author lare96
 */
object DesertTreasure {
    const val JOURNAL = 12852
    const val HUNT = 11
    const val PYRAMID = 13
    const val COMPLETE = 15
    private val progress = QuestProgress(DESERT_TREASURE, COMPLETE, 3, stageMask = 0x7fff)
    val requirements = mapOf(Skill.MAGIC to 50, Skill.FIREMAKING to 50, Skill.THIEVING to 53, Skill.SLAYER to 10)

    fun stage(p: Player) = progress.stage(p)
    fun completed(p: Player) = stage(p) == COMPLETE
    fun hunting(p: Player) = stage(p) == HUNT

    fun qualifies(p: Player) = requirements.all { (skill, level) -> p.skill(skill).staticLevel >= level } &&
        (!QuestGates.enabled() || TempleOfIkov.completed(p) && PriestInPeril.stage(p) >= PriestInPeril.COMPLETE &&
            WaterfallQuest.stage(p) >= WaterfallQuest.COMPLETE)

    internal fun advance(p: Player, expected: Int, next: Int) {
        if (stage(p) == expected && progress.advance(p, next)) refresh(p)
    }

    fun login(p: Player) {
        // Read the persistent credit for Eblis before the next attribute save.
        p.defeated
        refresh(p)
    }

    fun refresh(p: Player) {
        val colour = when (stage(p)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        p.queue(WidgetColourMessageWriter(JOURNAL, colour))
        // A full write to 440 also replaces the transient ring-of-visibility bit.
        if (p.equipment.contains(4657)) p.sendVarbit(Varbit(393, 1))
    }

    fun allow(p: Player, entrance: Entrance): Boolean {
        val reason = when (entrance) {
            Entrance.SMOKE_DUNGEON_DOWN -> if (stage(p) < HUNT) "I have no reason to enter that smoky well." else null
            Entrance.ICE_PATH_CAVE_IN -> if (p.trolls < 5) "Ice blocks the cave. Defeat five ice trolls first." else null
            Entrance.SHADOW_DUNGEON_DOWN -> if (!p.equipment.contains(4657)) "I can't see a ladder." else null
            Entrance.JALDRAOCHT_PYRAMID_DOOR, Entrance.JALDRAOCHT_PYRAMID_DOOR_2 ->
                if (stage(p) < PYRAMID && p.position.y >= 2900) "The four diamonds seal the pyramid." else null
            Entrance.JALDRAOCHT_PYRAMID_TUNNEL -> if (!completed(p)) "The passage is sealed from inside." else null
            else -> null
        }
        if (reason == null || !QuestGates.enabled()) return true
        p.sendMessage(reason)
        return false
    }

    fun finish(p: Player) {
        if (p.diamonds != 15 || !progress.complete(p, PYRAMID)) return
        p.skill(Skill.MAGIC).addExperience(20_000.0)
        refresh(p)
        p.playJingle(Jingles.QUEST_COMPLETE_1)
        p.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed Desert Treasure!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, 4675))
                plr.sendText("3 Quest Points", 12150)
                plr.sendText("20,000 Magic XP", 12151)
                plr.sendText("Access to Ancient Magicks", 12152)
                for (row in 12153..12155) plr.sendText("", row)
            }
        })
    }

    fun journal(p: Player) {
        val journal = QuestJournalInterface("Desert Treasure")
        val stage = stage(p)
        fun line(text: String, done: Boolean = false) = journal.addLine((if (done) "@str@" else "@dbl@") + text)
        when (stage) {
            0 -> {
                line("Talk to the archaeologist at the Bedabin Camp.")
                line("50 Magic, 50 Firemaking, 53 Thieving, 10 Slayer.")
                line("The Dig Site, The Tourist Trap, Temple of Ikov,")
                line("Priest in Peril, Waterfall Quest, Troll Stronghold.")
            }
            1 -> line("Take the etchings to the Dig Site exam centre.")
            2 -> line("Ask the archaeological expert for his translation.")
            3 -> line("Return the translation to the Bedabin Camp.")
            4 -> line("Offer to share the treasure with the archaeologist.")
            5 -> line("Buy a Bandit's brew and ask about four diamonds.")
            6 -> line("Ask Eblis in the Bandit Camp about the diamonds.")
            7 -> {
                line("Eblis needs these supplies for his spell:")
                for (material in Introduction.materials.values) {
                    val left = material.count - material.paid(p)
                    line("${material.name}: $left left", left == 0)
                }
            }
            8, 9 -> line("Speak to Eblis in the Bandit Camp again.")
            10 -> line("Meet Eblis at the mirrors east of the camp.")
            HUNT -> {
                line("I helped Eblis build the mirrors.", true)
                line("Use each diamond on its matching obelisk.")
                for (gem in Diamond.values()) {
                    val hint = when {
                        gem.placed(p) -> "set in the pyramid"
                        QuestRewards.owns(p, gem.item) -> "recovered"
                        else -> gem.hint(p)
                    }
                    line("${gem.title}: $hint", gem.placed(p))
                }
            }
            PYRAMID -> {
                line("I placed all four diamonds.", true)
                line("Descend the pyramid and find Azzanadra.")
            }
            COMPLETE -> {
                line("I freed Azzanadra and learnt Ancient Magicks.", true)
                line("I can switch books at the pyramid altar.")
                journal.addLine("@dre@QUEST COMPLETE!")
            }
        }
        p.overlays.open(journal)
    }
}

/**
 * Fields shared with the 377 client. Write only the bits owned by the current interaction.
 *
 * @author lare96
 */
internal class Field(private val varp: PersistentVarp, private val shift: Int, private val width: Int = 1) {
    init {
        require(width in 1..31 && shift in 0..(32 - width))
    }

    private val mask = (1 shl width) - 1

    operator fun getValue(p: Player, property: kotlin.reflect.KProperty<*>) =
        (p.varpManager.getValue(varp) ushr shift) and mask

    operator fun setValue(p: Player, property: kotlin.reflect.KProperty<*>, value: Int) {
        require(value in 0..mask)
        val current = p.varpManager.getValue(varp)
        p.varpManager.setAndSendValue(varp, (current and (mask shl shift).inv()) or (value shl shift))
    }
}

internal var Player.mirrors by Field(DESERT_TREASURE, 20)
internal var Player.torches by Field(DESERT_TREASURE_MATERIALS, 1, 4)
internal var Player.blood by Field(DESERT_TREASURE_DIAMONDS, 3, 4)
internal var Player.fareed by Field(DESERT_TREASURE_DIAMONDS, 9)
internal var Player.kamil by Field(DESERT_TREASURE_DIAMONDS, 10)
internal var Player.trolls by Field(DESERT_TREASURE_DIAMONDS, 11, 5)
internal var Player.parents by Field(DESERT_TREASURE_DIAMONDS, 17, 2)
internal var Player.ice by Field(DESERT_TREASURE_DIAMONDS, 19, 5)
internal var Player.shadow by Field(DESERT_TREASURE_DIAMONDS, 24, 5)
internal var Player.gate by Field(DESERT_TREASURE_DIAMONDS, 31)
internal var Player.diamonds by Field(DESERT_TREASURE, 15, 4)
internal var Player.defeated by Attr.int().persist("dt_defeated")
internal var Player.locks by Attr.int()
internal var Player.torchDeadline by Attr.long()
internal var Player.trapCooldown by Attr.int()

/**
 * Each native column, its diamond and its journal lead.
 *
 * @author lare96
 */
enum class Diamond(val title: String, val item: Int, val column: Int, val bit: Int, val hint: (Player) -> String) {
    BLOOD("Blood", 4670, 6482, 8, { when (it.blood) {
        0 -> "speak to Malak in Canifis."
        1 -> "take silver to Ruantun in Draynor."
        2 -> "have the pot blessed on Entrana."
        3 -> "ask Malak to fill the blessed pot."
        4 -> "add garlic and spice. Find the tomb."
        else -> "collect my reward from Malak."
    } }),
    ICE("Ice", 4671, 6488, 4, { when {
        it.parents == 3 -> "reunite the child with its parents."
        it.kamil == 1 -> "wear spiked boots. Free both trolls."
        it.ice == 0 -> "give the crying child chocolate cake."
        it.trolls < 5 -> "defeat ${5 - it.trolls} more ice trolls."
        else -> "follow the wolves to Kamil."
    } }),
    SMOKE("Smoke", 4672, 6485, 1, { when {
        it.gate == 1 -> "defeat Fareed beyond the gate."
        it.torches == 15 -> "open the chest in the smoke dungeon."
        else -> "light all four torches near the well."
    } }),
    SHADOW("Shadow", 4673, 6491, 2, { when (it.shadow) {
        0 -> "speak to Rasolo by Baxtorian Falls."
        1 -> "pick the Bandit Camp chest locks."
        2 -> "return the gilded cross to Rasolo."
        else -> "wear the ring and defeat Damis twice."
    } });

    fun placed(p: Player) = p.diamonds and bit != 0

    fun award(p: Player): Boolean {
        if (!DesertTreasure.hunting(p) || placed(p) || QuestRewards.owns(p, item)) return false
        p.defeated = p.defeated or bit
        if (!QuestRewards.give(p, item)) {
            p.sendMessage("Make room and speak to Eblis at the mirrors to reclaim the diamond.")
            return false
        }
        return true
    }

    fun insert(p: Player) {
        if (!DesertTreasure.hunting(p) || placed(p) || p.defeated and bit == 0 || !p.inventory.remove(item)) return
        p.diamonds = p.diamonds or bit
        p.sendMessage("The $title diamond sinks into the obelisk.")
        if (p.diamonds == 15) {
            DesertTreasure.advance(p, DesertTreasure.HUNT, DesertTreasure.PYRAMID)
        } else DesertTreasure.refresh(p)
    }
}
