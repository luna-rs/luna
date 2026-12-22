package game.combat.specialAttacks

import api.combat.specialAttack.SpecialAttackHandler.attack
import api.predef.*
import game.player.Sound
import io.luna.game.model.LocalProjectile
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.combat.SpecialAttackType.SEERCULL
import io.luna.game.model.mob.combat.attack.PlayerRangedCombatAttack
import io.luna.game.model.mob.combat.damage.CombatDamageRequest
import io.luna.game.model.mob.combat.damage.CombatDamageType

/**
 * The glow displayed on the attacker when the arrow is launched.
 */
val GRAPHIC = Graphic(472, 100, 0)

/**
 * Builds the glowing arrow that travels from the attacker to the target.
 */
val PROJECTILE: (Mob, Mob) -> LocalProjectile = { mob, other ->
    LocalProjectile.followEntity(ctx)
        .setSourceEntity(mob)
        .setTargetEntity(other)
        .setId(471)
        .setTicksToEnd(44)
        .setTicksToStart(3)
        .setStartHeight(43)
        .setEndHeight(31)
        .setInitialSlope(0)
        .build()
}

/**
 * Calculates Soulshot's maximum hit from the visible Ranged level and the arrow alone. Prayers, stances and other
 * equipment do not count.
 */
fun calculateMaxHit(source: PlayerRangedCombatAttack): Int {
    val roll = (source.launchedRangedLevel.toLong() + 10) * (source.launchedAmmo.strength.toLong() + 64)
    return ((roll + 320) / 640).toInt()
}

/**
 * Configures Soulshot, which always hits and lowers the target's Magic level by the damage dealt. It leaves a Magic level
 * alone that is already reduced.
 *
 * @author cbartram
 */
attack(type = SEERCULL,
       drain = 100,
       attackBonus = 1.0) {

    launchSound = Sound.SOULSHOT

    attack {
        ranged(attacker.combat.getAttackAnimation(CombatDamageType.RANGED),
               GRAPHIC, PROJECTILE, null,
               atkCombat.styleDef.speed, atkCombat.styleDef.range)
    }

    launched {
        CombatDamageRequest.builder(attacker, victim, CombatDamageType.RANGED)
            .setBaseMaxHit(calculateMaxHit(attack as PlayerRangedCombatAttack))
            .setBaseAccuracy(1.0)
            .setFlatBonusAccuracy(1.0)
            .build().resolve()
    }

    arrived {
        if (damage.rawAmount > 0 && victim.magic.level >= victim.magic.staticLevel) {
            victim.magic.adjustLevel(-damage.rawAmount)
        }
    }
}
