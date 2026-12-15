package game.bot.scripts

import api.bot.action.trading.BotMarketplace
import api.bot.social.BotDirectedNotices
import com.google.common.cache.CacheBuilder
import engine.bot.coordinator.RuneRunningCoordinator
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.Route
import engine.bot.speech.BotChatHandler
import engine.bot.speech.BotChatMessage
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
    private const val MINIMUM_ESSENCE = 1_000
    const val COMBAT_LIMIT = 40

    private val byBot = HashMap<Long, PlayerRuneRunnerBotScript>()
    private val cooldowns = CacheBuilder.newBuilder().expireAfterWrite(15, TimeUnit.MINUTES)
        .build<Pair<Long, Long>, Unit>()
    private val unavailableNotices = CacheBuilder.newBuilder().expireAfterWrite(30, TimeUnit.SECONDS)
        .maximumSize(4_096).build<Pair<Long, Altar>, Unit>()

    override fun handle(message: BotChatMessage): Boolean {
        val player = message.speaker
        if (player.isBot) return false
        val altar = PlayerRuneRunningTerms.parse(message.text) ?: return false
        val market = BotMarketplace.entries.firstOrNull { it.contains(player.position) } ?: return false
        if (!BotDirectedNotices.acceptsTradingRequests(player)) {
            return unavailable(player, altar, "Turn on Trade requests to hire a rune runner.")
        }
        if (byBot.values.count { it.player.usernameHash == player.usernameHash } >= MAX_RUNNERS) {
            return unavailable(player, altar, "You already have $MAX_RUNNERS rune runner offers or hires.")
        }
        val (runner, route) = message.hearers.firstNotNullOfOrNull { bot ->
            if (bot.combatLevel >= COMBAT_LIMIT || !RuneRunningCoordinator.runnerEligible(bot, altar) ||
                !market.contains(bot.position) || bot.usernameHash in byBot || bot.isMuted ||
                cooldowns.getIfPresent(bot.usernameHash to player.usernameHash) != null ||
                !tradeResponder(bot, player) || !canExchangeMessages(bot, player)) return@firstNotNullOfOrNull null
            stockedRoute(bot, altar)?.let { bot to it }
        } ?: return unavailable(player, altar,
            "@red@No ${altar.name.lowercase().replaceFirstChar { it.uppercaseChar() }} altar runners are available right now.")

        val script = PlayerRuneRunnerBotScript(runner, player, route)
        byBot[runner.usernameHash] = script
        runner.scriptStack.pushHead(script)
        runner.world.schedule(object : Task(1) {
            override fun execute() {
                if (byBot[runner.usernameHash] !== script) {
                    cancel()
                } else if (script.shouldEnd()) {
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

    fun stockedRoute(bot: Bot, altar: Altar): Route? {
        val stock = RuneRunningCoordinator.routesFor(altar).associateWith { RuneRunningCoordinator.ownedEssence(bot, it) }
        if (stock.values.sum() < MINIMUM_ESSENCE) return null
        return stock.maxByOrNull { it.value }?.takeIf { it.value >= BATCH }?.key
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
        if (script.bot === recipient && script.player === player) script.reply(text)
    }

    fun allowsTrade(bot: Player, other: Player): Boolean {
        val script = byBot[bot.usernameHash] ?: return true
        return script.bot !== bot || script.allowsTradeWith(other)
    }

    fun handlesTradeRequests(bot: Bot): Boolean = byBot[bot.usernameHash]?.bot === bot

    fun penalize(script: PlayerRuneRunnerBotScript) {
        cooldowns.put(script.bot.usernameHash to script.player.usernameHash, Unit)
    }

    fun release(script: PlayerRuneRunnerBotScript) {
        byBot.remove(script.bot.usernameHash, script)
    }
}
