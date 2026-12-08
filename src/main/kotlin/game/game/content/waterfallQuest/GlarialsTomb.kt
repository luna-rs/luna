package game.content.waterfallQuest

import game.obj.entrances.Entrances
import game.skill.firemaking.Log
import io.luna.game.model.EntityState
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Player

/**
 * The public passage under Glarial's memorial and its existing peaceful-entry restriction.
 *
 * @author lare96
 */
object GlarialsTomb {
    const val ENTER = "Enter the tomb"

    private val bannedSlots = setOf(Equipment.HEAD, Equipment.CAPE, Equipment.WEAPON, Equipment.CHEST, Equipment.SHIELD,
        Equipment.LEGS, Equipment.HANDS, Equipment.AMMUNITION)
    private val bannedItems = (554..566).toSet() + setOf(6, 8, 10, 12, 52, 53, 946, 1777) + (48..72 step 2) +
        Log.entries.map { it.id }

    fun banned(id: Int): Boolean {
        if (id in bannedItems || EquipmentDefinition.ALL[id].map { it.index in bannedSlots }.orElse(false)) return true
        val name = ItemDefinition.ALL[id].map { it.name }.orElse("")
        return name == "Clue scroll" || (name == "Casket" && id != 405)
    }

    private fun peaceful(player: Player) =
        player.inventory.none { it != null && banned(it.id) } && player.equipment.none { it != null && banned(it.id) }

    fun read(player: Player) {
        player.newDialogue()
            .text("Here lies Glarial, wife of Baxtorian,", "true friend of nature in life and death.",
                "May she now rest knowing", "only visitors with peaceful intent can enter.")
            .options(ENTER, { enter(it, usedPebble = false) }, "Leave the memorial", {})
            .open()
    }

    fun enter(player: Player, usedPebble: Boolean) {
        if (!canEnter(player) || player.isLocked) return
        if (usedPebble) {
            if (!player.inventory.contains(WaterfallQuest.PEBBLE)) return
            player.sendMessage("You place the pebble in the gravestone's small indent. It fits perfectly.")
        }
        if (!peaceful(player)) {
            player.sendMessage("The tomb only opens to visitors with peaceful intent.")
            return
        }
        Entrances.sequence(player, null, { player.sendMessage("You hear a loud creak.") }, null,
            { player.sendMessage("The stone slab slides back, revealing a ladder down.") }, null, {
                if (canEnter(player) && peaceful(player) &&
                    (!usedPebble || player.inventory.contains(WaterfallQuest.PEBBLE))) {
                    player.move(WaterfallQuest.tombEntry)
                    WaterfallQuest.enteredTomb(player, usedPebble)
                    player.sendMessage("You climb down to an underground passage.")
                }
            })
    }

    private fun canEnter(player: Player): Boolean = player.state == EntityState.ACTIVE && player.isAlive &&
        player.z == 0 && player.position.isWithinDistance(WaterfallQuest.tombstone, 2)
}
