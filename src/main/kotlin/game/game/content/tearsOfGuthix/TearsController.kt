package game.content.tearsOfGuthix

import game.content.tearsOfGuthix.TearStreams.Wall
import game.skill.magic.teleportSpells.TeleportAction
import io.luna.game.event.impl.ControllableEvent
import io.luna.game.event.impl.EquipItemEvent
import io.luna.game.event.impl.WidgetItemClickEvent
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.controller.PlayerController

/**
 * One player's time in Juna's cave: the ticks they have left, the tears in their bowl and the wall they hold it to.
 * The bowl takes both hands, so nothing else can be wielded and it can't be put down.
 *
 * @param total The ticks Juna allowed.
 * @author TheLining
 */
class TearsController(private val plr: Player, val total: Int) : PlayerController(plr) {

    /**
     * The ticks left before Juna calls the player out.
     */
    var left = total

    /**
     * The tears in the bowl.
     */
    var tears = 0

    /**
     * The wall the bowl is held to, if any.
     */
    var wall: Wall? = null

    /**
     * The tick the bowl was put to [wall]. Tears only count from the tick after.
     */
    var heldSince = 0L

    /**
     * Whether the player is on their way out past Juna.
     */
    var leaving = false

    /**
     * Whether the bowl, the overlay and the player's stance have been taken back.
     */
    var ended = false

    /**
     * The time bar and tear count last sent to the client.
     */
    var shownTime = -1
    var shownTears = -1

    override fun process() = TearsOfGuthix.process(plr, this)

    override fun move() {
        val held = wall ?: return
        if (plr.position != held.stand) TearsOfGuthix.stopCollecting(plr, this)
    }

    override fun combat(victim: Mob): Boolean = false

    override fun logout(): Boolean {
        TearsOfGuthix.abandon(plr, this)
        return true
    }

    override fun getPersistencePosition(): Position = TearsOfGuthix.OUTSIDE

    override fun teleport(action: TeleportAction): Boolean {
        TearsOfGuthix.abandon(plr, this)
        return true
    }

    override fun event(event: ControllableEvent): Boolean {
        if (event is EquipItemEvent && Item(event.itemId).equipDef?.index in HANDS) {
            plr.sendMessage("You need both hands to hold the bowl.")
            return false
        }
        if (event is WidgetItemClickEvent && event.widgetId == EQUIPMENT_WIDGET && event.index == Equipment.WEAPON) {
            return false
        }
        return true
    }

    override fun unregister() {
        if (!ended) TearsOfGuthix.end(plr, this)
    }

    private companion object {

        /**
         * The equipment slots the bowl keeps empty or fills.
         */
        val HANDS = listOf(Equipment.WEAPON, Equipment.SHIELD)

        /**
         * The worn equipment panel.
         */
        const val EQUIPMENT_WIDGET = 1688
    }
}
