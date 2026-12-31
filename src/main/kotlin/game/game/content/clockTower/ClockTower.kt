/*
 * Adapted from LostCityRS/Content, quest_cog at
 * 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. See LICENSE.txt.
 */
package game.content.clockTower

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/** Brother Kojo's request, one placement flag per cog, and the Clock Tower journal. */
object ClockTower {

    const val KOJO = 223
    const val JOURNAL_BUTTON = 7353
    const val STARTED = 1
    const val ALL_PLACED = 5
    const val COMPLETE = 8
    const val ACCEPT = "OK old monk, what can I do?"
    const val FINISH_SPEECH = "I have replaced all the cogs!"

    const val BUCKET = 1925
    const val WATER = 1929
    const val ICE_GLOVES = 1580

    private const val COINS = 995
    private const val COIN_PILE = 1000
    private const val CASH_REWARD = 500
    private const val COOLED = 1
    private const val TROUGH_POISONED = 1 shl 4
    private val progress = QuestProgress(PersistentVarp.CLOCK_TOWER, COMPLETE, 1, stageMask = 0xf)

    enum class Cog(val item: Int, val spindle: Int, val bit: Int, val ground: Position, val pole: Position) {
        RED(23, 29, 4, Position(2583, 9613), Position(2568, 3243)),
        BLACK(21, 30, 2, Position(2613, 9639), Position(2570, 9642)),
        BLUE(22, 32, 1, Position(2574, 9633), Position(2569, 3240, 1)),
        WHITE(20, 31, 3, Position(2577, 9655), Position(2567, 3241, 2));

        val colour: String get() = name.lowercase().replaceFirstChar { it.uppercaseChar() }
        val flag: Int get() = 1 shl bit
    }

    val cogItems = Cog.entries.map { it.item }.toSet()

    fun stage(player: Player): Int = progress.stage(player)
    fun placed(player: Player, cog: Cog): Boolean = flags(player) and cog.flag != 0
    fun cooled(player: Player): Boolean = flags(player) and COOLED != 0
    fun troughPoisoned(player: Player): Boolean =
        player.varpManager.getValue(PersistentVarp.CLOCK_TOWER) and TROUGH_POISONED != 0

    internal fun markTrough(player: Player) {
        val varps = player.varpManager
        varps.setAndSendValue(PersistentVarp.CLOCK_TOWER, varps.getValue(PersistentVarp.CLOCK_TOWER) or TROUGH_POISONED)
    }

    private fun flags(player: Player): Int = player.varpManager.getValue(PersistentVarp.CLOCK_TOWER_COGS)

    private fun flag(player: Player, bit: Int) {
        player.varpManager.setAndSendValue(PersistentVarp.CLOCK_TOWER_COGS, flags(player) or bit)
    }

    fun canTakeCog(player: Player, item: Int): Boolean {
        when {
            stage(player) == 0 -> player.sendMessage("You must speak to Brother Kojo to begin this quest.")
            stage(player) == COMPLETE -> player.sendMessage("You have already completed this quest.")
            cogItems.any { player.inventory.contains(it) } ->
                player.sendMessage("The cogs are too heavy to carry more than one at a time.")
            item == Cog.WHITE.item && !troughPoisoned(player) ->
                player.sendMessage("The dungeon rats are still guarding the cog. Try the food trough.")
            item == Cog.BLACK.item && !cooled(player) -> {
                if (!player.equipment.contains(ICE_GLOVES)) {
                    player.sendMessage("The cog is red hot from the flames. You cannot pick it up.")
                    return false
                }
                if (!player.inventory.hasSpaceFor(Item(item))) return true
                flag(player, COOLED)
                player.sendMessage("The ice gloves cool down the cog. You can carry it now.")
                return true
            }
            else -> return true
        }
        return false
    }

    fun coolCog(player: Player, waterSlot: Int) {
        if (!player.isAlive || cooled(player)) return
        if (stage(player) !in STARTED..ALL_PLACED || cogItems.any { player.inventory.contains(it) }) {
            canTakeCog(player, Cog.BLACK.item)
            return
        }
        if (!player.inventory.contains(waterSlot, WATER) || !player.inventory.remove(waterSlot, Item(WATER))) return
        player.inventory.add(BUCKET)
        flag(player, COOLED)
        player.sendMessage("You pour water over the cog. It quickly cools down enough to take.")
    }

    fun useCog(player: Player, cog: Cog, spindle: Int, position: Position, slot: Int) {
        if (spindle != cog.spindle || position != cog.pole) {
            player.sendMessage("The cog doesn't seem to fit.")
            return
        }
        if (placed(player, cog)) {
            player.sendMessage("You have already placed a cog here.")
            return
        }
        if (stage(player) !in STARTED until ALL_PLACED ||
            (cog == Cog.WHITE && !troughPoisoned(player)) || (cog == Cog.BLACK && !cooled(player)) ||
            !player.inventory.contains(slot, cog.item) || !player.inventory.remove(slot, Item(cog.item))) return
        flag(player, cog.flag)
        progress.advance(player, STARTED + Cog.entries.count { placed(player, it) })
        refresh(player)
        player.sendMessage("The cog fits perfectly.")
    }

    fun talk(player: Player, npc: Npc) {
        if (!near(player, npc)) return
        val dialogue = player.newDialogue()
        when (stage(player)) {
            0 -> dialogue.npc(KOJO, "Hello adventurer. My name is Brother Kojo.",
                "Do you happen to know the time?")
                .npc(KOJO, "The clock has broken down, and nobody knows the right time.",
                    "Could you help me repair it? I'll pay you for your help.")
                .let { offer(it, npc) }
            STARTED -> dialogue.npc(KOJO, "You'll find the cogs in the rooms below us.",
                "Fit one cog on a spindle on each of the four tower levels.")
            2 -> dialogue.npc(KOJO, "You've placed one cog! Come back after you've placed the other three.")
            3 -> dialogue.npc(KOJO, "Two down and two to go.")
            4 -> dialogue.npc(KOJO, "Only one cog left.")
            ALL_PLACED -> dialogue.npc(KOJO, "How are the repairs coming along?")
                .player(FINISH_SPEECH)
                .npc(KOJO, "Listen! The clock is working again. Thank you for your help.",
                    "As promised, here's your reward.")
                .then { if (near(it, npc)) finish(it) }
            COMPLETE -> dialogue.npc(KOJO, "Hello, traveller. You've done a grand job with the clock.")
        }
        dialogue.open()
    }

    private fun offer(dialogue: DialogueQueueBuilder, npc: Npc): DialogueQueueBuilder =
        dialogue.options(ACCEPT, { p ->
            p.newDialogue()
                .npc(KOJO, "There are four cogs in the cellar. They're heavy,",
                    "so carry them one at a time.")
                .npc(KOJO, "One goes on each level. Match it to the right spindle.",
                    "Be careful down there. The cellar is full of strange beasts!")
                .then { if (near(it, npc) && progress.advance(it, STARTED)) refresh(it) }.open()
        }, "How much reward are we talking?", { p ->
            p.newDialogue().npc(KOJO, "I'm only a monk, but I'll pay you fairly for the repairs.")
                .let { offer(it, npc) }.open()
        }, "Not now old monk.", { p ->
            p.newDialogue().npc(KOJO, "Come back if you change your mind.").open()
        })

    private fun near(player: Player, npc: Npc): Boolean =
        player.isAlive && npc.state == EntityState.ACTIVE && player.position.isWithinDistance(npc.position, 2)

    private fun finish(player: Player) {
        if (Cog.entries.any { !placed(player, it) }) return
        val reward = Item(COINS, CASH_REWARD)
        if (!player.inventory.hasSpaceFor(reward)) {
            player.sendMessage("You need space to receive your reward.")
            return
        }
        if (!progress.complete(player, ALL_PLACED)) return
        player.inventory.add(reward)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nClock Tower Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, COIN_PILE))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("500 Coins", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            when (stage) {
                0 -> {
                    append("@dbl@I can start this quest by talking to @dre@Brother Kojo@dbl@ at the|@dre@Clock Tower@dbl@ which is located @dre@South@dbl@ of @dre@Ardougne|")
                }
                STARTED, 2, 3, 4 -> {
                    append("@str@I spoke to Brother Kojo at the Clock Tower South of|@str@Argougne and agreed to help him repair the clock.|")
                    append("@dbl@To repair the clock I need to find the four coloured cogs|@dbl@and place them on the four correctly coloured spindles.|")
                    if (!placed(player, Cog.BLUE)) {
                        append("@dbl@I haven't placed the @dre@Blue Cog@dbl@ on its @dre@spindle@dbl@ yet|")
                    } else {
                        append("@str@I have successfully placed the Blue Cog on its spindle|")
                    }
                    if (!placed(player, Cog.BLACK)) {
                        append("@dbl@I haven't placed the @dre@Black Cog@dbl@ on its @dre@spindle@dbl@ yet|")
                    } else {
                        append("@str@I have successfully placed the Black Cog on its spindle|")
                    }
                    if (!placed(player, Cog.WHITE)) {
                        append("@dbl@I haven't placed the @dre@White Cog@dbl@ on its @dre@spindle@dbl@ yet|")
                    } else {
                        append("@str@I have successfully placed the White Cog on its spindle|")
                    }
                    if (!placed(player, Cog.RED)) {
                        append("@dbl@I haven't placed the @dre@Red Cog@dbl@ on its @dre@spindle@dbl@ yet")
                    } else {
                        append("@str@I have successfully placed the Red Cog on its spindle")
                    }
                }
                ALL_PLACED -> {
                    append("@str@I spoke to Brother Kojo at the Clock Tower South of|@str@Argougne and agreed to help him repair the clock.|")
                    append("@str@I have placed all four cogs successfully on the spindles.|")
                    append("@dbl@I should speak to @dre@Brother Kojo@dbl@ and claim my @dre@reward")
                }
                COMPLETE -> {
                    append("@str@I spoke to Brother Kojo at the Clock Tower South of|@str@Argougne and agreed to help him repair the clock.|")
                    append("@str@I have placed all four cogs successfully on the spindles.|")
                    append("@str@Brother Kojo was grateful for all my help and rewarded me.||")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface("Clock Tower")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
