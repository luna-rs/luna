package game.bot.scripts

import api.bot.action.trading.BotMarketplace
import api.bot.isRealBot
import api.bot.script.BotScript
import api.bot.script.BotScript.ActionSafety
import api.bot.script.InventoryBotScript
import api.bot.skill.SkillingBotScript
import api.bot.social.BotConversations
import api.bot.social.BotDirectedNotices
import api.bot.social.BotSocialInteractions
import api.predef.itemDef
import com.google.common.cache.CacheBuilder
import engine.bot.coordinator.RuneRunningCoordinator
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.MAX_RUNNERS
import engine.bot.coordinator.RuneRunningCoordinator.Route
import engine.bot.speech.BotChatHandler
import engine.bot.speech.BotChatMessage
import engine.controllers.Controllers.inWilderness
import engine.trade.ConfirmTradeInterface
import engine.trade.OfferTradeInterface
import engine.trade.tradingWith
import game.bot.scripts.combat.PkBotScript
import game.bot.scripts.skills.AgilityBotScript
import game.bot.scripts.skills.RoguesDenBotScript
import game.bot.scripts.skills.SkullballBotScript
import game.bot.scripts.trading.BuyFromStoreBotScript
import game.bot.scripts.trading.SellToStoreBotScript
import game.bot.scripts.trading.TradeBotScript
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.task.Task
import java.util.concurrent.TimeUnit

/**
 * Reserves player-hired runners and routes replies to their individual offers on the game thread.
 *
 * @author lare96
 */
internal object PlayerRuneRunning : BotChatHandler {
    private const val MINIMUM_ESSENCE = 350
    private const val COMBAT_LIMIT = 60

    private val byBot = HashMap<Long, PlayerRuneRunnerBotScript>()
    private val cooldowns = CacheBuilder.newBuilder().expireAfterWrite(15, TimeUnit.MINUTES)
        .build<Pair<Long, Long>, Unit>()
    private val unavailableNotices = CacheBuilder.newBuilder().expireAfterWrite(30, TimeUnit.SECONDS)
        .maximumSize(4_096).build<Pair<Long, Altar>, Unit>()

    override fun handle(message: BotChatMessage): Boolean {
        val player = message.speaker
        if (player.isBot) {
            if (!player.isRealBot()) return false
            val altar = PlayerRuneRunningTerms.parse(message.text) ?: return false
            if (!canEmploy(player)) return false
            val market = BotMarketplace.entries.firstOrNull { it.contains(player.position) } ?: return false
            return message.hearers.any { runner ->
                market.contains(runner.position) && busyActivity(runner) == null &&
                    RuneRunningCoordinator.hireDirect(player, runner, altar, repeatEmployer = false)
            }
        }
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

        reserve(script)
        return true
    }

    private fun reserve(script: PlayerRuneRunnerBotScript) {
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

    private fun canExchangeMessages(bot: Bot, player: Player, allowBotRecipient: Boolean = false): Boolean =
        BotDirectedNotices.canContact(bot, player, allowBotRecipient) && when (bot.privacyOptions.privateChat) {
            PrivacyMode.OFF -> false
            PrivacyMode.FRIENDS -> player.usernameHash in bot.friends
            else -> true
        }

    fun reply(player: Player, recipient: Player, text: String) {
        val bot = recipient as? Bot ?: return
        if (!bot.isRealBot() || bot.isTemporary || bot.isConnectedPlayer || bot.isEventBot) return

        val hire = byBot[bot.usernameHash]?.takeIf { it.bot === bot }
        if (hire != null && hire.playerHash == player.usernameHash && hire.reply(text)) return
        if (PlayerRuneRunningTerms.isStatusQuestion(text)) {
            RuneRunningCoordinator.activeRunnerFor(bot, player)?.let {
                BotDirectedNotices.privateMessage(bot, player, it.statusMessage(), allowBotRecipient = true)
            }
            return
        }

        if (bot.isMuted || !canExchangeMessages(bot, player, allowBotRecipient = true)) return
        val memory = bot.preferences.runeRunning
        if (!memory.isRepeatEmployer(player.username)) return
        val implied = Altar.entries.firstOrNull { PlayerRuneRunningTerms.atAltar(it, player.position) }
            ?: memory.lastPaidAltar(player.username)
        val altar = PlayerRuneRunningTerms.parseRehire(text, implied) ?: return

        fun pm(message: String) = BotDirectedNotices.privateMessage(bot, player, message, allowBotRecipient = true)
        val busy = busyActivity(bot)
        when {
            busy != null -> pm("I can't right now, I'm $busy. Maybe later.")
            !BotDirectedNotices.acceptsTradingRequests(player) -> pm("Turn on Trade requests to hire me.")
            byBot.values.count { it.playerHash == player.usernameHash } >= MAX_RUNNERS ->
                pm("You already have $MAX_RUNNERS rune runner offers or hires.")
            !RuneRunningCoordinator.runnerAvailable(bot, altar) -> pm("I can't run right now. Maybe later.")
            RuneRunningCoordinator.owned(bot, RuneRunningCoordinator.COINS) < RuneRunningCoordinator.fare(altar) ->
                pm("I don't have enough coins for the trip right now. Maybe later.")
            else -> {
                // A direct PM can only be answered while the employer accepts the runner's private messages.
                if (player.privacyOptions.privateChat == PrivacyMode.OFF ||
                    player.privacyOptions.privateChat == PrivacyMode.FRIENDS && bot.usernameHash !in player.friends) return
                if (player.isRealBot()) {
                    if (canEmploy(player) && RuneRunningCoordinator.hireDirect(player, bot, altar, repeatEmployer = true)) {
                        pm(PlayerRuneRunningTerms.hireQuote(altar, playerSuppliesEssence = false))
                    } else {
                        pm("I can't run right now. Maybe later.")
                    }
                    return
                }
                val route = stockedRoute(bot, altar)
                val script = PlayerRuneRunnerBotScript(bot, player, route ?: suppliedRoute(player, altar),
                    playerSuppliesEssence = route == null)
                reserve(script)
            }
        }
    }

    private fun canEmploy(bot: Bot): Boolean =
        !bot.isTemporary && !bot.isConnectedPlayer && !bot.isEventBot &&
            (bot.scriptStack.current() is RuneCrafterBotScript || busyActivity(bot) == null)

    private fun busyActivity(bot: Bot): String? {
        val current = bot.scriptStack.current()
        val stack = bot.scriptStack.scripts.filter { it === current || it.isRunning() || it.isPaused() }
        if (byBot[bot.usernameHash]?.bot === bot || stack.any { it is PlayerRuneRunnerBotScript || it is RuneRunnerBotScript })
            return "running runes for someone"
        if (stack.any { it is RuneCrafterBotScript }) return "crafting runes with my runners"
        if (stack.any { it is RuneRunningWaitBotScript }) return "looking for a rune running job"
        if (stack.any { it is PkBotScript } || bot.inWilderness() && bot.combat.inCombat()) return "PKing"
        stack.firstNotNullOfOrNull(::committedActivity)?.let { return it }
        if (current != null && bot.memory.diary.openActivity() == BotActivity.MINIGAMES.name) return "playing a minigame"
        if (bot.inWilderness()) return "in the Wilderness"
        if (bot.client.isPendingLogout || current is LogoutBotScript) return "logging out"
        if (bot.controllers.primary.javaClass != PlayerController::class.java) return "in the middle of another activity"
        if (bot.combat.inCombat()) return "fighting"
        if (bot.tradingWith != -1 || bot.overlays.has(OfferTradeInterface::class.java) ||
            bot.overlays.has(ConfirmTradeInterface::class.java)) return "in a trade"

        val activity = when {
            bot.bank.isOpen || current is BankCleanupBotScript || current is BankRecoveryWaitBotScript -> "banking"
            current is TradeBotScript || current is BuyFromStoreBotScript || current is SellToStoreBotScript -> "merching"
            current is InventoryBotScript || current is SkillingBotScript<*> || current is AgilityBotScript ||
                current is NpcCombatScript -> "training"
            current == null || current.javaClass == IdleBotScript::class.java -> null
            else -> return "in the middle of another activity"
        }
        if (!ActionSafety.NON_COMBAT.allows(bot) || bot.combat.target != null ||
            bot.reflex.activeReflex != null || BotSocialInteractions.engaged(bot) || BotConversations.engaged(bot) ||
            bot.overlays.hasWindow() && !bot.bank.isOpen)
            return if (bot.bank.isOpen) "banking" else activity ?: "in the middle of something"
        return null
    }

    private fun committedActivity(script: BotScript): String? = when (script) {
        is CastleWarsBotScript -> "playing Castle Wars"
        is PestControlBotScript -> "playing Pest Control"
        is FightCaveBotScript -> "doing the Fight Cave"
        is FightPitBotScript -> "in the Fight Pits"
        is BarrowsBotScript -> "doing Barrows"
        is FishingTrawlerBotScript -> "doing Fishing Trawler"
        is GamesRoomBotScript -> "playing in the Games Room"
        is MageArenaBotScript -> "doing the Mage Arena"
        is MageTrainingArenaBotScript -> "in the Mage Training Arena"
        is DuelArenaBotScript -> "dueling"
        is GnomeBallBotScript -> "playing Gnome Ball"
        is BrimhavenArenaBotScript -> "in the Agility Arena"
        is ChampionsChallengeBotScript -> "doing the Champions' Challenge"
        is BlastFurnaceBotScript -> "at the Blast Furnace"
        is FitzharmonGauntletsBotScript -> "getting my gauntlets enchanted"
        is RoguesDenBotScript -> "in the Rogues' Den"
        is SkullballBotScript -> "playing Skullball"
        is TearsOfGuthixBotScript -> "doing Tears of Guthix"
        is RangingGuildBotScript -> "at the Ranging Guild"
        is DropPartyBotScript, is DepositPartyRoomItemBotScript -> "at the Party Room"
        else -> null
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
