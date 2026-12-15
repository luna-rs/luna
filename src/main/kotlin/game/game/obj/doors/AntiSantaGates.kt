package game.obj.doors

import game.content.christmasCrisis.ChristmasCrisis
import game.content.christmasCrisis.ChristmasCrisis.Stage
import game.content.christmasCrisis.ChristmasFactory
import game.player.Sound
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject

/**
 * The Anti-Santa doors use automatic passage with quest keys or public access.
 *
 * @author lare96
 */
internal object AntiSantaGates {
    const val CLOSED_GATE = 1539
    const val FACTORY_KEY = 7986
    const val PRESENT_ROOM_KEY = 7987

    private val factoryGate = Position(3736, 4442)
    private val presentRoomGate = Position(3757, 4455)
    private val passage = DoorType(CLOSED_GATE, 1540, null, Sound.GRATE_OPEN, Sound.GRATE_CLOSE, 3)

    fun open(player: Player, door: GameObject): Boolean {
        val required = keyFor(player, door) ?: return false
        cross(player, door, required)
        return true
    }

    fun unlock(player: Player, door: GameObject, key: Int) {
        val required = keyFor(player, door) ?: return
        if (player.dynamicMap == null) {
            cross(player, door, required)
            return
        }
        if (key != required) {
            player.sendMessage("That key doesn't fit this gate.")
            return
        }
        cross(player, door, required)
    }

    private fun keyFor(player: Player, door: GameObject): Int? {
        if (door.id != CLOSED_GATE) return null
        return when (ChristmasFactory.realTile(player, door.position)) {
            factoryGate -> FACTORY_KEY
            presentRoomGate -> PRESENT_ROOM_KEY
            else -> null
        }
    }

    private fun cross(player: Player, door: GameObject, key: Int, confirmed: Boolean = false) {
        if (player.actions.first(Crossing::class.java) == null) {
            player.submitAction(Crossing(player, door, key, confirmed))
        }
    }

    /**
     * Rechecks the key at the gate before taking the forced step through.
     *
     * @author lare96
     */
    private class Crossing(player: Player, private val door: GameObject, private val key: Int,
                           private val confirmed: Boolean) :
        DoorPassageAction(player, door, passage) {
        private val inside = door.position.translate(1, door.direction.toNormalDirection())
        private var usedKey = false

        override fun checkAccess(entering: Boolean): Boolean {
            if (mob.dynamicMap == null) {
                if (key != FACTORY_KEY || !entering || confirmed) return true
                val approach = mob.position
                mob.newDialogue()
                    .text("@red@Anti-santa@bla@ throws snowballs, snares his opponents and summons Evil helpers.",
                        "If you die here, you @red@will@bla@ lose items.",
                        "Are you sure you want to enter?")
                    .options("Yes, enter.", {
                        it.overlays.closeWindows()
                        if (it.isAlive && it.dynamicMap == null && it.position == approach) {
                            cross(it, door, key, confirmed = true)
                        }
                    }, "No, stay here.", { it.overlays.closeWindows() })
                    .open()
                return false
            }
            if (key == FACTORY_KEY && !entering &&
                (ChristmasFactory.blockExitBeforeSecret(mob) || ChristmasFactory.catchAtGate(mob))) return false
            if (key == FACTORY_KEY && (!entering || ChristmasCrisis.stage(mob) in
                    setOf(Stage.SIDED_WITH_SANTA, Stage.SIDED_WITH_ANTI_SANTA))) return true
            if (mob.inventory.contains(key) && !(key == FACTORY_KEY && entering &&
                    ChristmasFactory.blocksMainFactoryAfterCapture(mob))) {
                usedKey = true
                return true
            }
            mob.sendMessage("The gate is locked.")
            return false
        }

        override fun onPassage(entering: Boolean) {
            if (mob.dynamicMap == null) return
            if (key == FACTORY_KEY && entering) ChristmasFactory.expectMainFactoryArrival(mob, inside)
            if (usedKey) mob.sendMessage("You unlock the gate.")
        }
    }
}
