package game.skill.magic.chargeOrb

import api.predef.*
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.event.impl.UseSpellEvent.MagicOnObjectEvent

/* Interactions for all charge orb spells. */
for (type in ChargeOrbType.VALUES) {
    on(MagicOnObjectEvent::class, InteractionPolicy.STANDARD_LINE_OF_SIGHT_BIF).filter { spellId == type.spellId && targetObject.id == type.objectId }
        .then { plr.submitAction(ChargeOrbAction(plr, type, targetObject)) }
}
