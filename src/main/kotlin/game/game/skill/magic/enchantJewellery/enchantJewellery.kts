package game.skill.magic.enchantJewellery

import api.predef.*
import io.luna.game.event.impl.UseSpellEvent.MagicOnItemEvent

/* Add all interactions for enchanting spells. */
for (type in EnchantJewelleryType.ALL) {
    on(MagicOnItemEvent::class).filter { spellId == type.spellId }
        .then {
            val target = plr.inventory[targetItemIndex]?.takeIf { it.id == targetItemId } ?: return@then
            plr.submitAction(EnchantJewelleryAction(plr, targetItemIndex, type, target))
        }
}
