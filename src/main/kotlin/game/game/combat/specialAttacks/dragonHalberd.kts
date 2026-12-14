package game.combat.specialAttacks

import api.combat.specialAttack.SpecialAttackHandler.attack
import api.predef.*
import engine.controllers.Controllers.inMultiArea
import io.luna.game.model.Direction
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.combat.SpecialAttackType.DRAGON_HALBERD
import io.luna.game.model.mob.combat.attack.CombatAttack
import io.luna.game.model.mob.combat.damage.CombatDamage
import io.luna.game.model.mob.combat.damage.CombatDamageAction
import io.luna.game.model.mob.combat.damage.CombatDamageRequest
import io.luna.game.model.mob.combat.damage.CombatDamageType

val MAX_PLAYER_TARGETS = 3
val MAX_NPC_TARGETS = 10

/**
 * The dragon halberd special attack animation id.
 */
val ANIMATION = 1203

/**
 * The graphic displayed when the dragon halberd special attack is performed.
 */
val GRAPHIC = Graphic(282, 100, 0)

fun resolveAdjacentTiles(from: Locatable, to: Locatable): Pair<Position, Position> {
    val fromPos = from.abs()
    val toPos = to.abs()
    val direction = Direction.between(fromPos, toPos)
    val adjacent = when (direction) {
        Direction.NORTH, Direction.SOUTH -> Direction.WEST to Direction.EAST
        Direction.WEST, Direction.EAST -> Direction.NORTH to Direction.SOUTH
        Direction.NORTH_WEST -> Direction.SOUTH_WEST to Direction.NORTH_EAST
        Direction.NORTH_EAST -> Direction.SOUTH_EAST to Direction.NORTH_WEST
        Direction.SOUTH_WEST -> Direction.NORTH_WEST to Direction.SOUTH_EAST
        Direction.SOUTH_EAST -> Direction.NORTH_EAST to Direction.SOUTH_WEST
        else -> throw IllegalStateException("No valid adjacent direction.")
    }
    return toPos.translate(1, adjacent.first) to toPos.translate(1, adjacent.second)
}

fun resolveDamage(attacker: Player, victim: Mob, reducedAccuracy: Boolean = false): CombatDamage  {
    val request = CombatDamageRequest.builder(attacker, victim, CombatDamageType.MELEE).setPercentBonusDamage(0.10)
    if(reducedAccuracy) {
        request.setFlatBonusAccuracy(-0.25)
    }
    return request.build().resolve()
}

/**
 * Queues an independently rolled Cleave hit for the same next-world-tick deadline as the primary melee hit.
 * Recipient turn order cannot add another tick, and clearing ordinary actions cannot discard the swing.
 * Incoming combat cleanup cancels it before delivery; defence hooks and applied-hit callbacks still run normally.
 * Its experience is awarded at launch with the primary hit's when the recipient allows it.
 *
 * @param damage The additional hit, resolved at launch against its own recipient.
 * @param source The committed special attack that supplies experience and prayer-effect metadata.
 */
fun queueAdditionalHit(damage: CombatDamage, source: CombatAttack<Player>?) {
    val hit = source?.awardLaunchExperience(damage) ?: damage
    hit.victim.combat.impacts.schedule(1, {
        hit.victim.submitAction(CombatDamageAction(hit, source, true))
    }, {})
}


attack(type = DRAGON_HALBERD,
       drain = 30,
       damageBonus = 0.10) {

    attack { melee(ANIMATION) }

    launched {
        if (victim.size() > 1) {
            // Deliver the additional hit through normal defence hooks and retaliation handling.
            queueAdditionalHit(resolveDamage(attacker, victim, true), attack)
        } else if (attacker.inMultiArea() && victim.inMultiArea()) {
            // Deal damage to adjacent targets in multi-combat.
            val (tile1, tile2) = resolveAdjacentTiles(attacker, victim)
            val cond: (Mob) -> Boolean = {
                // Only select attackable enemies on the correct tiles that the attacker's controllers permit.
                it != attacker && it != victim &&
                        it.inMultiArea() && it.combat.isAttackable && attacker.controllers.checkCombat(it) &&
                        (it.position == tile1 || it.position == tile2)
            }
            val local = if (victim is Player) world.locator.findViewablePlayers(victim, cond) else
                world.locator.findViewableNpcs(victim, cond)
            var targets = if (victim is Player) MAX_PLAYER_TARGETS else MAX_NPC_TARGETS
            for (other in local) {
                // Commit each secondary target before delivery, including engagement and Wilderness skull rules.
                other.combat.markAttackedBy(attacker)
                queueAdditionalHit(resolveDamage(attacker, other), attack)
                if (--targets < 1) {
                    // Maximum number of targets damaged.
                    break
                }
            }

        }
        attacker.graphic(GRAPHIC);
        damage
    }
}
