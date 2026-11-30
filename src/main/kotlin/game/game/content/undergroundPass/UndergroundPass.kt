package game.content.undergroundPass

import api.predef.*
import api.predef.ext.*
import game.skill.Skills
import game.skill.agility.AgilityAction
import game.skill.agility.AgilityApproach
import game.skill.agility.AgilityStep
import game.skill.agility.shortcut.ShortcutMoves
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType

/**
 * What the Underground Pass's obstacles share: the items they use, where a fall lands and the helpers that walk a
 * player onto an obstacle, time a scene and stand one object in for another.
 *
 * The pass is open as it is to someone who has finished its quest: the well, the pipes and the skull doors need none
 * of the quest's offerings.
 * TODO Once Underground Pass is added, the well needs the four orbs burnt, the pipes and tunnels lead to the caged
 *  unicorn until the boulder has crushed it, and Koftik's and Iban's parts follow the quest.
 *
 * @author TheLining
 */
object UndergroundPass {

    const val ROPE = 954
    const val PLANK = 960
    const val SPADE = 952
    const val DAMP_CLOTH = 1485
    const val RAILING = 1486

    /**
     * The foot of the crevasse under the first cavern, where the swamp and a missed rope swing drop a player.
     */
    val CREVASSE = Position(2485, 9649)

    /**
     * Whether [plr] can start an obstacle.
     */
    fun ready(plr: Player) = ShortcutMoves.ready(plr)

    /**
     * Whether [plr] keeps their footing: the chance runs from [low] in 256 at level 1 to [high] in 256 at 99.
     */
    fun succeeds(level: Int, low: Int, high: Int) = Skills.success(low, high, minOf(level, 99))

    /**
     * Starts [begin] with [plr] standing on [start], walking them there first when they are beside it.
     */
    fun from(plr: Player, start: Position, begin: () -> Unit) {
        val checked = { if (ready(plr) && plr.position == start) begin() }
        if (plr.position == start) checked() else plr.submitAction(AgilityApproach(plr, start) { checked() })
    }

    /**
     * A scene held under one lock: [steps] run in turn, and [end] once the last is over.
     */
    fun scene(plr: Player, steps: List<AgilityStep>, message: String? = null, end: () -> Unit = {}) {
        plr.submitAction(AgilityAction(plr, steps, message, valid = { ShortcutMoves.active(plr) }).also {
            it.onSuccess = end
        })
    }

    /**
     * A wait of [ticks] on [plr]'s tile, sending [message] and running [begin] as it starts.
     */
    fun pause(plr: Player, ticks: Int, message: String? = null, animation: Int = -1, begin: () -> Unit = {}) =
        AgilityStep(plr.position, ticks, jump = true, message = message, animation = animation, begin = begin)

    /**
     * The object [id] standing on [position], or `null`.
     */
    fun objectAt(position: Position, id: Int): GameObject? =
        world.objects.findAll(position).filter { it.id == id }.findFirst().orElse(null)

    /**
     * Stands [id] in [obj]'s place for [ticks], then puts [obj] back. The object put back is a new one, so later
     * clicks have to look it up again.
     */
    fun swap(obj: GameObject, id: Int, ticks: Int, type: ObjectType = obj.objectType,
             direction: ObjectDirection = obj.direction): GameObject? {
        if (!world.removeObject(obj)) return null
        val stand = world.addObject(id, obj.position, type, direction)
        world.scheduleOnce(ticks) {
            if (world.removeObject(stand)) world.addObject(obj.id, obj.position, obj.objectType, obj.direction)
        }
        return stand
    }
}
