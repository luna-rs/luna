
package game.content.biohazard

import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.varp.PersistentVarp

/**
 * Each courier keeps one vial between Rimmington and the Dancing Donkey Inn.
 *
 * @author lare96
 */
enum class BiohazardErrand(val sender: Int, val receiver: Int, val vial: Int, val bit: Int,
                          val start: Position, val end: Position, val lostVial: String) {
    HOPS(340, 341, Biohazard.BROLINE, 1, Position(2930, 3218), Position(3268, 3389),
        "I drank it. Sorry about that. Can I get you a drink?"),
    CHANCY(338, 339, Biohazard.HONEY, 2, Position(2929, 3222), Position(3270, 3391),
        "I sold it and put the money on a wager."),
    DA_VINCI(336, 337, Biohazard.ETHENEA, 3, Position(2927, 3218), Position(3274, 3390),
        "I used it in one of my paintings.");

    private val correct = 1 shl bit
    private val given = 1 shl (bit + 3)
    private val wrong = 1 shl (bit + 6)

    private fun flags(player: Player) = player.varpManager.getValue(PersistentVarp.BIOHAZARD_ERRANDS)

    private fun set(player: Player, value: Int) =
        player.varpManager.setValue(PersistentVarp.BIOHAZARD_ERRANDS, value)

    fun carrying(player: Player) = flags(player) and given != 0

    fun hasCorrectVial(player: Player) = carrying(player) && flags(player) and correct != 0

    internal fun send(player: Player, item: Int): Boolean {
        if (Biohazard.stage(player) != Biohazard.SPOKE_TO_CHEMIST || carrying(player) ||
            item !in Biohazard.vials || !player.inventory.remove(Item(item))) return false
        set(player, flags(player) or given or if (item == vial) correct else wrong)
        return true
    }

    internal fun collect(player: Player): Boolean {
        if (Biohazard.stage(player) != Biohazard.SPOKE_TO_CHEMIST || !carrying(player)) return false
        if (hasCorrectVial(player) && !Biohazard.owns(player, vial) && !Biohazard.give(player, vial)) return false
        set(player, flags(player) and (given or correct or wrong).inv())
        return true
    }
}
