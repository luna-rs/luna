package game.content.witchsHouse

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.attack
import api.predef.defence
import api.predef.ext.schedule
import api.predef.ext.scheduleOnce
import game.content.witchsHouse.WitchsHouse as Quest
import game.content.witchsHouse.WitchsHouse.shedUnlocked
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction

/**
 * The four native Experiment forms. Each player is responsible for their own encounter.
 *
 * @author lare96
 */
object WitchsExperiment {
    val ids = 897..900
    private var Player.form by Attr.nullableObj(Form::class)

    fun current(player: Player): Npc? = player.form?.takeIf { it.state == EntityState.ACTIVE && it.isAlive }

    fun disturb(player: Player) {
        val existing = current(player)
        if (existing != null) {
            player.sendMessage("The shapeshifter glares at you. You feel weakened.")
            player.attack.weaken(1 + player.attack.level * 5 / 100)
            player.defence.weaken(1 + player.defence.level * 5 / 100)
            player.damage(1 + player.health * 5 / 100)
            existing.combat.attack(player)
            return
        }
        if (player.form != null || !summon(player, ids.first)) return
        player.sendMessage("A shapeshifter appears and knocks you back from the ball!")
    }

    private fun summon(player: Player, id: Int): Boolean {
        if (!canContinue(player) || player.form != null) return false
        val form = Form(player, id)
        if (!player.world.npcs.add(form)) return false
        player.form = form
        if (id != ids.first) form.combat.attack(player)
        return true
    }

    private fun canContinue(player: Player) = player.state == EntityState.ACTIVE && player.isAlive &&
        Quest.stage(player) in Quest.MOUSE_DOOR until Quest.DEFEATED && Quest.openedMouseDoor(player) &&
        player.shedUnlocked && inShed(player)

    internal fun inShed(player: Player) = player.z == 0 && player.x in 2934..2937 && player.y in 3459..3467

    fun defeated(victim: Mob, killer: Mob?) {
        val form = victim as? Form ?: return
        val player = form.owner
        if (player.form !== form || player !== killer || !canContinue(player)) return
        if (form.id == ids.last) {
            player.form = null
            Quest.advance(player, Quest.DEFEATED)
            player.sendMessage("You have defeated the shapeshifter at last.")
        } else {
            val next = form.id + 1
            player.sendMessage(when (next) {
                898 -> "The shapeshifter twists into a spider!"
                899 -> "The shapeshifter swells into a bear!"
                else -> "The shapeshifter takes the form of a wolf!"
            })
            player.world.scheduleOnce(3) {
                if (player.form === form) {
                    player.form = null
                    summon(player, next)
                }
            }
        }
    }

    fun clear(player: Player) {
        val form = player.form ?: return
        player.form = null
        if (form.state == EntityState.ACTIVE && form.isAlive) player.world.npcs.remove(form)
    }

    /**
     * A temporary form with native combat and no automatic respawn.
     *
     * @author lare96
     */
    private class Form(val owner: Player, id: Int) : Npc(owner.context, id, Quest.experiment), CombatRestriction {
        init {
            respawnTicks = -1
            combat.retreatPolicy = RetreatPolicy.NONE
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun canFight(opponent: Mob) = opponent === owner && canContinue(owner)

        override fun onSpawn() {
            var age = 0
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE || !isAlive) {
                    task.cancel()
                } else if (!canContinue(owner) || ++age >= 500) {
                    if (owner.form === this) clear(owner)
                    task.cancel()
                }
            }
        }
    }
}
