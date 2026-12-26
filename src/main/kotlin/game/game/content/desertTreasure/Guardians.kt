package game.content.desertTreasure

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import game.content.desertTreasure.DesertTreasure as Quest
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.combat.CombatRestriction

/**
 * Only the summoner may fight a diamond guardian.
 *
 * @author lare96
 */
class Guardian(val owner: Player, id: Int, at: Position) : Npc(owner.context, id, at), CombatRestriction {
    init {
        respawnTicks = -1
    }

    override fun getAggressionProfile(): NpcAggressionProfile? = null
    override fun canFight(opponent: Mob) = opponent === owner
}

private var Player.guardian by Attr.nullableObj(Guardian::class)
private var Player.hazardTicks by Attr.int()
private var Player.lastPyramidTile by Attr.nullableObj(Position::class)

/**
 * Quest encounters use the normal combat engine and death credit.
 *
 * @author lare96
 */
object Guardians {
    val damis = Position(2739, 5088)
    val kamil = Position(2857, 3754)
    val fareed = Position(3315, 9376)
    val dessous = Position(3570, 3405)

    fun summon(p: Player, id: Int, at: Position): Boolean {
        if (!p.isAlive || !Quest.hunting(p) || p.guardian?.state == EntityState.ACTIVE) return false
        val npc = Guardian(p, id, at)
        if (!p.world.npcs.add(npc)) return false
        p.guardian = npc
        expireWhenIdle(p, npc)
        if (at.isWithinDistance(p.position, 10)) npc.combat.attack(p)
        return true
    }

    private fun expireWhenIdle(p: Player, npc: Guardian) {
        p.world.scheduleOnce(500) {
            if (p.guardian !== npc) return@scheduleOnce
            if (npc.combat.inCombat()) expireWhenIdle(p, npc) else remove(p, npc)
        }
    }

    private fun remove(p: Player, npc: Guardian) {
        if (npc.state == EntityState.ACTIVE) p.world.npcs.remove(npc)
        if (p.guardian === npc) p.guardian = null
    }

    fun leave(p: Player) {
        p.guardian?.let { remove(p, it) }
        if (p.torches != 0 && p.gate == 0) p.torches = 0
    }

    fun killed(p: Player, victim: Npc) {
        if (!Quest.hunting(p)) return
        if (victim.id in 1936..1942 && p.ice == 2 && p.trolls < 5 &&
            victim.position.isWithinDistance(Position(2857, 3729), 15)) {
            p.trolls++
            if (p.trolls == 5) {
                p.ice = 3
                p.sendMessage("The ice covering the cave shatters.")
            }
        }
        if (victim !is Guardian || victim.owner !== p || p.guardian !== victim) return
        p.guardian = null
        when (victim.id) {
            1974 -> {
                p.sendMessage("Damis pulls himself back together. His prayer drain grows stronger!")
                summon(p, 1975, victim.position)
            }
            1975 -> Diamond.SHADOW.award(p)
            1977 -> {
                p.fareed = 1
                Diamond.SMOKE.award(p)
            }
            1913 -> {
                p.kamil = 1
                p.sendMessage("Beyond Kamil, the icy ledge winds up to the prisoners.")
            }
            1914 -> {
                p.blood = 5
                p.sendMessage("Dessous is dead. Malak owes you the diamond.")
            }
        }
    }

    fun tick(p: Player) {
        if (!p.isAlive) {
            p.guardian?.let { remove(p, it) }
            return
        }
        val at = p.position
        if (p.torches != 0 && p.gate == 0 && !p.inventory.contains(4656) &&
            System.currentTimeMillis() >= p.torchDeadline) {
            p.torches = 0
            p.sendMessage("The torches have gone out.")
        }
        val npc = p.guardian
        if (npc != null && (npc.state != EntityState.ACTIVE || !at.isWithinDistance(npc.position, 32))) remove(p, npc)
        if (Quest.hunting(p) && p.guardian == null) {
            when {
                p.ice == 3 && p.kamil == 0 && at.isWithinDistance(kamil, 6) -> summon(p, 1913, kamil)
                p.shadow == 3 && p.defeated and Diamond.SHADOW.bit == 0 && p.equipment.contains(4657) &&
                    at.isWithinDistance(damis, 6) -> summon(p, 1974, damis)
                p.gate == 1 && p.fareed == 0 && at.x > 3305 && at.isWithinDistance(fareed, 9) -> summon(p, 1977, fareed)
            }
        }
        if (++p.hazardTicks >= 8) {
            p.hazardTicks = 0
            when {
                at.x in 3200..3327 && at.y in 9344..9407 && !p.equipment.contains(4164) &&
                    !p.equipment.contains(4551) -> {
                    p.sendMessage("The smoke burns your lungs. Wear a face mask.")
                    p.damage(5)
                }
                at.x in 2816..2879 && at.y in 3720..3839 && p.ice in 1..3 -> {
                    if (p.skill(Skill.MAGIC).level > 1) p.skill(Skill.MAGIC).adjustLevel(-1)
                    p.damage(1)
                }
            }
            when (p.guardian?.id) {
                1975 -> p.skill(Skill.PRAYER).adjustLevel(-5)
                1977 -> if (!p.equipment.contains(1580)) p.damage(5)
                1913 -> p.skill(Skill.ATTACK).adjustLevel(-2)
            }
        }
        if (Quest.stage(p) == Quest.PYRAMID && at != p.lastPyramidTile) {
            p.lastPyramidTile = at
            pyramid(p, at)
        }
    }

    private fun pyramid(p: Player, at: Position) {
        val inside = when (p.z) {
            3 -> at.x in 2898..2925 && at.y in 4942..4971
            2 -> at.x in 2826..2869 && at.y in 4938..4976
            1 -> at.x in 2758..2811 && at.y in 4935..4978
            else -> at.x in 3208..3257 && at.y in 9281..9337 &&
                !(at.x in 3228..3237 && at.y in 9310..9324)
        }
        if (!inside) return
        if (p.trapCooldown > 0) p.trapCooldown--
        else if (kotlin.random.Random.nextInt(400) == 1) {
            p.sendMessage("A hidden trapdoor drops you outside the pyramid!")
            p.trapCooldown = 100
            p.move(Position(3233, 2887))
        }
    }
}
