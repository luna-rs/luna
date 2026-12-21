package api.bot.inventory

import api.bot.Suspendable.waitFor
import api.predef.ext.*
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.MakeItemDialogue
import kotlin.time.Duration.Companion.seconds

/**
 * Starts native item-on-item production: uses one item on another, waits for the make-item dialogue, and asks for as
 * many as the carried materials allow.
 *
 * Only the start lives here. The production script's [api.bot.script.InventoryBotScript.attemptProduction] still checks
 * safety, closes interfaces, bounds the attempt, verifies progress and charges failures.
 *
 * @author TheLining
 */
object ProductionExecution {

    /**
     * Uses [usedId] on [targetId], waits up to three seconds for the make-item dialogue, then picks its first option for
     * as many operations as the inventory holds [materials]. The count is taken once the dialogue is open.
     *
     * @param materials One operation's consumed inputs, each with the amount it uses. Reusable tools stay out.
     * @return `false`, with nothing clicked, when the items could not be used together or the dialogue did not open.
     */
    suspend fun makeItem(bot: Bot, usedId: Int, targetId: Int, materials: List<Item>): Boolean {
        val handler = bot.actionHandler
        if (!handler.inventory.useItem(usedId).onItem(targetId)) return false
        if (!waitFor(3.seconds) { MakeItemDialogue::class in bot.overlays }) return false
        val amount = materials.minOf { bot.inventory.computeAmountForId(it.id) / it.amount }
        if (amount <= 0) return false
        handler.widgets.clickMakeItem(0, amount)
        return true
    }
}
