package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.isRealBot
import api.bot.script.DynamicBotScript
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.controllers.Controllers.inWilderness
import game.content.seasonalEvents.ChristmasCracker
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Gives autonomous bots a short, high-priority outing to pull a cracker they own.
 *
 * @author lare96
 */
class PullChristmasCrackerBotScript private constructor(
    bot: Bot,
    private val nearbyAtStart: Player?
) : DynamicBotScript(bot) {
    companion object {
        private const val CHECK_TICKS = 16L
        private const val RETRY_TICKS = 120L
        private var Bot.nextCrackerAttempt by Attr.long()

        @JvmStatic
        fun enqueue(bot: Bot) {
            if ((bot.cycles + bot.index) % CHECK_TICKS != 0L || !bot.isRealBot() || bot.isTemporary) return
            val owned = bot.itemTracker
            if (ChristmasCracker.ID !in owned && ChristmasCracker.NOTED_ID !in owned) return
            if (bot.cycles < bot.nextCrackerAttempt) return

            val carried = ChristmasCracker.ID in bot.inventory
            val noted = ChristmasCracker.NOTED_ID in bot.inventory
            if (!carried && !noted && (bot.inventory.isFull || ChristmasCracker.ID !in bot.bank)) return
            if (!canStart(bot) || bot.scriptStack.containsActive(PullChristmasCrackerBotScript::class.java)) return
            val partner = if (carried) nearbyPartner(bot) ?: return else null

            bot.nextCrackerAttempt = bot.cycles + RETRY_TICKS
            bot.scriptStack.pushHead(PullChristmasCrackerBotScript(bot, partner))
        }

        private fun canStart(bot: Bot): Boolean =
            ChristmasCracker.available(bot) && ActionSafety.NON_COMBAT.allows(bot) && !bot.inWilderness()

        private fun canPull(bot: Bot, partner: Player): Boolean =
            ChristmasCracker.canReceive(bot, partner) && !partner.inWilderness() && !partner.combat.inCombat() &&
                bot.position.computeLongestDistance(partner.position) <= Position.VIEWING_DISTANCE

        internal fun nearbyPartner(bot: Bot): Player? =
            bot.world.locator.findPlayers(bot, Position.VIEWING_DISTANCE) { canPull(bot, it) }
                .minWithOrNull(compareBy<Player> { it.isRealBot() }
                    .thenBy { bot.position.computeLongestDistance(it.position) })
    }

    override suspend fun run(): Boolean {
        withTimeoutOrNull(60.seconds) {
            if (!canStart(bot)) return@withTimeoutOrNull
            if (ChristmasCracker.ID !in bot.inventory && !withdrawCracker()) return@withTimeoutOrNull
            // Recheck the area before setting out if the queued partner was a fallback bot.
            val partner = nearbyAtStart?.takeIf { !it.isRealBot() && canPull(bot, it) }
                ?: nearbyPartner(bot) ?: return@withTimeoutOrNull
            val before = bot.inventory.computeAmountForId(ChristmasCracker.ID)
            if (handler.inventory.useItem(ChristmasCracker.ID).onPlayer(partner) {
                    canStart(bot) && canPull(bot, partner)
                }) {
                waitFor(3.seconds) { bot.inventory.computeAmountForId(ChristmasCracker.ID) < before }
            }
        }
        return true
    }

    private suspend fun withdrawCracker(): Boolean {
        try {
            if (!handler.banking.travelToBankOpen()) return false
            if (ChristmasCracker.NOTED_ID in bot.inventory &&
                !handler.banking.depositAll(ChristmasCracker.NOTED_ID)) {
                return false
            }
            return handler.banking.withdrawUnnoted(Item(ChristmasCracker.ID)) { !bot.inWilderness() }
        } finally {
            if (bot.bank.isOpen) bot.overlays.closeWindows()
        }
    }
}
