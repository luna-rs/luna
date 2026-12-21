package engine.interaction

import api.predef.*
import io.luna.game.event.impl.PlayerClickEvent.PlayerThirdClickEvent
import io.luna.game.model.mob.interact.InteractionPolicy

/**
 * Follow the player if the correct interaction is in the context menu.
 */
on(PlayerThirdClickEvent::class, InteractionPolicy.UNSPECIFIED_BIF)
    .filter { plr.contextMenu.contains(OPTION_FOLLOW) }
    .then { plr.navigator.followPlayer(targetPlr) }
