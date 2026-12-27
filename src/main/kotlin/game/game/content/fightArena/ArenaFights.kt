package game.content.fightArena

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.schedule
import api.predef.ext.scheduleOnce
import game.content.fightArena.FightArena as Quest
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction

/**
 * The challenge follows its fighter. Ordinary spawns still use the normal Khazard combat and drop tables.
 *
 * @author lare96
 */
object ArenaFights {
    private var Player.challenger by Attr.nullableObj(Challenger::class)

    fun inside(player: Player) = player.z == 0 && player.x in 2581..2606 && player.y in 3151..3171

    private fun opponent(stage: Int) = when (stage) {
        Quest.RESCUED -> Quest.OGRE
        Quest.JAILED -> Quest.SCORPION
        Quest.SCORPION_DEAD -> Quest.BOUNCER
        Quest.FREE -> Quest.GENERAL
        else -> null
    }

    private fun valid(player: Player) = player.state == EntityState.ACTIVE && player.isAlive && inside(player)

    internal fun current(player: Player): Npc? = player.challenger?.takeIf {
        it.state == EntityState.ACTIVE && it.isAlive
    }

    fun resume(player: Player) {
        val id = opponent(Quest.stage(player)) ?: return
        if (!valid(player) || player.challenger != null) return
        val rival = Challenger(player, id)
        if (!player.world.npcs.add(rival)) return
        player.challenger = rival
        rival.combat.attack(player)
    }

    fun clear(player: Player) {
        val rival = player.challenger ?: return
        player.challenger = null
        if (rival.state == EntityState.ACTIVE && rival.isAlive) player.world.npcs.remove(rival)
    }

    fun defeated(victim: Mob, killer: Mob?) {
        val rival = victim as? Challenger ?: return
        val player = rival.owner
        if (player.challenger !== rival) return
        player.challenger = null
        if (killer !== player || !valid(player)) return
        val stage = Quest.stage(player)
        if (opponent(stage) != rival.id) return
        val next = when (rival.id) {
            Quest.OGRE -> Quest.OGRE_DEAD
            Quest.SCORPION -> Quest.SCORPION_DEAD
            Quest.BOUNCER -> Quest.BOUNCER_DEAD
            Quest.GENERAL -> Quest.GENERAL_DEAD
            else -> return
        }
        if (!Quest.advance(player, stage, next)) return
        when (next) {
            Quest.OGRE_DEAD -> player.sendMessage("Justin is safe! Jeremy wants to speak to you.")
            Quest.SCORPION_DEAD -> {
                player.sendMessage("Khazard calls for his hunting dog, Bouncer!")
                player.world.scheduleOnce(4) {
                    if (Quest.stage(player) == next) resume(player)
                }
            }
            Quest.BOUNCER_DEAD -> player.sendMessage("General Khazard calls you over to him.")
            Quest.GENERAL_DEAD -> player.sendMessage("Khazard falls. Return to Lady Servil.")
        }
    }

    /**
     * Temporary arena opponent with the native NPC's combat stats and one credited challenger.
     *
     * @author lare96
     */
    private class Challenger(val owner: Player, id: Int) :
        Npc(owner.context, id, Position(2600, 3160)), CombatRestriction {
        init {
            respawnTicks = -1
            combat.retreatPolicy = RetreatPolicy.NONE
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun canFight(opponent: Mob) = opponent === owner && valid(owner) && owner.challenger === this

        override fun onSpawn() {
            var ticks = 0
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE || !isAlive) {
                    task.cancel()
                } else if (!valid(owner) || ++ticks >= 500) {
                    if (owner.challenger === this) clear(owner)
                    task.cancel()
                }
            }
        }
    }
}
