package game.content.witchsHouse

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.*
import api.quest.QuestProgress
import game.obj.doors.QuestDoors
import game.player.Jingles
import game.player.QuestJournalInterface
import game.player.Sound
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The saved stages and security puzzles of Witch's House, adapted from Lost City's revision-377 scripts.
 *
 * @author lare96
 */
object WitchsHouse {
    const val STARTED = 1
    const val FOUND_MAGNET = 2
    const val MOUSE_DOOR = 3
    const val READ_DIARY = 5
    const val DEFEATED = 6
    const val COMPLETE = 7

    const val JOURNAL = 7351
    const val BOY = 895
    const val NORA = 896
    const val MOUSE = 901
    const val BALL = 2407
    const val DIARY = 2408
    const val FRONT_KEY = 2409
    const val MAGNET = 2410
    const val SHED_KEY = 2411
    const val GLOVES = 1059
    const val CHEESE = 1985

    const val FRONT_DOOR = 2861
    const val BACK_DOOR = 2862
    const val SHED_DOOR = 2863
    const val FOUNTAIN = 2864
    const val EAST_GATE = 2865
    const val WEST_GATE = 2866
    const val POT = 2867
    const val CUPBOARD = 2868
    const val OPEN_CUPBOARD = 2869
    const val MOUSE_HOLE = 2870
    const val UPSTAIRS = 1730
    const val DOWNSTAIRS = 1731
    const val LADDER_DOWN = 1754
    const val LADDER_UP = 1755

    val boy = Position(2928, 3456)
    val frontDoor = Position(2901, 3473)
    val backDoor = Position(2901, 3465)
    val shedDoor = Position(2934, 3463)
    val fountain = Position(2909, 3470)
    val eastGate = Position(2902, 9874)
    val pot = Position(2900, 3474)
    val cupboard = Position(2898, 9873)
    val mouseHole = Position(2903, 3466)
    val upstairs = Position(2906, 3469)
    val downstairs = Position(2906, 3470, 1)
    val upperLadder = Position(2907, 3476)
    val lowerLadder = Position(2907, 9876)
    val diary = Position(2900, 3473, 1)
    val ball = Position(2935, 3460)
    val experiment = Position(2935, 3462)
    val gardenExit = Position(2929, 3456)

    private val progress = QuestProgress(PersistentVarp.WITCHS_HOUSE, COMPLETE, 4)
    internal var Player.frontUnlocked by Attr.boolean().persist("witchs_house_front_unlocked")
    internal var Player.insulatedGate by Attr.boolean().persist("witchs_house_insulated_gate")
    internal var Player.mouseDoorReset by Attr.boolean().persist("witchs_house_mouse_door_reset")
    internal var Player.shedUnlocked by Attr.boolean().persist("witchs_house_shed_unlocked")

    fun stage(player: Player) = progress.stage(player)

    fun active(player: Player) = stage(player) in STARTED until COMPLETE

    internal fun openedMouseDoor(player: Player) = stage(player) >= MOUSE_DOOR && !player.mouseDoorReset

    internal fun advance(player: Player, next: Int) {
        if (progress.advance(player, next)) refresh(player)
    }

    internal fun owns(player: Player, id: Int) = player.inventory.contains(id) || player.bank.contains(id)

    internal fun offerProp(player: Player, id: Int, found: String, empty: String): Boolean {
        val item = Item(id)
        if (owns(player, id)) {
            player.sendMessage(empty)
            return false
        }
        if (!player.inventory.add(item)) {
            player.sendMessage("You need a free inventory space.")
            return false
        }
        player.sendMessage(found)
        return true
    }

    internal fun crossFront(player: Player, door: GameObject) {
        QuestDoors.cross(player, door) {
            if (active(player) && !player.frontUnlocked && player.inventory.contains(FRONT_KEY)) {
                player.frontUnlocked = true
                player.sendMessage("You unlock the front door with the key.")
            }
        }
    }

    internal fun crossGate(player: Player, gate: GameObject) {
        QuestDoors.cross(player, gate) {
            if (active(player) && player.frontUnlocked &&
                player.equipment[Equipment.HANDS]?.id == GLOVES && !player.insulatedGate) {
                player.insulatedGate = true
                player.sendMessage("Your leather gloves insulate you from the gate.")
            }
        }
    }

    internal fun searchCupboard(player: Player) {
        offerProp(player, MAGNET, "You find a magnet in the cupboard.", "There is nothing else in the cupboard.")
        if (player.inventory.contains(MAGNET) &&
            player.frontUnlocked && player.insulatedGate && stage(player) == STARTED) {
            advance(player, FOUND_MAGNET)
        }
    }

    internal fun crossShed(player: Player, door: GameObject) {
        QuestDoors.cross(player, door) {
            if (stage(player) < DEFEATED && openedMouseDoor(player) && !player.shedUnlocked &&
                player.inventory.contains(SHED_KEY)) {
                player.shedUnlocked = true
                player.sendMessage("You unlock the shed with the fountain key.")
            }
        }
    }

    internal fun readDiary(player: Player) {
        if (stage(player) == MOUSE_DOOR && openedMouseDoor(player)) advance(player, READ_DIARY)
        player.overlays.open(WitchsDiary())
    }

    internal fun lostToNora(player: Player) {
        if (stage(player) == MOUSE_DOOR) player.mouseDoorReset = true
        player.shedUnlocked = false
        for (id in listOf(SHED_KEY, BALL)) {
            val count = player.inventory.computeAmountForId(id)
            if (count > 0) player.inventory.remove(Item(id, count))
        }
        player.move(gardenExit)
    }

    internal fun takeBall(player: Player) {
        when (stage(player)) {
            0 -> player.sendMessage("The ball seems to belong to someone else.")
            COMPLETE -> player.sendMessage("You leave the witch's other ball where it is.")
            DEFEATED -> if (offerProp(player, BALL, "You pick up the boy's ball.", "You already have the boy's ball.")) {
                player.playSound(Sound.PICKUP_ITEM)
            }
            else -> if (openedMouseDoor(player) && player.shedUnlocked) WitchsExperiment.disturb(player)
                    else player.sendMessage(ballHint(player))
        }
    }

    private fun ballHint(player: Player): String = when {
        stage(player) == STARTED && !player.frontUnlocked -> "Open the front door with the key from under the flowerpot."
        stage(player) == STARTED && !player.insulatedGate -> "Wear leather gloves and open the cellar gate."
        !openedMouseDoor(player) -> when {
            stage(player) >= FOUND_MAGNET && player.inventory.contains(MAGNET) ->
                "Lure the mouse with cheese and use the magnet on it to unlock the garden door."
            player.bank.contains(MAGNET) -> "Get the magnet from your bank."
            else -> "Search the cellar cupboard for a magnet."
        }
        player.inventory.contains(SHED_KEY) -> "Open the shed door with the fountain key in your inventory."
        player.bank.contains(SHED_KEY) -> "Get the shed key from your bank and open the shed door."
        else -> "Search the garden fountain for the shed key."
    }

    internal fun finish(player: Player) {
        if (!player.inventory.contains(BALL) || !progress.complete(player, DEFEATED)) return
        player.inventory.remove(Item(BALL))
        player.skill(Skill.HITPOINTS).addExperience(6325.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nWitches' House Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 180, BALL))
                plr.sendText("4 Quest Points", 12150)
                plr.sendText("6,325 Hitpoints XP", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
    }

    internal fun refresh(player: Player) {
        player.queue(WidgetColourMessageWriter(JOURNAL, when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }))
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            when (stage) {
                0 -> {
                    append("@dbl@I can start this quest by speaking to the @dre@little boy|@dbl@standing by the long garden just @dre@north of taverley|")
                    append("@dbl@I must be able to defeat a @dre@level 53 enemy")
                }
                STARTED -> {
                    append("@str@A small boy has kicked his ball over the fence into the|@str@nearby garden, and I have agreed to retrieve it for him.|")
                    append("@dbl@I should find a way into the @dre@garden@dbl@ where the @dre@ball@dbl@ is")
                }
                FOUND_MAGNET -> {
                    append("@str@A small boy has kicked his ball over the fence into the|@str@nearby garden, and I have agreed to retrieve it for him.|")
                    append("@dbl@I have found a @dre@magnet@dbl@ in a cupboard in the basement")
                }
                MOUSE_DOOR, READ_DIARY -> {
                    append("@str@A small boy has kicked his ball over the fence into the|@str@nearby garden, and I have agreed to retrieve it for him.|")
                    append("@str@I have found a magnet in a cupboard in the basement.|")
                    append("@dbl@I have worked out how to unlock the back door to the|@dre@garden")
                }
                DEFEATED -> {
                    append("@str@A small boy has kicked his ball over the fence into the|@str@nearby garden, and I have agreed to retrieve it for him.|")
                    append("@dbl@Now the @dre@shapeshifter@dbl@ is dead I should return the boy's @dre@ball")
                }
                COMPLETE -> {
                    append("@str@A small boy has kicked his ball over the fence into the|@str@nearby garden, and I have agreed to retrieve it for him.|")
                    append("@str@After puzzling through the strangely elaborate security|")
                    append("@str@system, and defeating a very strange monster, I returned|")
                    append("@str@the child's ball to him, and he thanked me for my help.||")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface("Witch's House")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
