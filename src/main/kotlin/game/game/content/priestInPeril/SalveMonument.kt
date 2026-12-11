package game.content.priestInPeril

import game.content.priestInPeril.PriestInPeril as Quest
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetItemModelMessageWriter
import kotlin.random.Random

/**
 * Each player has a saved arrangement of the seven mausoleum offerings.
 *
 * @author lare96
 */
object SalveMonument {
    val ids = 3493..3499
    private const val INITIALIZED = 1 shl 21
    private const val SEED_SHIFT = 22
    private val gold = listOf(2951, 2950, Quest.IRON_KEY, 2948, 2946, 2949, 2947)
    val offerings = listOf(1733, 314, Quest.GOLD_KEY, 1931, 590, 2347, 36)
    private val inscriptions = listOf(
        "Saradomin is the\nneedle that binds\nour lives\ntogether.",
        "Saradomin is the\ndelicate touch\nthat brushes us\nwith love.",
        "Saradomin is the\nkey that unlocks\nthe mysteries\nof life.",
        "Saradomin is the\nvessel that\nkeeps us safe\nfrom harm.",
        "Saradomin is the\nspark that lights\nthe fire in\nour hearts.",
        "Saradomin is the\nhammer that\ncrushes evil\neverywhere.",
        "Saradomin is the\nlight that shines\nthroughout\nour lives."
    )

    private fun flags(player: Player): Int {
        val saved = player.varpManager.getValue(PersistentVarp.PRIEST_IN_PERIL_MONUMENTS)
        if (saved and INITIALIZED != 0) return saved
        val initialized = saved or INITIALIZED or (Random.nextInt(100) shl SEED_SHIFT)
        player.varpManager.setValue(PersistentVarp.PRIEST_IN_PERIL_MONUMENTS, initialized)
        return initialized
    }

    private fun offering(flags: Int, id: Int): Int =
        ((flags ushr SEED_SHIFT and 127) + (id - ids.first + 1) * 17) % gold.size

    fun study(player: Player, id: Int) {
        if (Quest.stage(player) >= Quest.MEET_DREZEL) {
            player.sendMessage("A monument dedicated to the fallen.")
            return
        }
        val flags = flags(player)
        val slot = offering(flags, id)
        val item = if (flags and (1 shl (id - ids.first)) != 0) offerings[slot] else gold[slot]
        player.overlays.open(MonumentInterface(item, inscriptions[slot]))
    }

    fun take(player: Player) {
        if (Quest.stage(player) >= Quest.MEET_DREZEL) {
            player.sendMessage("It would be wrong to dishonour this monument.")
        } else {
            player.sendMessage("A holy power prevents you stealing from the monument!")
            player.damage(Random.nextInt(1, 6))
        }
    }

    fun exchange(player: Player, id: Int, slot: Int, used: Int) {
        val stage = Quest.stage(player)
        val offered = player.inventory[slot] ?: return
        if (stage >= Quest.MEET_DREZEL || offered.id != used) return
        val flags = flags(player)
        val index = offering(flags, id)
        val reward = gold[index]
        val bit = 1 shl (id - ids.first)
        if (offerings[index] != used) {
            player.sendMessage("That doesn't match the offering on this monument.")
            return
        }
        if (reward == Quest.IRON_KEY) {
            if (stage != Quest.FIND_KEY || Quest.owns(player, reward)) return
        } else if (flags and bit != 0) {
            player.sendMessage("You have already swapped the offering on this monument.")
            return
        }
        if (offered.amount == 1) player.inventory[slot] = Item(reward)
        else if (!player.inventory.updateAll(listOf(Item(reward)), listOf(Item(used)))) {
            player.sendMessage("You need a free space to take the offering.")
            return
        }
        player.varpManager.setValue(PersistentVarp.PRIEST_IN_PERIL_MONUMENTS, flags or bit)
        player.sendMessage("You swap your offering for the one on the monument.")
    }

    /**
     * The original grave monument widget and the item it shows to this player.
     *
     * @author lare96
     */
    class MonumentInterface(val item: Int, private val inscription: String) : StandardInterface(8016) {
        override fun onOpen(plr: Player) {
            plr.queue(WidgetItemModelMessageWriter(8111, 250, item))
            plr.sendText(inscription, 8112)
        }
    }
}
