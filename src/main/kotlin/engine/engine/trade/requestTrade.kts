package engine.trade

import api.bot.action.trading.BotTradeManager.tradeRequests
import api.predef.*
import game.bot.scripts.PlayerRuneRunning
import game.bot.scripts.trading.TradeBotScript
import game.player.Messages
import io.luna.game.event.impl.PlayerClickEvent.PlayerFourthClickEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.interact.InteractionPolicy

/**
 * Request to trade with another [Player].
 */
on(PlayerFourthClickEvent::class, InteractionPolicy.STANDARD_SIZE_BIF)
    .filter { plr.contextMenu.contains(OPTION_TRADE) }
    .then {
        when {
            plr.isEventBot || targetPlr.isEventBot -> plr.sendMessage("Event bots cannot trade.")
            !PlayerRuneRunning.allowsTrade(plr, targetPlr) || !PlayerRuneRunning.allowsTrade(targetPlr, plr) ->
                plr.sendMessage(Messages.busy(targetPlr))
            !targetPlr.canStartTrade() -> plr.sendMessage(Messages.busy(targetPlr))
            !plr.canStartTrade() -> plr.sendMessage(Messages.busy())
            // The target can move between reaching them and running this listener.
            plr.position == targetPlr.position ||
                    !plr.world.collisionManager.reached(plr, targetPlr, InteractionPolicy.STANDARD_SIZE) ->
                plr.sendMessage("You need to stand next to ${targetPlr.username} to trade.")
            else -> {
                val targetBot = targetPlr as? Bot
                if ((targetBot?.scriptStack?.current() as? TradeBotScript)?.refuseHumanTradeRequest(plr) == true) return@then
                plr.sendMessage("Sending trade offer...")
                if (targetBot != null && !PlayerRuneRunning.handlesTradeRequests(targetBot)) {
                    targetBot.tradeRequests.addRequest(plr)
                }
                if (plr.index == targetPlr.tradingWith) {
                    // They've both requested each other, open offer screen.
                    plr.walking.clear()
                    targetPlr.walking.clear()

                    val offer = OfferTradeInterface(targetPlr)
                    val targetOffer = OfferTradeInterface(plr)
                    PlayerRuneRunning.observeTrade(plr, offer)
                    PlayerRuneRunning.observeTrade(targetPlr, targetOffer)
                    plr.overlays.open(offer)
                    targetPlr.overlays.open(targetOffer)

                    plr.interact(targetPlr)
                    targetPlr.interact(plr)

                    plr.tradingWith = -1
                    targetPlr.tradingWith = -1
                } else {
                    // Send trade request, wait for response.
                    plr.interact(targetPlr)
                    targetPlr.sendMessage("${plr.username}:tradereq:")
                    plr.tradingWith = targetPlr.index
                }
            }
        }
    }
