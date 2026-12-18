package game.bot.scripts

import api.bot.action.trading.BotMarketplace
import api.bot.social.BotDirectedNotices
import api.predef.itemDef
import com.google.common.cache.CacheBuilder
import engine.bot.coordinator.RuneRunningCoordinator
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.Route
import engine.bot.speech.BotChatHandler
import engine.bot.speech.BotChatMessage
import engine.trade.OfferTradeInterface
import game.bot.scripts.trading.TradeBotScript
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot
import io.luna.game.task.Task
import java.util.concurrent.TimeUnit

/**
 * Reserves player-hired runners and routes replies to their individual offers on the game thread.
 *
 * @author lare96
 */
internal object PlayerRuneRunning : BotChatHandler {
    private const val MAX_RUNNERS = 3
    private const val MINIMUM_ESSENCE = 350
    private const val COMBAT_LIMIT = 60

    private val byBot = HashMap<Long, PlayerRuneRunnerBotScript>()
    private val cooldowns = CacheBuilder.newBuilder().expireAfterWrite(15, TimeUnit.MINUTES)
        .build<Pair<Long, Long>, Unit>()
    private val unavailableNotices = CacheBuilder.newBuilder().expireAfterWrite(30, TimeUnit.SECONDS)
        .maximumSize(4_096).build<Pair<Long, Altar>, Unit>()

    override fun handle(message: BotChatMessage): Boolean {
        val player = message.speaker
        if (player.isBot) return false
        if (PlayerRuneRunningTerms.isOutOfEssence(message.text)) {
            var ended = false
            for (script in byBot.values) {
                if (script.playerHash == player.usernameHash && script.endFromChat(atAltarOnly = true)) ended = true
            }
            return ended
        }
        val altar = PlayerRuneRunningTerms.parse(message.text) ?: return false
        val market = BotMarketplace.entries.firstOrNull { it.contains(player.position) } ?: return false
        if (!BotDirectedNotices.acceptsTradingRequests(player)) {
            return unavailable(player, altar, "Turn on Trade requests to hire a rune runner.")
        }
        if (byBot.values.count { it.playerHash == player.usernameHash } >= MAX_RUNNERS) {
            return unavailable(player, altar, "You already have $MAX_RUNNERS rune runner offers or hires.")
        }
        val candidates = message.hearers.filter { bot ->
            canRecruitAtCombatLevel(bot.combatLevel) && RuneRunningCoordinator.runnerAvailable(bot, altar) &&
                    market.contains(bot.position) && bot.usernameHash !in byBot && !bot.isMuted &&
                    cooldowns.getIfPresent(bot.usernameHash to player.usernameHash) == null &&
                    tradeResponder(bot, player) && canExchangeMessages(bot, player)
        }
        val stocked = candidates.firstNotNullOfOrNull { bot -> stockedRoute(bot, altar)?.let { bot to it } }
        val script = if (stocked != null) {
            PlayerRuneRunnerBotScript(stocked.first, player, stocked.second, playerSuppliesEssence = false)
        } else {
            val runner = candidates.firstOrNull {
                RuneRunningCoordinator.owned(it, RuneRunningCoordinator.COINS) >= RuneRunningCoordinator.fare(altar)
            } ?: return noRunners(player, altar)
            val route = suppliedRoute(player, altar)
            PlayerRuneRunnerBotScript(runner, player, route, playerSuppliesEssence = true)
        }

        val runner = script.bot
        byBot[runner.usernameHash] = script
        runner.scriptStack.pushHead(script)
        runner.world.schedule(object : Task(1) {
            override fun execute() {
                if (byBot[runner.usernameHash] !== script) {
                    cancel()
                } else if (script.tick()) {
                    release(script)
                    runner.scriptStack.discard(script)
                    cancel()
                }
            }
        })
        return true
    }

    private fun unavailable(player: Player, altar: Altar, message: String): Boolean {
        if (unavailableNotices.asMap().putIfAbsent(player.usernameHash to altar, Unit) == null) {
            player.sendMessage(message)
        }
        return true
    }

    private fun noRunners(player: Player, altar: Altar): Boolean =
        unavailable(player, altar, "@red@No rune runners are available right now.")

    internal fun canRecruitAtCombatLevel(combatLevel: Int): Boolean = combatLevel < COMBAT_LIMIT

    fun stockedRoute(bot: Bot, altar: Altar, minimum: Int = MINIMUM_ESSENCE): Route? {
        val stock = RuneRunningCoordinator.routesFor(altar).associateWith { RuneRunningCoordinator.ownedEssence(bot, it) }
        if (stock.values.sum() < minimum) return null
        return stock.maxByOrNull { it.value }?.takeIf { it.value >= BATCH }?.key
    }

    private fun suppliedRoute(player: Player, altar: Altar): Route {
        val routes = RuneRunningCoordinator.routesFor(altar)
        val carriedNotes = routes.associateWith { route ->
            itemDef(route.essenceId).notedId.orElse(-1).takeIf { it >= 0 }
                ?.let { player.inventory.computeAmountForId(it) } ?: 0
        }
        carriedNotes.entries.firstOrNull { it.value >= BATCH }?.let { return it.key }
        return routes.firstOrNull { route ->
            val id = route.essenceId
            carriedNotes.getValue(route).toLong() +
                player.inventory.computeAmountForId(id) + player.bank.computeAmountForId(id) >= BATCH
        } ?: routes.first()
    }

    private fun tradeResponder(bot: Bot, player: Player): Boolean =
        TradeBotScript.reactiveReady(bot, player) &&
                !bot.scriptStack.containsActive(RuneRunnerBotScript::class.java) &&
                !bot.scriptStack.containsActive(RuneCrafterBotScript::class.java) &&
                !bot.scriptStack.containsActive(RuneRunningWaitBotScript::class.java)

    private fun canExchangeMessages(bot: Bot, player: Player): Boolean =
        BotDirectedNotices.canContact(bot, player) && when (bot.privacyOptions.privateChat) {
            PrivacyMode.OFF -> false
            PrivacyMode.FRIENDS -> player.usernameHash in bot.friends
            else -> true
        }

    fun reply(player: Player, recipient: Player, text: String) {
        val script = byBot[recipient.usernameHash] ?: return
        if (script.bot === recipient && script.playerHash == player.usernameHash) script.reply(text)
    }

    fun allowsTrade(bot: Player, other: Player): Boolean {
        val script = byBot[bot.usernameHash] ?: return true
        return script.bot !== bot || script.allowsTradeWith(other)
    }

    fun observeTrade(owner: Player, offer: OfferTradeInterface) {
        val script = byBot[owner.usernameHash] ?: return
        if (script.bot !== owner || script.playerHash != offer.other.usernameHash) return
        offer.onDecline { if (it === offer.other) script.playerDeclinedTrade() }
    }

    fun handlesTradeRequests(bot: Bot): Boolean = byBot[bot.usernameHash]?.bot === bot

    fun penalize(script: PlayerRuneRunnerBotScript) {
        cooldowns.put(script.bot.usernameHash to script.playerHash, Unit)
    }

    fun release(script: PlayerRuneRunnerBotScript) {
        byBot.remove(script.bot.usernameHash, script)
    }
}
