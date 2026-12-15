package game.skill.magic.lowHighAlch

import api.predef.*
import io.luna.game.event.impl.UseSpellEvent.MagicOnItemEvent

for (type in AlchemyType.entries) {
    on(MagicOnItemEvent::class).filter { spellId == type.spellId }.then {
        val target = plr.inventory[targetItemIndex]?.takeIf { it.id == targetItemId } ?: return@then
        plr.submitAction(AlchemyAction(plr, type, targetItemIndex, target))
    }
}
