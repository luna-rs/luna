package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.DynamicBotScript
import game.content.familyCrest.FamilyCrestQuest
import game.content.familyCrest.FitzharmonDialogue
import game.content.questRewards.FamilyCrest
import game.content.questRewards.FamilyCrest.Son
import game.content.questRewards.QuestRewards
import game.content.quests.QuestGates
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/**
 * Claims and enchants the public Fitzharmon gauntlets through the normal NPC services.
 *
 * @author lare96
 */
internal class FitzharmonGauntletsBotScript private constructor(bot: Bot) : DynamicBotScript(bot) {
    companion object {
        private val steel = Item(FamilyCrest.STEEL_GAUNTLETS)
        private var Bot.gauntletsRetryAt by Attr.long().persist("fitzharmon_gauntlets_bot_retry_at")

        fun select(bot: Bot): FitzharmonGauntletsBotScript? {
            if (!live(bot) || !ActionSafety.NON_COMBAT.allows(bot) || bot.overlays.hasWindow() ||
                System.currentTimeMillis() < bot.gauntletsRetryAt) return null
            val son = FamilyCrestBotScript.preferredEnchantment(bot)
            if (!wantsGauntlets(bot, son) || !bot.inventory.hasSpaceFor(steel) && !bot.inventory.contains(steel)) {
                return null
            }
            return if (ownsSteel(bot) || bot.position.isWithinDistance(FamilyCrest.dimintheisPosition, 48))
                FitzharmonGauntletsBotScript(bot) else null
        }

        fun needsEnchanting(bot: Bot): Boolean =
            ownsSteel(bot) && wantsGauntlets(bot, FamilyCrestBotScript.preferredEnchantment(bot))

        private fun live(bot: Bot) = bot.state == EntityState.ACTIVE && bot.isAlive &&
            bot.controllers.primary.javaClass == PlayerController::class.java

        private fun ownsSteel(bot: Bot) = QuestRewards.owns(bot, steel.id)

        private fun wantsGauntlets(bot: Bot, son: Son): Boolean = !FamilyCrest.hasChosenEnchantment(bot) &&
            !QuestRewards.owns(bot, son.gauntlets) && QuestGates.canEquip(bot, steel.id, false) &&
            QuestGates.canEquip(bot, son.gauntlets, false)

        private fun allowed(bot: Bot, son: Son) = live(bot) && wantsGauntlets(bot, son)

        suspend fun enchant(bot: Bot, son: Son = FamilyCrestBotScript.preferredEnchantment(bot)): Boolean {
            if (!allowed(bot, son) || !carrySteel(bot, son)) return false
            val speech = son.ask.toSet() + son.ask.joinToString(" ")
            return talk(bot, son, son.npc, son.position, son.accept, speech) {
                bot.inventory.contains(son.gauntlets)
            }
        }

        private suspend fun carrySteel(bot: Bot, son: Son): Boolean {
            if (bot.inventory.contains(steel)) return true
            if (!bot.inventory.hasSpaceFor(steel)) return false
            val handler = bot.actionHandler
            if (bot.equipment.contains(steel)) return handler.equipment.unequip(Equipment.HANDS)
            if (!bot.bank.contains(steel)) return false
            val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
            if (!handler.banking.open(bank) { allowed(bot, son) }) return false
            return try {
                handler.banking.withdrawUnnoted(Item(steel.id)) { allowed(bot, son) }
            } finally {
                if (bot.bank.isOpen) bot.overlays.closeWindows()
            }
        }

        private suspend fun talk(bot: Bot, son: Son, npcId: Int, position: Position, option: String,
                                 playerSpeech: Set<String> = emptySet(), done: () -> Boolean): Boolean {
            val handler = bot.actionHandler
            val speaker = bot.world.locator.findNpcs(position, 12) {
                it.id == npcId && it.state == EntityState.ACTIVE && it.isAlive
            }.minByOrNull { it.position.computeLongestDistance(position) } ?: return false
            fun canContinue() = live(bot) && (done() || wantsGauntlets(bot, son))
            if (!handler.interactions.approach(speaker, InteractionPolicy.STANDARD_SIZE, timeout = 4.minutes,
                    allowOutOfView = true, canContinue = ::canContinue)) return false
            val options = if (FamilyCrestQuest.stage(bot) == FamilyCrestQuest.COMPLETE) listOf(option)
                else listOf(FitzharmonDialogue.GAUNTLETS, option)
            return BotNpcDialogues.respond(bot, speaker, options, allowed = ::canContinue, completed = done,
                playerSpeech = playerSpeech, advanceSpeech = true) {
                handler.interactions.interactLocally(1, speaker, allowed = ::canContinue)
            } || done()
        }
    }

    override suspend fun run(): Boolean {
        val son = FamilyCrestBotScript.preferredEnchantment(bot)
        if (!allowed(bot, son)) return true
        val done = withTimeoutOrNull(8.minutes) {
            (ownsSteel(bot) || talk(bot, son, FamilyCrest.DIMINTHEIS, FamilyCrest.dimintheisPosition,
                FamilyCrest.ACCEPT_GAUNTLETS) { bot.inventory.contains(steel) }) && enchant(bot, son)
        } == true
        if (!done && live(bot)) {
            bot.gauntletsRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
            bot.log("Fitzharmon gauntlets: could not complete the visit at ${bot.position}.")
        }
        return true
    }
}
