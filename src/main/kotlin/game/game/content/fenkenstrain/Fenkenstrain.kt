package game.content.fenkenstrain

import api.predef.*
import api.predef.ext.addItem
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.natureSpirit.NatureSpirit
import game.content.priestInPeril.PriestInPeril
import game.content.quests.QuestGates
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The 377 client uses varp 399 to move the doctor and his creation and 400 for the individual deliveries.
 *
 * @author lare96
 */
object Fenkenstrain {
    const val JOURNAL = 12129
    const val SIGN_READ = 1 shl 23
    const val NOTICE = 1
    const val PARTS = 2
    const val STITCH = 3
    const val REPAIR = 4
    const val ALIVE = 5
    const val TOWER = 6
    const val STEAL = 7
    const val COMPLETE = 8

    const val DOCTOR = 1668
    const val PRISONER = 1669
    const val GARDENER = 1667
    const val MONSTER = 1671
    const val LORD = 1672
    const val EXPERIMENT = 1676
    const val RING = 4202
    const val SPADE = 952
    const val NEEDLE = 1733
    const val THREAD = 1734
    const val WIRE = 1794
    const val ROD = 4201
    const val MOULD = 4200
    const val STAR = 4183
    const val CAVERN_KEY = 4184
    const val TOWER_KEY = 4185
    const val SHED_KEY = 4186
    const val BRAIN = 4199
    const val HEAD = 4198
    const val EMPTY_HEAD = 4197
    const val BRUSH = 4190
    const val CANE = 4189

    // The native delivery counters, locks and gardener forms share client varp 400.
    const val NEEDLE_GIVEN = 1 shl 4
    const val MEMORIAL = 1 shl 8
    const val GARDENER_MET = 1 shl 9
    const val REPAIRED = 1 shl 10
    const val TOWER_OPEN = 1 shl 20
    const val CAVE_OPEN = 1 shl 21
    const val SHED_OPEN = 1 shl 22
    const val DIRECTIONS = Int.MIN_VALUE
    private const val THREAD_SHIFT = 5
    private val progress = QuestProgress(PersistentVarp.CREATURE_OF_FENKENSTRAIN, COMPLETE, 2)
    private val flags = PersistentVarp.FENKENSTRAIN_FLAGS
    val brainJar = Position(3492, 3474)
    val parts = listOf(4195, 4196, 4194, HEAD)
    private val names = listOf("arms", "legs", "torso", "head with a brain")

    fun ownsRing(p: Player) = PriestInPeril.owns(p, RING) || PriestInPeril.owns(p, 6465)

    fun wearsRing(p: Player) = RING in p.equipment || 6465 in p.equipment
    fun stage(p: Player) = progress.stage(p)
    fun flags(p: Player) = p.varpManager.getValue(flags)
    fun has(p: Player, bit: Int) = flags(p) and bit != 0
    fun mark(p: Player, bit: Int) {
        if (!has(p, bit)) p.varpManager.setAndSendValue(flags, flags(p) or bit)
    }
    fun needs(p: Player, item: Int) = stage(p) == PARTS && item in parts && !has(p, 1 shl parts.indexOf(item))
    fun threads(p: Player) = (flags(p) ushr THREAD_SHIFT) and 7
    fun clear(p: Player, bit: Int) = p.varpManager.setAndSendValue(flags, flags(p) and bit.inv())
    fun canStart(p: Player) = NatureSpirit.canStart(p) && p.crafting.staticLevel >= 20 && p.thieving.staticLevel >= 25

    fun advance(p: Player, expected: Int) {
        if (p.isAlive && stage(p) == expected && progress.advance(p, expected + 1)) refresh(p)
    }

    fun give(p: Player, id: Int, message: String) {
        if (p.inventory.addExactly(Item(id))) p.sendMessage(message)
        else p.sendMessage("You need a free inventory space.")
    }

    fun collect(p: Player, id: Int) {
        if (PriestInPeril.owns(p, id)) p.sendMessage("You already have one.")
        else give(p, id, "You take the ${Item(id).itemDef.name.lowercase()}.")
    }

    fun deliver(p: Player) {
        if (!p.isAlive) return
        when (stage(p)) {
            PARTS -> {
                parts.forEachIndexed { index, id ->
                    if (needs(p, id) && p.inventory.remove(Item(id))) {
                        mark(p, 1 shl index)
                        p.sendMessage("The doctor takes the ${names[index]}.")
                    }
                }
                if (flags(p) and 15 == 15) advance(p, PARTS)
            }
            STITCH -> {
                if (!has(p, NEEDLE_GIVEN) && p.inventory.remove(Item(NEEDLE))) {
                    mark(p, NEEDLE_GIVEN)
                    p.sendMessage("You hand over the needle.")
                }
                val amount = minOf(5 - threads(p), p.inventory.computeAmountForId(THREAD))
                if (amount > 0 && p.inventory.removeExactly(Item(THREAD, amount))) {
                    p.varpManager.setAndSendValue(flags, flags(p) + (amount shl THREAD_SHIFT))
                    p.sendMessage("You give him $amount thread.")
                }
                if (has(p, NEEDLE_GIVEN) && threads(p) == 5) advance(p, STITCH)
            }
        }
    }

    fun dropKey(npc: Npc, p: Player) {
        if (stage(p) != PARTS || has(p, CAVE_OPEN) || PriestInPeril.owns(p, CAVERN_KEY)) return
        if (npc.world.locator.findItems(npc.position, 24, true) { it.id == CAVERN_KEY && it.isVisibleTo(p) }.isEmpty()) {
            npc.world.addItem(DeathGroundItem(npc.context, CAVERN_KEY, 1, npc.position, ChunkUpdatableView.localView(p), npc))
        }
    }

    fun unlock(p: Player, door: Int): Boolean {
        val (bit, key) = when (door) {
            5170 -> CAVE_OPEN to CAVERN_KEY
            5172 -> TOWER_OPEN to TOWER_KEY
            5174 -> SHED_OPEN to SHED_KEY
            else -> return false
        }
        if (has(p, bit) || stage(p) == COMPLETE) return true
        val required = when (door) {
            5170 -> PARTS
            5172 -> TOWER
            else -> REPAIR
        }
        if (stage(p) >= required && p.inventory.remove(Item(key))) {
            mark(p, bit)
            p.sendMessage("You turn the key in the lock.")
            return true
        }
        p.sendMessage("The door is locked.")
        return false
    }

    fun steal(p: Player, id: Int) {
        val current = stage(p)
        if (!p.isAlive || current < STEAL || id != (if (current == COMPLETE) PRISONER else DOCTOR)) {
            p.sendMessage("The doctor slaps your hand away.")
            return
        }
        val alreadyOwned = ownsRing(p)
        if (alreadyOwned && (current == COMPLETE || QuestGates.enabled())) {
            p.sendMessage("You already have the Ring of Charos.")
            return
        }
        if (!alreadyOwned && !p.inventory.hasSpaceFor(Item(RING))) {
            p.sendMessage("You need a free space for the ring.")
            return
        }
        if (p.thieving.level < 25) return p.sendMessage("You need level 25 Thieving to steal the ring.")
        if (current == STEAL && !progress.complete(p, STEAL)) return
        if (alreadyOwned) {
            p.sendMessage("You check the doctor's pockets. The Ring of Charos is already yours.")
        } else {
            p.inventory.add(Item(RING))
            p.sendMessage("You slip the Ring of Charos off the doctor's finger.")
        }
        if (current == COMPLETE) return
        p.thieving.addExperience(1000.0)
        refresh(p)
        p.playJingle(Jingles.QUEST_COMPLETE_1)
        p.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed Creature of Fenkenstrain!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 240, RING))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("1,000 Thieving XP", 12151)
                plr.sendText("Ring of Charos", 12152)
                for (row in 12153..12155) plr.sendText("", row)
            }
        })
    }

    fun refresh(p: Player) {
        val colour = when (stage(p)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        p.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    private val history = listOf("I found an advert for a castle servant in Canifis.",
        "Dr Fenkenstrain hired me to assemble a body.", "I delivered all four parts.",
        "The doctor sewed the body together.", "Lightning brought the creature to life!",
        "The doctor gave me access to the tower.", "The creature remembers being Lord Rologarth.",
        "I stole the Ring of Charos and ended the experiments.")

    fun journal(p: Player) {
        val journal = QuestJournalInterface("Creature of Fenkenstrain")
        val stage = stage(p)
        history.take(stage).forEach { journal.addLine("@str@$it") }
        journal.newLine()
        journal.addLine(when (stage) {
            0 -> "@dbl@Read the notice in Canifis. I need to defeat a level 51 experiment."
            NOTICE -> "Apply for the job at the castle north-east of Canifis."
            PARTS -> "I still need to bring " + parts.indices.filter { needs(p, parts[it]) }.joinToString { names[it] } +
                ".\nSearch upstairs for books and ask the ghost about his head."
            STITCH -> "The doctor needs ${if (has(p, NEEDLE_GIVEN)) "" else "a needle and "}${5 - threads(p)} more thread."
            REPAIR -> "Repair the roof conductor. Ask the gardener for tools and sweep the west fireplace upstairs."
            ALIVE -> "Find out what happened from Dr Fenkenstrain."
            TOWER -> "Speak to the creature behind the tower door upstairs."
            STEAL -> "Steal the doctor's ring to break his hold over the werewolves."
            else -> "@dre@QUEST COMPLETE!"
        })
        if (stage == 0) {
            for ((met, requirement) in listOf(NatureSpirit.priestInPerilDone(p) to "Priest in Peril",
                NatureSpirit.restlessGhostDone(p) to "The Restless Ghost", (p.crafting.staticLevel >= 20) to "20 Crafting",
                (p.thieving.staticLevel >= 25) to "25 Thieving")) {
                journal.addLine((if (met) "@str@" else "@dre@") + requirement)
            }
        }
        p.overlays.open(journal)
    }
}
