package game.content.zogreFleshEaters

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.addItem
import api.predef.ext.schedule
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.mob.NpcAggressionProfile
import game.content.zogreFleshEaters.ZogreFleshEaters as Quest

/**
 * Each search belongs to one combatant. The normal drop table supplies Slash Bash's loot.
 *
 * @author lare96
 */
object Tomb {
    private var Player.guardian by Attr.nullableObj(Guardian::class)

    fun active(player: Player) = player.guardian?.takeIf { it.state == EntityState.ACTIVE && it.isAlive }

    fun waitingForDrop(player: Player) = player.guardian?.let { !it.isAlive } == true

    fun search(player: Player, id: Int, at: Position) {
        if (!player.isAlive || player.guardian != null || !player.position.isWithinDistance(at, 6)) return
        if (id == 2058 && (Investigation.owns(player, 4810) || Investigation.owns(player, 4811))) {
            player.sendMessage("I already recovered the backpack from this skeleton.")
            return
        }
        val enemy = Guardian(player, id, player.position, at)
        if (!player.world.npcs.add(enemy)) return
        player.guardian = enemy
        enemy.combat.attack(player)
    }

    fun defeated(victim: Mob, source: Mob?) {
        val enemy = victim as? Guardian ?: return
        val player = enemy.owner
        if (player.guardian !== enemy) return
        player.guardian = null
        val killer = source ?: enemy.combat.lastAttackingPlayer
        if (killer !== player || !player.isAlive || player.state != EntityState.ACTIVE) return
        if (!player.position.isWithinDistance(enemy.origin, 12)) return
        if (enemy.id == 2058) {
            player.world.addItem(4810, position = enemy.position, plr = player)
        } else Quest.advance(player, 9)
    }

    fun dismiss(player: Player) {
        active(player)?.let { player.world.npcs.remove(it) }
        player.guardian = null
    }

    /**
     * Removes an abandoned opponent when the hunter dies, leaves or times out.
     *
     * @author lare96
     */
    class Guardian(val owner: Player, id: Int, spawn: Position, val origin: Position) :
        Npc(owner.context, id, spawn), CombatRestriction {
        init {
            respawnTicks = -1
            combat.retreatPolicy = RetreatPolicy.NONE
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun canFight(opponent: Mob): Boolean =
            opponent === owner && owner.state == EntityState.ACTIVE && owner.isAlive &&
                owner.position.isWithinDistance(origin, 12)

        override fun onSpawn() {
            var age = 0
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE) {
                    if (owner.guardian === this) owner.guardian = null
                    task.cancel()
                } else if (!isAlive) task.cancel()
                else if (!canFight(owner) || ++age >= 650) {
                    if (owner.guardian === this) owner.guardian = null
                    world.npcs.remove(this)
                    task.cancel()
                }
            }
        }
    }
}
