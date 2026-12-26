package game.content.gardenOfTranquillity

import api.predef.*
import api.predef.ext.*
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import game.content.gardenOfTranquillity.Garden as Q
import game.skill.farming.Farming
import io.luna.game.model.Position

/**
 * Each row links a map object and its gardening supplies to its personal client growth state.
 *
 * @author lare96
 */
enum class Bed(val bit: Int, val obj: Int, x: Int, y: Int, val seed: Int, val amount: Int,
               val label: String, val source: String, val mature: Int = 7) {
    RED(979, 9175, 3229, 3471, 6454, 1, "red rose", "the monastery"),
    WHITE(980, 9174, 3232, 3471, 6453, 1, "white rose", "the monastery"),
    PINK(981, 9176, 3226, 3471, 6455, 1, "pink rose", "the monastery"),
    DELPHINIUM(982, 9165, 3225, 3476, 6457, 3, "delphinium", "Elstan near Falador"),
    SNOWDROP(983, 9223, 3232, 3481, 6460, 3, "snowdrop", "Kragen near Ardougne"),
    PINK_ORCHID(984, 9197, 3229, 3486, 6458, 3, "pink orchid", "Lyra near Port Phasmatys"),
    TREE(985, 9209, 3229, 3474, 6464, 1, "White Tree", "Dantaera near Catherby", 8),
    YELLOW_ORCHID(986, 9198, 3231, 3486, 6459, 3, "yellow orchid", "Lyra near Port Phasmatys"),
    VINE(987, 9232, 3227, 3484, 6456, 3, "vine", "Bernald in Burthorpe");

    val tile = Position(x, y)
    val pot get() = this == PINK_ORCHID || this == YELLOW_ORCHID
    val prepared get() = if (pot) 1 else 3
    fun state(p: Player) = Q.value(p, bit)
    fun finished(p: Player) = state(p) >= mature

    fun hint(p: Player) = when {
        finished(p) -> "My " + label + " is fully grown."
        state(p) >= 4 -> "My " + label + " is growing."
        Q.owns(p, seed) -> "Plant the " + label + " in the palace garden."
        else -> "Get the " + label + " from " + source + "."
    }

    fun use(p: Player, item: Int) {
        if (Q.stage(p) !in 40 until Q.INVITE || item !in p.inventory) return
        val current = state(p)
        when {
            current >= 4 -> p.sendMessage(hint(p))
            !pot && current < prepared && item == Farming.RAKE -> {
                Q.set(p, bit, current + 1)
                p.animation(Farming.RAKE_ANIMATION)
                p.sendMessage(if (current == 2) "The patch is clear." else "You rake away some weeds.")
            }
            pot && current == 0 && item in listOf(6032, 6034) -> {
                if (Q.exchange(p, listOf(Item(item)), Item(1925))) Q.set(p, bit, 1)
            }
            current < prepared -> p.sendMessage(if (pot) "First fill the pot with compost." else "Rake this patch first.")
            item != seed -> p.sendMessage("This is the spot for the " + label + ".")
            (if (this == TREE) Gardening.TROWEL else Farming.SEED_DIBBER) !in p.inventory ->
                p.sendMessage(if (this == TREE) "You need a gardening trowel." else "You need a seed dibber.")
            Q.exchange(p, listOf(Item(seed, amount))) -> {
                Q.set(p, bit, 4)
                Q.grow(p, bit, 60)
                p.animation(Farming.SEED_DIBBING_ANIMATION)
                p.sendMessage("You plant the " + label + ". The soil here needs no watering.")
            }
            else -> p.sendMessage("You need " + amount + " to plant here.")
        }
    }

    companion object {
        val byBit = entries.associateBy { it.bit }
    }
}
