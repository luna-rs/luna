package engine.player

import io.luna.game.model.mob.bot.Bot
import api.bot.zone.SubZone
import api.bot.zone.Zone
import api.predef.*
import api.predef.ext.*
import engine.combat.prayer.CombatPrayer
import engine.player.punishment.PunishmentHandler
import engine.trade.claimTradeRefund
import game.content.partyRoom.dropParty.DropPartyOption.depositItems
import io.luna.Luna
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.item.RefreshListener.PlayerRefreshListener
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.varp.Varp
import io.luna.net.msg.out.SkillUpdateMessageWriter
import io.luna.net.msg.out.UpdatePrivacyOptionMessageWriter
import io.luna.net.msg.out.UpdateRunEnergyMessageWriter

/**
 * Final initialization of the player before gameplay.
 */
on(LoginEvent::class, EventPriority.HIGH) {
    plr.tabs.resetAll()

    plr.contextMenu.show(OPTION_FOLLOW)
    plr.contextMenu.show(OPTION_TRADE)

    plr.depositItems.setListeners(PlayerRefreshListener(plr, "You can only deposit 8 items at a time."))

    claimTradeRefund(plr, atBank = false)
    plr.inventory.updatePrimaryWidget(plr)
    plr.equipment.updatePrimaryWidget(plr)

    plr.queue(UpdateRunEnergyMessageWriter())
    plr.queue(UpdatePrivacyOptionMessageWriter())
    gameService.sendSystemUpdate(plr)

    plr.skills.forEach { plr.queue(SkillUpdateMessageWriter(it.id)) }
    CombatPrayer.VALUES.forEach { plr.sendVarp(Varp(it.varp, 0)) }
    plr.combat.specialBar.startRestoration()

    plr.sendMessage("Welcome to Luna.")
    PunishmentHandler.notifyIfMuted(plr)
    plr.walking.isRunning = plr.varpManager.getValue(PersistentVarp.RUNNING) == 1
    if (Luna.settings().game().betaMode()) {
        plr.sendMessage("Server currently running in ${Luna.settings().game().runtimeMode()} mode.")
    }
    plr.tolerance.ensureDefaults()
    plr.status.load()
    if(plr is Bot) {
        val bot = plr as Bot
        bot.preferences.rebalanceWantedItems()
        Zone.updateZone(bot)

        // TODO Make more efficient, only update local subzones when the region changes, only update
        SubZone.updateLocalSubZones(bot, bot.position.regionId)
        SubZone.updateSubZone(bot)
    }
}

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.EQUIPMENT }.then {
    plr.equipment.loadBonuses()
}
