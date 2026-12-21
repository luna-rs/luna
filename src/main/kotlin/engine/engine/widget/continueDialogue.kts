package engine.widget

import api.predef.*
import api.predef.ext.*
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.ContinueDialogueEvent
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.MakeItemDialogue
import io.luna.game.model.mob.dialogue.DestroyItemDialogue
import io.luna.game.model.mob.overlay.OverlayType

/**
 * Advances the current dialogue or closes the current interface.
 */
on(ContinueDialogueEvent::class, EventPriority.HIGH) {
    val page = plr.overlays[DialogueInterface::class] ?: return@on
    val queue = plr.dialogues
    if (page.isContinueClicked || page is OptionDialogue || page is MakeItemDialogue || page is DestroyItemDialogue ||
        plr.overlays.containsType(OverlayType.INPUT) || queue != null && !queue.owns(page)) return@on
    page.isContinueClicked = true
    if (queue != null) {
        queue.advance()
    } else {
        plr.overlays.closeWindows()
    }
    page.recordReply(plr)
}