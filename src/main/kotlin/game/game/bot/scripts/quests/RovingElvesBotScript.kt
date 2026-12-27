package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.eating.PvmEating
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.quest.QuestAttempt
import api.bot.zone.SubZone
import api.predef.agility
import api.predef.attack
import api.predef.defence
import api.predef.hitpoints
import api.predef.ranged
import api.predef.strength
import game.bot.scripts.WaterfallRoute
import game.content.rovingElves.ElvenDialogue
import game.content.rovingElves.RovingElves as Quest
import game.content.tirannwn.CrystalElves.ISLWYN
import game.content.waterfallQuest.GlarialsTomb
import game.content.waterfallQuest.WaterfallQuest as Falls
import game.item.teleport.TeleportCrystal.ELUNED_ISAFDAR
import game.skill.agility.IsafdarForest
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.overlay.StandardInterface
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Follows the consecration seed through normal dialogue, unarmed combat and the two Waterfall dungeons.
 *
 * @author lare96
 */
class RovingElvesBotScript(bot: Bot, private val data: Data = Data()) : WaterfallRoute(bot) {
    companion object {
        private var Bot.retryAt by Attr.long().persist("roving_elves_bot_retry_at")
        private val supplies = BankFood.Budget(minimumBiteHealing = 6, requiredHealing = 216)
        private val clearing = SubZone.ELUNED_CLEARING.inside
        private val guardian = Position(2541, 9845)

        fun eligible(bot: Bot): Boolean {
            if (System.currentTimeMillis() < bot.retryAt || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.controllers.primary.javaClass != PlayerController::class.java) return false
            return when (Quest.stage(bot)) {
                0 -> Quest.canStart(bot) && bot.agility.staticLevel >= IsafdarForest.REQUIRED_LEVEL &&
                    bot.hitpoints.staticLevel >= 50 && bot.attack.staticLevel >= 45 && bot.strength.staticLevel >= 50 &&
                    BankFood.availableHealing(BankFood.stock(bot.inventory, bot.bank), supplies) >= supplies.requiredHealing
                Quest.ACCEPTED, Quest.HUNT, Quest.PLANTED -> true
                else -> false
            }
        }
    }

    /**
     * Keeps the attempt deadline across script saves. The varp and actual seed determine the next journey.
     *
     * @author lare96
     */
    class Data : QuestAttemptData(45 * 60_000L)

    private val actions = QuestBotActions(bot)
    private val eating = PvmEating(bot)

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override val ignoredLoot = setOf(Quest.ENCHANTED, Falls.DUNGEON_KEY)
    override fun snapshot() = data

    override suspend fun run(): Boolean {
        val attempt = QuestAttempt(bot, "Roving Elves", { data.deadline }, 30.minutes, { bot.retryAt = it },
            { Quest.stage(bot) }, { Quest.stage(bot) != Quest.COMPLETE })
        attempt.run pass@{
            while (live() && Quest.stage(bot) != Quest.COMPLETE) {
                val stage = Quest.stage(bot)
                val label = when (stage) {
                    0 -> "offer to help Islwyn"
                    Quest.ACCEPTED -> "learn Eluned's burial rite"
                    Quest.HUNT -> when {
                        Quest.owns(bot, Quest.ENCHANTED) -> "plant the seed under Baxtorian Falls"
                        Quest.owns(bot, Quest.SEED) -> "have Eluned enchant the seed"
                        else -> "recover the seed from Glarial's guardian"
                    }
                    Quest.PLANTED -> "claim Islwyn's reward"
                    else -> return@pass false
                }
                if (!attempt.step(label, 2, 2.seconds, ::live) {
                        awaitActionSafety() && (Quest.stage(bot) != stage || advance(stage))
                    }) return@pass false
                delay(600)
            }
            Quest.stage(bot) == Quest.COMPLETE
        }
        bot.overlays.getOverlay(StandardInterface::class.java)?.takeIf {
            it.id == 12140 && it.javaClass.enclosingClass == Quest::class.java
        }?.let { handler.widgets.clickCloseInterface(it) }
        return true
    }

    private suspend fun advance(stage: Int): Boolean = when (stage) {
        0 -> Quest.canStart(bot) && forest() &&
            actions.talk(ISLWYN, clearing, ElvenDialogue.CONFESS, ElvenDialogue.HELP,
                playerSpeech = setOf("I took them under the falls, to Baxtorian's home.")) {
                Quest.stage(bot) == Quest.ACCEPTED
            }
        Quest.ACCEPTED -> forest() && actions.talk(ELUNED_ISAFDAR, clearing) { Quest.stage(bot) == Quest.HUNT }
        Quest.HUNT -> when {
            Quest.owns(bot, Quest.ENCHANTED) -> plant()
            Quest.owns(bot, Quest.SEED) -> retrieve(Quest.SEED) && forest() &&
                actions.talk(ELUNED_ISAFDAR, clearing) { has(Quest.ENCHANTED) }
            else -> hunt()
        }
        Quest.PLANTED -> claim()
        else -> false
    }

    private suspend fun forest() = surface() && (bot.position.isWithinDistance(clearing, 8) || actions.walk(clearing, 4))

    private suspend fun retrieve(id: Int): Boolean = has(id) || surface() && BankFetch.fetch(bot, allowed = ::live) {
        take(id)
        makeRoom()
    }.fetched

    private suspend fun hunt(): Boolean {
        if (!inTomb()) {
            if (!surface()) return false
            val needsBank = bot.inventory.any { it != null && GlarialsTomb.banned(it.id) } ||
                bot.equipment.any { it != null } || BankFood.carriedHealing(bot, supplies) < supplies.requiredHealing
            if (needsBank && !BankFetch.fetch(bot, allowed = ::live) {
                    takeOffAll()
                    bankRest()
                    healing(supplies)
                }.fetched) return false
            if (!enterTomb()) return false
        }
        if (has(Quest.SEED) || actions.loot(Quest.SEED, bot.position)) return true
        if (bot.inventory.computeRemainingSize() == 0 && !handler.inventory.eatAnyFood()) return false
        val giant = actions.npc(Quest.GUARDIAN, guardian) ?: return false
        // Keep the fight and its death drop in one attempt, even when a food reflex would normally pre-empt us.
        try {
            actions.fight(giant, timeoutMillis = 4.minutes.inWholeMilliseconds) {
                eating.attend()
                has(Quest.SEED)
            }
        } finally {
            eating.stopAttending()
        }
        return has(Quest.SEED) || actions.loot(Quest.SEED, giant.position, wait = 8_000)
    }

    private suspend fun plant(): Boolean {
        if (!inWaterfall()) {
            if (!retrieve(Quest.ENCHANTED)) return false
            if (!has(Quest.SPADE) && !handler.shop.obtainWantedItem(Quest.SPADE)) return false
            if (!enterWaterfall()) return false
        }
        if (!has(Quest.SPADE) || !has(Quest.ENCHANTED)) return surface()
        if (!inRaisedRoom() && !openPuzzleDoor(::inRaisedRoom)) return false
        return use(Quest.ENCHANTED, Falls.CHALICE, Falls.raisedChalice) { Quest.stage(bot) == Quest.PLANTED }
    }

    private suspend fun claim(): Boolean {
        if (!surface()) return false
        if (bot.inventory.computeRemainingSize() == 0 && !BankFetch.depositAll(bot, allowed = ::live).fetched) return false
        val reward = if (bot.ranged.staticLevel >= bot.defence.staticLevel) ElvenDialogue.BOW else ElvenDialogue.SHIELD
        return forest() && actions.talk(ISLWYN, clearing, reward) { Quest.stage(bot) == Quest.COMPLETE }
    }
}
