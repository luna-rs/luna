package game.combat.npcHooks.apeAtollSkeleton

import api.combat.death.DeathHookHandler
import api.predef.*
import game.combat.npcHooks.apeAtollSkeleton.ApeAtollSkeletons.isSpent
import io.luna.game.event.impl.RegionChangedEvent
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Animation.AnimationPriority

DeathHookHandler.addNpcHook(ApeAtollSkeletons.SKELETON) {
    if (victim.isSpent) {
        // Nobody killed it, so it leaves a fire and no bones.
        preDeath { victim.animation(Animation(victim.combatDef().deathAnimation, AnimationPriority.IMMUTABLE)) }
        death {
            ApeAtollSkeletons.burn(victim.position)
            victim.move(Position(1, 1))
        }
        postDeath {}
    } else {
        // The rest of a killed skeleton's death is the default one, which drops its bones.
        death {
            val killer = source
            if (killer is Player) ApeAtollSkeletons.killed(killer)
        }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
}

on(RegionChangedEvent::class) { ApeAtollSkeletons.crumble(plr) }
