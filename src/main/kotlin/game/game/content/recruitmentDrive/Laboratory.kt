package game.content.recruitmentDrive

import io.luna.game.model.item.Item
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.`object`.GameObject

/**
 * Miss Cheevers' laboratory. The doorway and the casting tin are independent puzzles.
 *
 * @author lare96
 */
class Laboratory {
    companion object {
        val sources = mapOf(7327 to 5604, 7328 to 5588, 7329 to 5605, 7333 to 5578,
            7334 to 5577, 7335 to 5579, 7336 to 5580, 7337 to 5581, 7338 to 5583, 7339 to 5584,
            7340 to 5582, 7347 to 5600, 7348 to 5601, 7349 to 5602, 7350 to 5603)
        val recipes = mapOf(
            (5600 to 5579) to 5592, (5592 to 5582) to 5593,
            (5594 to 5583) to 5595, (5594 to 5584) to 5596,
            (5595 to 5584) to 5597, (5596 to 5583) to 5597,
            (5598 to 5601) to 5585, (5598 to 5602) to 5585, (5598 to 5605) to 5585)
        val applications = mapOf(7332 to listOf(5586, 5597), 7342 to listOf(5587, 5577, 5582, 5578, 5580),
            7346 to listOf(5593), 7326 to listOf(5585))
        const val NOTES = "Heat the spade. Water and cupric sulphate expand metal. Wet gypsum holds an impression. Heat copper and tin in it, then pry out the casting."
    }

    private val supplies = mutableSetOf<Int>()
    var door = 0
        private set
    var copper = false
        private set
    var water = false
        private set

    fun search(s: TrialSession, obj: GameObject) {
        val p = s.player
        val real = p.dynamicMap.getRealPosition(obj.position)
        val id = obj.id
        when (id) {
            7342 -> {
                when {
                    door == 0 -> p.sendMessage("The slab has a narrow slot where a handle should fit.")
                    door == 3 -> p.move(s.tile(io.luna.game.model.Position(2478, 4940)))
                    water && copper -> {
                        changeDoor(s, 3)
                        p.sendMessage("The metal has expanded. You pull the slab aside.")
                    }
                    else -> {
                        changeDoor(s, 0)
                        p.inventory.add(Item(5587))
                        p.sendMessage("The spade slides straight back out.")
                    }
                }
                return
            }
            7326 -> return
            7347, 7348, 7349 -> if (real != when (id) {
                7347 -> io.luna.game.model.Position(2476, 4943)
                7348 -> io.luna.game.model.Position(2476, 4937)
                else -> io.luna.game.model.Position(2475, 4943)
            }) return p.sendMessage("This crate is empty.")
        }
        val supply = sources[id] ?: return p.sendMessage("You find nothing useful.")
        if ((supply != 5582 && supply in supplies) || (supply == 5582 && p.inventory.computeAmountForId(5582) >= 3))
            return p.sendMessage("You've already collected that supply.")
        if (p.inventory.add(Item(supply))) {
            supplies.add(supply)
            p.sendMessage("You find ${Item(supply).itemDef.name.lowercase()}.")
        }
    }

    private fun changeDoor(s: TrialSession, state: Int) {
        door = state
        s.player.varpManager.setAndSendValue(PersistentVarp.RECRUITMENT_LAB, state shl 28)
    }

    fun mix(s: TrialSession, a: Int, b: Int) {
        val result = recipes[a to b] ?: recipes[b to a] ?: return
        val inventory = s.player.inventory
        if (!inventory.contains(a) || !inventory.contains(b)) return
        if (result != 5585) inventory.remove(Item(b))
        inventory.remove(Item(a))
        check(inventory.add(Item(result)))
        s.player.sendMessage(when (result) {
            5592 -> "The tin now holds a layer of dry gypsum."
            5593 -> "The gypsum sets into a soft paste."
            5597 -> "Both metal powders fill the impression. It needs heat."
            5585 -> "You prise a bronze key out of the mould."
            else -> "The powder settles in the key impression."
        })
    }

    fun apply(s: TrialSession, item: Int, obj: GameObject) {
        val p = s.player
        if (!p.inventory.contains(item) || !p.dynamicMap.contains(obj.position) ||
            !p.position.isWithinDistance(obj.position, 4)) return
        when (obj.id) {
            7332 -> when (item) {
                5586 -> {
                    p.inventory.remove(Item(item))
                    p.inventory.add(Item(5587))
                    p.sendMessage("The wooden handle burns away.")
                }
                5597 -> {
                    p.inventory.remove(Item(item))
                    p.inventory.add(Item(5598))
                    p.sendMessage("The molten alloy sets into the mould.")
                }
            }
            7342 -> when {
                item == 5587 && door == 0 -> {
                    p.inventory.remove(Item(item))
                    changeDoor(s, 1)
                    p.sendMessage("The blade fits loosely in the slot.")
                }
                door == 1 && item in listOf(5577, 5582) -> {
                    if (item == 5577) copper = true else water = true
                    p.inventory.remove(Item(item))
                    p.sendMessage(if (water && copper) "The blade swells and grips the stone." else "You coat the blade.")
                }
                else -> p.sendMessage("That won't shift the slab.")
            }
            7346 -> if (item == 5593) {
                p.inventory.remove(Item(item))
                p.inventory.add(Item(5594))
                p.sendMessage("You press the chained key into the plaster.")
            }
            7326 -> if (item == 5585 && door == 3 &&
                p.position.isWithinDistance(s.tile(io.luna.game.model.Position(2478, 4940)), 1)) s.pass()
        }
    }
}
