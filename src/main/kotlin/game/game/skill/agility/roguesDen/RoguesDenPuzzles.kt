package game.skill.agility.roguesDen

import api.predef.ext.schedule
import api.predef.rand
import game.skill.agility.roguesDen.RoguesDen.RIGHT_TILE
import game.skill.agility.roguesDen.RoguesDen.denRun
import game.skill.agility.roguesDen.RoguesDenMap.Trap
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.out.WidgetAnimationMessageWriter
import io.luna.net.msg.out.WidgetItemsMessageWriter

/**
 * The maze's two puzzle doors: nine dials to turn until all point up, and a mosaic missing one tile.
 *
 * @author TheLining
 */
object RoguesDenPuzzles {

    const val ROTATION_DOOR = 7232
    const val MOSAIC_DOOR = 7234

    /**
     * The rotation puzzle's interface, the item container whose slots carry its two options, and its nine dial models
     * (left to right, top to bottom).
     */
    const val ROTATION = 2302
    const val ROTATION_SLOTS = 3219
    private val DIALS = 3221..3229
    private const val DIAL_NORTH = 2221

    /**
     * The dial item that fills the container's slots, so the slots show their options.
     */
    const val DIAL_ITEM = 5572

    /**
     * The quarter turns that end on each direction (up, right, down, left), clockwise and anticlockwise. Each one
     * holds its last frame, so it leaves the dial pointing that way.
     */
    private val CLOCKWISE_INTO = intArrayOf(2228, 2222, 2224, 2226)
    private val ANTICLOCKWISE_INTO = intArrayOf(2223, 2225, 2227, 2229)

    /**
     * The mosaic puzzle's interface and its four tile buttons, for tiles 5568–5571.
     */
    const val MOSAIC = 13749
    val MOSAIC_BUTTONS = mapOf(13754 to 5568, 13755 to 5569, 13756 to 5570, 13757 to 5571)

    /**
     * Binds the window to the door the player interacted with.
     *
     * @author lare96
     */
    private class PuzzleInterface(id: Int, val door: GameObject) : StandardInterface(id)

    /**
     * Returns the door for a puzzle input while its window is open and the player is still beside it.
     */
    private fun activeDoor(plr: Player, interfaceId: Int): GameObject? {
        val window = plr.overlays.getOverlay(PuzzleInterface::class.java) ?: return null
        return window.door.takeIf { window.id == interfaceId && canUse(plr, it) }
    }

    private fun canUse(plr: Player, door: GameObject): Boolean =
        plr.denRun?.leaving == false && !plr.isLocked && plr.position == door.position &&
            door.state == EntityState.ACTIVE

    /**
     * Opens the native puzzle for the clicked door. The mosaic reads the visible tile models from the inventory.
     */
    fun open(plr: Player, door: GameObject) {
        if (!canUse(plr, door)) return
        when (door.id) {
            ROTATION_DOOR -> openRotation(plr, door)
            MOSAIC_DOOR -> plr.overlays.open(PuzzleInterface(MOSAIC, door))
        }
    }

    private fun openRotation(plr: Player, door: GameObject) {
        val run = plr.denRun ?: return
        val window = PuzzleInterface(ROTATION, door)
        val saved = run.dials
        plr.overlays.open(window)
        DIALS.forEachIndexed { index, widget ->
            val direction = saved?.get(index) ?: 0
            plr.queue(WidgetAnimationMessageWriter(widget, if (direction == 0) DIAL_NORTH else CLOCKWISE_INTO[direction]))
        }
        if (saved != null) {
            showRotationSlots(plr)
            return
        }

        // Each of the three turns is shown before the player can reverse it.
        plr.queue(WidgetItemsMessageWriter(ROTATION_SLOTS, emptyList()))
        val dials = IntArray(DIALS.count())
        val moves = dials.indices.shuffled().take(3).iterator()
        plr.world.schedule(1) { task ->
            if (plr.denRun !== run || plr.overlays.getOverlay(PuzzleInterface::class.java) !== window ||
                !canUse(plr, door)) {
                task.cancel()
            } else if (moves.hasNext()) {
                animateTurn(plr, dials, moves.next(), rand().nextBoolean())
            } else {
                run.dials = dials
                showRotationSlots(plr)
                task.cancel()
            }
        }
    }

    private fun showRotationSlots(plr: Player) =
        plr.queue(WidgetItemsMessageWriter(ROTATION_SLOTS, List(DIALS.count()) { Item(DIAL_ITEM) }))

    /**
     * Turns dial [index] and its adjacent dials in opposite directions. Returns the door once all nine point up.
     */
    fun rotate(plr: Player, index: Int, itemId: Int, clockwise: Boolean): GameObject? {
        if (itemId != DIAL_ITEM || index !in 0 until DIALS.count()) return null
        val door = activeDoor(plr, ROTATION) ?: return null
        val dials = plr.denRun?.dials ?: return null
        animateTurn(plr, dials, index, clockwise)
        return door.takeIf { dials.all { it == 0 } }
    }

    /**
     * Inserts a carried mosaic tile. The matching tile opens the door and any other mosaic tile triggers the trap.
     */
    fun selectTile(plr: Player, button: Int): GameObject? {
        val tile = MOSAIC_BUTTONS[button] ?: return null
        val door = activeDoor(plr, MOSAIC) ?: return null
        if (plr.inventory.computeAmountForId(tile) == 0) return null
        if (tile != RIGHT_TILE) {
            plr.overlays.closeWindows()
            RoguesDen.fail(plr, "You triggered a floor trap!", Trap.FLOOR_SPIKES.playerSeq)
            return null
        }
        if (!plr.inventory.remove(Item(tile))) return null
        plr.sendMessage("A perfect match!")
        return door
    }

    private fun animateTurn(plr: Player, dials: IntArray, index: Int, clockwise: Boolean) {
        fun turn(dial: Int, forward: Boolean) {
            val direction = (dials[dial] + if (forward) 1 else 3) % 4
            dials[dial] = direction
            val sequence = (if (forward) CLOCKWISE_INTO else ANTICLOCKWISE_INTO)[direction]
            plr.queue(WidgetAnimationMessageWriter(DIALS.first + dial, sequence))
        }

        turn(index, clockwise)
        val row = index / 3
        val col = index % 3
        for ((r, c) in listOf(row - 1 to col, row + 1 to col, row to col - 1, row to col + 1)) {
            if (r in 0..2 && c in 0..2) turn(r * 3 + c, !clockwise)
        }
    }
}
