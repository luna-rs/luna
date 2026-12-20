package api.bot.action

import api.bot.action.trading.BotCashBudget
import api.bot.action.trading.BotTradeIntentions
import api.predef.ext.totalItemAmount
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.skill.slayer.EnchantedGem
import game.skill.slayer.Slayer.activeSlayerTask
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.PlayerDialogue
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * Lets Slayer bots own and use an enchanted gem the way players do. A bot buys one from the master who has just
 * given it a task, carries it on assignment trips, and every few minutes between kills asks that master how many
 * kills are left. Every step goes through the native shop, item option and dialogue pages.
 *
 * @author cbartram
 */
object BotEnchantedGem {

    /**
     * The shop every Slayer Master sells the gem from.
     */
    private const val SHOP = "Slayer Equipment"

    /**
     * The most a bot pays for a gem. The gem has no value of its own, so the shop normally charges its one coin
     * minimum; the limit only guards against a misconfigured price.
     */
    private const val PRICE_LIMIT = 100

    private const val COINS = 995

    /**
     * Ticks between gem checks during a camp visit: every few minutes, not after every kill.
     */
    private val CHECK_INTERVAL = 300L..1000L

    /**
     * Whether the bot owns a gem in its inventory, bank or equipment.
     */
    fun owned(bot: Bot): Boolean = bot.itemTracker.contains(EnchantedGem.ID)

    /**
     * The tick of the next gem check for a bot that is training at a camp on [now].
     */
    fun nextCheck(now: Long): Long = now + Random.nextLong(CHECK_INTERVAL.first, CHECK_INTERVAL.last + 1)

    /**
     * Records a temporary stock target for a gem when the bot owns none, so a later shopping trip buys one.
     */
    fun want(bot: Bot) {
        if (!owned(bot)) BotTradeIntentions.recordStockTarget(bot, EnchantedGem.ID, 1)
    }

    /**
     * Buys a gem from [master], a Slayer Master the bot is standing beside, when the bot owns none. The visit never
     * moves on to another master. Without carried coins, or when the purchase fails, the gem becomes a temporary
     * stock target so a later shopping trip buys it.
     *
     * @return Whether the bot owns a gem afterwards.
     */
    suspend fun buy(bot: Bot, master: Npc, supplies: Map<Int, Int> = emptyMap(), allowed: () -> Boolean): Boolean {
        if (owned(bot) && supplies.isEmpty()) return true
        val shop = if (bot.inventory.computeAmountForId(COINS) > 0 && allowed())
            bot.world.shops.lookup(SHOP).orElse(null) else null
        val handler = bot.actionHandler
        val visit = shop?.let { withTimeoutOrNull(15.seconds) { handler.shop.travelToShop(it, master, allowed) } }
        if (shop != null && visit != null) {
            try {
                if (allowed() && !owned(bot)) handler.shop.buyQuoted(shop, EnchantedGem.ID, 1, PRICE_LIMIT)
                for ((id, target) in supplies) {
                    if (!allowed()) break
                    val missing = target - bot.totalItemAmount(id)
                    val budget = BotCashBudget.optionalCoins(bot).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    if (missing > 0 && budget > 0 && shop.items.computeAmountForId(shop.stockIdFor(id)) > 0)
                        handler.shop.buyUpTo(shop, id, missing, budget)
                }
            } finally {
                if (bot.overlays.getOverlay(ShopInterface::class.java) === visit) bot.overlays.closeWindows()
            }
        }
        want(bot)
        return owned(bot)
    }

    /**
     * Runs the two replies in an owned native dialogue and waits for the farewell page to close.
     *
     * @return Whether the conversation reached its farewell.
     */
    suspend fun checkProgress(bot: Bot, allowed: () -> Boolean): Boolean {
        val task = bot.activeSlayerTask ?: return false
        if (EnchantedGem.ID !in bot.inventory || !allowed() ||
            bot.overlays.getOverlay(DialogueInterface::class.java) != null) return false
        var farewellSeen = false
        val checked = BotNpcDialogues.respondVirtual(bot, EnchantedGem.contactedMaster(bot).id,
            listOf(EnchantedGem.Question.PROGRESS.text, EnchantedGem.FAREWELL), timeout = 30.seconds,
            allowed = allowed, advanceSpeech = true, completed = {
                when (val page = bot.overlays.getOverlay(DialogueInterface::class.java)) {
                    is PlayerDialogue -> {
                        if (page.lines.joinToString(" ") == EnchantedGem.FAREWELL) farewellSeen = true
                        false
                    }
                    null -> farewellSeen
                    else -> false
                }
            }) {
            bot.actionHandler.inventory.clickItem(1, EnchantedGem.ID)
        }
        if (checked) bot.log("Checked the enchanted gem: ${task.remaining} ${task.task.plural} to go.")
        return checked
    }
}
