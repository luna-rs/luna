package game.content.fremennikTrials

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import game.content.fremennikTrials.FremennikTrials.Trial
import game.obj.doors.QuestDoors
import game.obj.entrances.Entrances
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.`object`.GameObject

/**
 * Peer supplies the door riddle, measuring puzzle and the props needed to recover his key.
 *
 * @author lare96
 */
object PeerPuzzle {
    const val PEER = 1288
    const val FRONT_DOOR = 4165
    const val BACK_DOOR = 4166
    const val LOCK = 10051
    const val SUBMIT = 10109
    const val FIRST_ARROW = 10099
    const val LAST_ARROW = 10106
    const val FIRST_LETTER = 10095
    const val READ = "Read the riddle"
    const val SOLVE = "Solve the riddle"
    const val OFFER = "Ask about the Seer's trial"
    const val ACCEPT = "Yes, I'll attempt the puzzle."
    const val BANK = "Ask Peer to bank my belongings"
    const val DEPOSIT = "Yes, bank my belongings."

    const val TAP = 4176
    const val DRAIN = 4175
    const val CHEST = 4170
    const val RANGE = 4172
    const val FROZEN_TABLE = 4169
    const val MURAL = 4179
    const val LOCKED_CHEST = 4167
    const val OPEN_CHEST = 4168
    const val CLOSED_CUPBOARD = 4177
    const val OPEN_CUPBOARD = 4178
    const val EMPTY_BUCKET = 3727
    const val EMPTY_JUG = 3732
    const val VASE = 3734
    const val VASE_WATER = 3735
    const val LID = 3737
    const val SEALED_WATER = 3740
    const val FROZEN_KEY = 3741
    const val RED_HERRING = 3742
    const val RED_DISK = 3743
    const val WOODEN_DISK = 3744
    const val KEY = 3745
    const val RED_GOOP = 3746
    private const val RIDDLE_MASK = 7 shl 3
    private const val FIRST_DISK_PLACED = 1 shl 6
    private const val SECOND_DISK_PLACED = 1 shl 7
    private const val CHEST_OPENED = 1 shl 8
    private const val BOTH_DISKS = FIRST_DISK_PLACED or SECOND_DISK_PLACED
    private var Player.puzzleEntered by Attr.boolean().persist("fremennik_peer_entered")
    private val props = 3718..3746
    val inside = Position(2633, 3664)
    val front = Position(2631, 3667)
    val back = Position(2636, 3667)

    /**
     * The four-letter answers and the clues printed on the plaque.
     *
     * @author lare96
     */
    enum class Riddle(val clue: List<String>) {
        MIND(listOf("My first is in mage, but not in wizard.", "My second is in goblin and in lizard.",
            "My third is in night, but not in the day.", "My last is in fields, but not in the hay.",
            "My whole is the most powerful tool you will possess.")),
        TREE(listOf("My first is in tar, but not in a swamp.", "My second is in fire, but not in a camp.",
            "My third is in eagle, but never in air.", "My last is in hate and also in care.",
            "My whole wears more rings the older I get.")),
        LIFE(listOf("My first is in the well, but not at sea.", "My second is in 'I', but not in 'me'.",
            "My third is in flies, with no insects found.", "My last is in earth, but not in the ground.",
            "My whole, if stolen from you, causes your death.")),
        FIRE(listOf("My first is in fish, but not in the sea.", "My second is in birds, but not in a tree.",
            "My third is in doors, but not in a hall.", "My last is in everything, but nothing at all.",
            "My whole cannot die as long as it has food.")),
        TIME(listOf("My first is in water and also in tea.", "My second is in fish, but not in the sea.",
            "My third is in mountains, but not underground.", "My last is in strike, but not in pound.",
            "All who live fear my passing.")),
        WIND(listOf("My first is in wizard, but not in a mage.", "My second is in jail, but not in a cage.",
            "My third is in anger, but not in a rage.", "My last is in a drawing, but not on a page.",
            "My whole helps make bread, lets birds fly and boats sail."));
    }

    fun stage(player: Player): Int = FremennikTrials.trialStage(player, Trial.PEER)

    fun offerBank(player: Player) {
        player.newDialogue().npc(PEER, "I can send your belongings to your bank.",
            "You will need to visit it to collect them again.")
            .options(DEPOSIT, ::deposit, "No, thank you.", { it.overlays.closeWindows() }).open()
    }

    private fun deposit(player: Player) {
        player.overlays.closeWindows()
        for (slot in 0 until player.inventory.capacity()) {
            player.inventory[slot]?.let { player.bank.deposit(slot, it.amount) }
        }
        for (slot in 0 until player.equipment.capacity()) {
            val equipped = player.equipment[slot] ?: continue
            if (player.bank.hasSpaceFor(equipped) && player.bank.add(equipped)) player.equipment[slot] = null
        }
        if (player.inventory.size() != 0 || player.equipment.size() != 0) {
            player.sendMessage("Peer could not fit all your belongings in your bank.")
        } else {
            player.sendMessage("Peer sent your belongings to your bank.")
        }
    }

    fun offer(player: Player) {
        val dialogue = player.newDialogue()
        when (stage(player)) {
            0 -> dialogue.npc(PEER, "Enter my house through one door and leave through the other.",
                "Take nothing inside. Everything you need is already there.")
                .options(ACCEPT, {
                    if (FremennikTrials.advanceTrial(it, Trial.PEER, 0, 1)) {
                        FremennikTrials.updateBits(it, RIDDLE_MASK, Riddle.entries.indices.random() shl 3)
                        it.newDialogue().npc(PEER, "Read the riddle at the west door if you need a clue.").open()
                    }
                }, "No, thank you.", { it.overlays.closeWindows() })
            1, 2 -> dialogue.npc(PEER, "The west door is where the puzzle starts.",
                "You must enter with an empty pack and nothing equipped.")
            else -> dialogue.npc(PEER, "You solved my puzzle. You have my vote, outerlander.")
        }
        dialogue.open()
    }

    private fun riddle(player: Player): Riddle =
        Riddle.entries.getOrElse((FremennikTrials.bits(player) and RIDDLE_MASK) ushr 3) { Riddle.MIND }

    fun cross(player: Player, door: GameObject) {
        val inside = inHouse(player)
        val puzzle = FremennikTrials.active(player)
        val empty = player.inventory.size() == 0 && player.equipment.size() == 0
        if (puzzle && !inside && door.id == FRONT_DOOR && stage(player) == 1 && empty) {
            readLock(player, door)
            return
        }
        QuestDoors.cross(player, door) afterPassage@ {
            if (!puzzle || stage(player) != 2) return@afterPassage
            if (inside && player.puzzleEntered) leave(player, door.id == BACK_DOOR && player.inventory.contains(KEY))
            if (!inside && door.id == FRONT_DOOR && empty) player.puzzleEntered = true
        }
    }

    private fun readLock(player: Player, door: GameObject) {
        player.newDialogue().text("A plaque above the combination lock is inscribed with a riddle.")
            .options(READ, {
                val clue = riddle(it).clue
                it.newDialogue().text(*clue.take(3).toTypedArray())
                    .text(*clue.drop(3).toTypedArray(), "What am I?")
                    .then(::openLock).open()
            }, SOLVE, ::openLock, "Enter without attempting the puzzle.", { QuestDoors.cross(it, door) },
                "Forget it.", { it.overlays.closeWindows() }).open()
    }

    private fun openLock(player: Player) {
        if (stage(player) == 1 && player.position.isWithinDistance(front, 2) &&
            player.inventory.size() == 0 && player.equipment.size() == 0) player.overlays.open(Combination())
    }

    fun turn(player: Player, button: Int) {
        val lock = player.overlays.getOverlay(Combination::class.java) ?: return
        val offset = button - FIRST_ARROW
        val dial = offset / 2
        val step = if (offset % 2 == 0) -1 else 1
        lock.letter[dial] = Math.floorMod(lock.letter[dial] + step, 26)
        player.sendText(('A' + lock.letter[dial]).toString(), FIRST_LETTER + dial)
    }

    fun submit(player: Player) {
        val lock = player.overlays.getOverlay(Combination::class.java) ?: return
        val answer = lock.letter.map { 'A' + it }.joinToString("")
        player.overlays.closeWindows()
        if (!player.position.isWithinDistance(front, 2)) return
        if (answer == riddle(player).name && FremennikTrials.advanceTrial(player, Trial.PEER, 1, 2)) {
            player.sendMessage("You have solved the riddle!")
        } else {
            player.sendMessage("The word does not open the lock.")
        }
    }

    /**
     * Four independent alphabet dials. Each opening starts them at A.
     *
     * @author lare96
     */
    private class Combination : StandardInterface(LOCK) {
        val letter = IntArray(4)

        override fun onOpen(plr: Player) {
            for (dial in letter.indices) plr.sendText("A", FIRST_LETTER + dial)
        }
    }

    fun inHouse(player: Player): Boolean = player.x in 2628..2639 && player.y in 3660..3666

    private fun solving(player: Player): Boolean =
        FremennikTrials.active(player) && stage(player) == 2 && player.puzzleEntered && inHouse(player)

    fun find(player: Player, id: Int, equivalents: IntRange = id..id) {
        if (!solving(player)) return
        val spent = when (id) {
            RED_DISK -> flag(player, FIRST_DISK_PLACED)
            WOODEN_DISK, RED_HERRING -> flag(player, SECOND_DISK_PLACED)
            else -> false
        }
        if (spent || equivalents.any { player.inventory.contains(it) }) {
            player.sendMessage("You find nothing else.")
        } else if (player.inventory.add(id)) {
            player.sendMessage("You find ${Item(id).itemDef.name.lowercase()}.")
        } else {
            player.sendMessage("You need a free inventory slot.")
        }
    }

    fun inspectChest(player: Player) {
        if (!solving(player)) return
        if (flag(player, CHEST_OPENED)) find(player, VASE, VASE..SEALED_WATER)
        else player.newDialogue().text("A balance is attached to the lock.", "The number four is painted above it.").open()
    }

    fun inspectMural(player: Player) {
        if (!solving(player)) return
        if (flag(player, BOTH_DISKS)) find(player, LID, LID..SEALED_WATER)
        else player.sendMessage("The mural has two recesses shaped like disks.")
    }

    fun useOnObject(player: Player, id: Int, slot: Int, target: Int) {
        if (!solving(player) || player.inventory[slot]?.id != id) return
        if (target == MURAL && id == RED_DISK && !flag(player, BOTH_DISKS)) {
            player.inventory.remove(RED_DISK)
            val bit = if (flag(player, FIRST_DISK_PLACED)) SECOND_DISK_PLACED else FIRST_DISK_PLACED
            FremennikTrials.updateBits(player, bit, bit)
            player.sendMessage("The red disk fits perfectly.")
            if (flag(player, BOTH_DISKS)) find(player, LID)
            return
        }
        if (target == CHEST) {
            when (id) {
                3723 -> {
                    FremennikTrials.updateBits(player, CHEST_OPENED, CHEST_OPENED)
                    player.sendMessage("The bucket balances the scales exactly.")
                    find(player, VASE, VASE..SEALED_WATER)
                }
                3722 -> player.sendMessage("The bucket is too heavy.")
                in 3724..3727, in 3729..3732 -> player.sendMessage("It is too light to balance the scales.")
            }
            return
        }
        if (target == RANGE && id == RED_HERRING) {
            if (!player.inventory.hasSpaceFor(Item(RED_GOOP))) return
            player.inventory.set(slot, Item(347))
            player.inventory.add(RED_GOOP)
            player.sendMessage("As the herring cooks, some sticky red colouring comes off.")
            return
        }
        val result = when (target) {
            TAP -> when (id) { in 3723..3727 -> 3722; in 3730..3732 -> 3729; VASE -> VASE_WATER; else -> return }
            DRAIN -> when (id) { in 3722..3726 -> EMPTY_BUCKET; in 3729..3731 -> EMPTY_JUG; VASE_WATER -> VASE; else -> return }
            FROZEN_TABLE -> when (id) {
                in 3722..3726 -> 3728
                in 3729..3731 -> 3733
                VASE_WATER -> 3736
                SEALED_WATER -> FROZEN_KEY
                else -> return
            }
            RANGE -> when (id) { 3728 -> EMPTY_BUCKET; 3733 -> EMPTY_JUG; 3736 -> VASE; FROZEN_KEY -> KEY; else -> return }
            else -> return
        }
        player.inventory.set(slot, Item(result))
        player.sendMessage(when (target) {
            TAP -> "You fill the container from the tap."
            DRAIN -> "You empty the container down the drain."
            FROZEN_TABLE -> if (result == FROZEN_KEY) "The ice shatters the sealed vase, revealing a frozen key."
                else "The icy table freezes the water."
            else -> "The heat of the range melts the ice."
        })
    }

    fun combine(player: Player, used: Int, usedSlot: Int, target: Int, targetSlot: Int) {
        if (!solving(player) || usedSlot == targetSlot || player.inventory[usedSlot]?.id != used ||
            player.inventory[targetSlot]?.id != target) return
        if ((used in 3722..3727 && target in 3729..3732) || (target in 3722..3727 && used in 3729..3732)) {
            val fromCapacity = if (used <= 3727) 5 else 3
            val toCapacity = if (target <= 3727) 5 else 3
            val fromEmpty = if (fromCapacity == 5) EMPTY_BUCKET else EMPTY_JUG
            val toEmpty = if (toCapacity == 5) EMPTY_BUCKET else EMPTY_JUG
            val pour = minOf(fromEmpty - used, toCapacity - (toEmpty - target))
            if (pour > 0) {
                player.inventory.set(usedSlot, Item(used + pour))
                player.inventory.set(targetSlot, Item(target - pour))
                player.sendMessage("You pour water from one container into the other.")
            }
            return
        }
        val ids = setOf(used, target)
        val product = when (ids) {
            setOf(VASE, LID) -> 3738
            setOf(VASE_WATER, LID) -> SEALED_WATER
            setOf(RED_GOOP, WOODEN_DISK) -> RED_DISK
            else -> return
        }
        player.inventory.set(usedSlot, null)
        player.inventory.set(targetSlot, Item(product))
    }

    fun changeContainer(player: Player, obj: GameObject, replacement: Int) {
        if (solving(player)) Entrances.replace(obj, replacement, 300)
    }

    private fun leave(player: Player, withKey: Boolean) {
        if (stage(player) != 2) return
        if (withKey && !player.inventory.contains(KEY)) return
        for (id in props) {
            while (player.inventory.remove(id)) {
                // A dropped or duplicated prop cannot be carried into a repeat attempt.
            }
        }
        FremennikTrials.updateBits(player, BOTH_DISKS or CHEST_OPENED, 0)
        player.puzzleEntered = false
        if (withKey && FremennikTrials.advanceTrial(player, Trial.PEER, 2, Trial.PEER.passed)) {
            player.newDialogue().npc(PEER, "You've solved my puzzle!", "You have my vote at the council.").open()
        }
    }

    private fun flag(player: Player, bit: Int): Boolean = FremennikTrials.bits(player) and bit == bit

    internal fun needsFirstDisk(player: Player): Boolean = !flag(player, FIRST_DISK_PLACED)

    internal fun needsSecondDisk(player: Player): Boolean = !flag(player, SECOND_DISK_PLACED)
}
