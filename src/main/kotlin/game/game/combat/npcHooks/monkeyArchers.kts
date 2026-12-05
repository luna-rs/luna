package game.combat.npcHooks

import api.combat.npc.NpcCombatHandler.combat
import game.content.monkeyMadness.ApeAtoll
import io.luna.game.model.mob.combat.AmmoType

// Ape Atoll's ordinary, ravine and posted bow-wielding monkeys.
combat(1456, 1458) {
    attack { ranged(AmmoType.IRON_ARROW, animationId = 1394) }
}

// A ravine archer's volley can also drop a human on the spot.
combat(1457) {
    attack {
        ApeAtoll.ravineShot(other)
        ranged(AmmoType.IRON_ARROW, animationId = 1394)
    }
}
