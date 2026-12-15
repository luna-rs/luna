package game.combat.npcHooks

import api.combat.npc.NpcCombatHandler.combat
import io.luna.game.model.LocalProjectile
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.combat.attack.MagicCombatAttack
import io.luna.game.model.mob.combat.attack.MeleeCombatAttack
import io.luna.game.model.mob.combat.damage.CombatDamageAction
import io.luna.game.model.mob.combat.damage.CombatDamageRequest
import io.luna.game.model.mob.combat.damage.CombatDamageType

val wandReleaseCycle = 24
val redDart = 676
val redImpact = 677
val redImpactHeight = 100

fun wandProjectile(source: Mob, target: Mob): LocalProjectile {
    val tiles = source.position.computeLongestDistance(target.position)
    // NPC magic applies damage on a server tick. End the visual on the same tick.
    val arrival = ((wandReleaseCycle + 10 + 5 * tiles + 29) / 30) * 30
    return LocalProjectile.followEntity(source.context)
        .setSourceEntity(source)
        .setTargetEntity(target)
        .setId(redDart)
        .setTiming(wandReleaseCycle, arrival)
        .setLaunchOffset((tiles * 128 - 16).coerceIn(0, 123))
        .setStartHeight(54)
        // Projectile heights are encoded in groups of four model units.
        .setEndHeight(redImpactHeight / 4)
        .setInitialSlope(0)
        .build()
}

combat(3857) { // Donnacha
    attack {
        val definition = npc.combatDef()
        object : MagicCombatAttack<Npc>(
            npc, other, Animation(definition.attackAnimation, Animation.AnimationPriority.HIGH), null, ::wandProjectile,
            Graphic(redImpact, redImpactHeight), null, null, definition.attackSpeed, 8
        ) {
            override fun usesProjectileTiming() = true

            override fun calculateDamage(other: Mob) =
                CombatDamageRequest.builder(attacker, other, CombatDamageType.MAGIC)
                    .setBaseMaxHit(definition.maximumHit)
                    .build().resolve()
        }
    }
}

combat(3858) { // Ronan
    attack {
        val definition = npc.combatDef()
        object : MeleeCombatAttack<Npc>(
            npc, other, definition.attackAnimation, 1, definition.attackSpeed
        ) {
            override fun calculateDamage(other: Mob) =
                CombatDamageRequest.builder(attacker, other, CombatDamageType.MELEE)
                    .setBaseMaxHit(minOf(definition.maximumHit,
                        (320 + (attacker.skill(Skill.STRENGTH).level + 11) * (64 + definition.strengthBonus)) / 640))
                    .build().resolve()

            override fun attack() {
                animation?.let { attacker.animation(it) }
                val hit = nextDamage
                // The overhead hammer lands on client cycle 30.
                victim.combat.impacts.schedule(1,
                    { victim.submitAction(CombatDamageAction(hit, this, true)) },
                    { })
            }
        }
    }
}
