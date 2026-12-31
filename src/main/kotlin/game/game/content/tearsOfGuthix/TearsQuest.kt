package game.content.tearsOfGuthix

import api.predef.crafting
import api.predef.firemaking
import api.predef.mining
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import game.skill.agility.AgilityAction
import game.skill.agility.AgilityStep
import game.skill.firemaking.lightSource.LightSource
import game.skill.mining.Pickaxe
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Juna's stone bowl. Varbit 451 occupies the low two bits of the minigame varp.
 *
 * @author lare96
 */
object TearsQuest {
    const val JOURNAL_BUTTON = 3278
    const val CREATURE = 2021
    const val STONE = 4703
    const val CHISEL = 1755
    const val REACH = 14
    const val STARTED = 1
    const val COMPLETE = 2
    val LANTERN = LightSource.SAPPHIRE_LANTERN.lit
    val ROCKS = 6669..6671
    val NORTH = Position(3228, 9527, 2)
    val SOUTH = Position(3229, 9504, 2)
    private const val TITLE = "Tears of Guthix"
    private val progress = QuestProgress(PersistentVarp.TEARS_OF_GUTHIX, COMPLETE, 1, stageMask = 3)

    fun stage(plr: Player) = progress.stage(plr)

    fun finished(plr: Player) = stage(plr) == COMPLETE

    fun qualified(plr: Player) = TearsOfGuthix.questPoints(plr) >= 43 && plr.firemaking.staticLevel >= 49 &&
        plr.mining.staticLevel >= 20 && plr.crafting.staticLevel >= 20

    internal fun start(plr: Player) {
        if (plr.isAlive && qualified(plr) && progress.advance(plr, STARTED)) refresh(plr)
    }

    internal fun cross(plr: Player, creature: Npc) {
        val here = plr.position
        if (plr.isLocked || !plr.isAlive || here.z != 2 || here.x !in 3214..3239 ||
            creature.id != CREATURE || !here.isWithinDistance(creature.position, REACH) ||
            LANTERN !in plr.inventory) return
        if (stage(plr) == 0) {
            plr.sendMessage("You should ask Juna about the light creatures first.")
            return
        }
        val landing = when (here.y) {
            in 9523..9534 -> SOUTH
            in 9490..9505 -> NORTH
            else -> return
        }
        plr.sendMessage("A light creature follows the sapphire beam and lifts you over the chasm.")
        val steps = listOf(
            AgilityStep(here, 2, animation = 2046, jump = true),
            AgilityStep(landing, 5, animation = 2048),
            AgilityStep(landing, 2, animation = 2047, jump = true)
        )
        plr.submitAction(AgilityAction(plr, steps, null, valid = { plr.isAlive && LANTERN in plr.inventory }))
    }

    internal fun mine(plr: Player) {
        when {
            plr.isLocked || !plr.isAlive -> return
            stage(plr) != STARTED -> plr.sendMessage("You have no use for this stone right now.")
            STONE in plr.inventory || TearsOfGuthix.BOWL in plr.inventory ->
                plr.sendMessage("You already have enough stone for Juna.")
            plr.mining.level < 20 -> plr.sendMessage("You need level 20 Mining to extract this stone.")
            plr.inventory.isFull -> plr.sendMessage("You need a free inventory slot for the stone.")
            else -> {
                val pick = Pickaxe.computePickType(plr) ?: return Pickaxe.sendNoPickaxeMessage(plr)
                plr.animation(pick.animation)
                plr.lock(3) {
                    if (plr.isAlive && stage(plr) == STARTED && plr.inventory.add(STONE)) {
                        plr.sendMessage("You chip a piece of magic stone from the rock.")
                    }
                }
            }
        }
    }

    internal fun carve(plr: Player, slot: Int) {
        if (plr.isLocked || !plr.isAlive || stage(plr) != STARTED || plr.inventory[slot]?.id != STONE ||
            CHISEL !in plr.inventory || TearsOfGuthix.BOWL in plr.inventory) return
        if (plr.crafting.level < 20) {
            plr.sendMessage("You need level 20 Crafting to make the bowl.")
            return
        }
        plr.animation(Animation(1249))
        plr.inventory[slot] = Item(TearsOfGuthix.BOWL)
        plr.sendMessage("You carve a stone bowl for Juna.")
    }

    internal fun finish(plr: Player) {
        if (!plr.isAlive || TearsOfGuthix.BOWL !in plr.inventory || !progress.complete(plr, STARTED)) return
        plr.inventory.remove(TearsOfGuthix.BOWL)
        plr.crafting.let { it.experience += 1000.0 }
        refresh(plr)
        plr.playJingle(Jingles.QUEST_COMPLETE_1)
        plr.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\n$TITLE!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 180, TearsOfGuthix.BOWL))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("1,000 Crafting XP", 12151)
                plr.sendText("Access to the Tears of", 12152)
                plr.sendText("Guthix cave", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    internal fun refresh(plr: Player) {
        val colour = when (stage(plr)) {
            COMPLETE -> 0x00ff00
            STARTED -> 0xffff00
            else -> 0xff0000
        }
        plr.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun journal(plr: Player) {
        val journal = QuestJournalInterface(TITLE)
        with(journal) {
            when (stage(plr)) {
                0 -> {
                    addLine("@dbl@I can speak to @dre@Juna@dbl@ deep in Lumbridge Swamp Caves.")
                    newLine()
                    fun need(met: Boolean, line: String) = addLine((if (met) "@str@" else "@dre@") + line)
                    need(TearsOfGuthix.questPoints(plr) >= 43, "43 Quest Points")
                    need(plr.firemaking.staticLevel >= 49, "Level 49 Firemaking")
                    need(plr.mining.staticLevel >= 20, "Level 20 Mining")
                    need(plr.crafting.staticLevel >= 20, "Level 20 Crafting")
                }
                STARTED -> {
                    addLine("@str@I told Juna a story. She asked me to make a bowl.")
                    when {
                        TearsOfGuthix.BOWL in plr.inventory -> addLine("@dbl@I should bring the bowl to @dre@Juna@dbl@.")
                        STONE in plr.inventory -> addLine("@dbl@I need a @dre@chisel@dbl@ to carve my stone into a bowl.")
                        else -> {
                            addLine("@dbl@I can use a @dre@lit sapphire lantern@dbl@ on a light creature")
                            addLine("@dbl@to cross the chasm. I need to mine the blue rocks")
                            addLine("@dbl@on the south side and chisel the stone into a bowl.")
                        }
                    }
                }
                COMPLETE -> {
                    addLine("@str@Juna keeps my stone bowl for me.")
                    addLine("@dre@QUEST COMPLETE!")
                    newLine()
                    val days = TearsOfGuthix.daysToWait(plr)
                    if (days > 0) addLine("@dbl@I must wait $days more day(s) before collecting tears.")
                    if (!TearsOfGuthix.hasNewAdventures(plr)) {
                        addLine("@dbl@I need another quest point or ${TearsOfGuthix.experienceToGain(plr)} XP.")
                    } else if (days == 0) addLine("@dbl@I can tell Juna a story and collect tears now.")
                }
            }
        }
        plr.overlays.open(journal)
    }
}
