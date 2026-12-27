package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.script.BotScript
import game.content.fightArena.ArenaDialogue
import game.content.fightArena.ArenaFights
import game.content.fightArena.ArenaSupplies
import game.content.fightArena.FightArena as Quest
import io.luna.game.model.Position
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.overlay.StandardInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Follows the Servils through the jail and takes the escape offered after Bouncer.
 *
 * @author lare96
 */
class FightArenaBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private val lady = Position(2566, 3199)
        private val pub = Position(2566, 3140)
        private val guard = Position(2615, 3141)
        private val son = Position(2602, 3154)
        private val general = Position(2606, 3154)
        private val hengrad = Position(2598, 3142)
        private val food = BankFood.Budget(minimumBiteHealing = 5, requiredHealing = 60)
        private var Bot.arenaRetryAt by Attr.long().persist("fight_arena_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            if (Quest.completed(bot) || !ActionSafety.NON_COMBAT.allows(bot) || bot.overlays.hasWindow() ||
                System.currentTimeMillis() < bot.arenaRetryAt) return false
            return Quest.stage(bot) != 0 || bot.position.isWithinDistance(lady, 35) &&
                bot.skill(Skill.ATTACK).staticLevel >= 60 && bot.skill(Skill.DEFENCE).staticLevel >= 50 &&
                bot.skill(Skill.HITPOINTS).staticLevel >= 60 && bot.equipment[3] != null &&
                (bot.inventory.contains(Quest.BREW) || bot.inventory.computeAmountForId(995) +
                    bot.bank.computeAmountForId(995) >= 5)
        }
    }

    /**
     * The saved deadline bounds retries across restarts.
     *
     * @author lare96
     */
    class Data : QuestAttemptData()

    private val actions = QuestBotActions(bot)
    private var objective = "speak to Lady Servil"
    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            var stalls = 0
            while (!Quest.completed(bot) && actions.live() && awaitActionSafety()) {
                val before = Quest.stage(bot)
                if (step(before) || Quest.stage(bot) != before) stalls = 0
                else if (++stalls >= 3) break
                delay(600)
            }
        }
        if (Quest.completed(bot)) {
            bot.overlays.getOverlay(StandardInterface::class.java)?.takeIf {
                it.id == 12140 && it.javaClass.enclosingClass == Quest::class.java
            }?.let { handler.widgets.clickCloseInterface(it) }
        } else {
            failure = "Could not $objective at ${bot.position}, quest stage ${Quest.stage(bot)}."
            bot.log("Fight Arena: $failure")
            bot.arenaRetryAt = System.currentTimeMillis() + 30 * 60_000L
        }
        return true
    }

    private suspend fun step(stage: Int): Boolean {
        objective = when (stage) {
            0 -> "accept Lady Servil's request"
            Quest.STARTED -> "search the armour chest"
            Quest.ARMOURED, Quest.THIRSTY -> "get the keys from the guard"
            Quest.KEYS_GIVEN -> "free Jeremy"
            Quest.OGRE_DEAD -> "speak to Jeremy after saving Justin"
            Quest.JAILED -> "return from jail and defeat the scorpion"
            Quest.BOUNCER_DEAD -> "secure the Servils' release"
            Quest.FREE, Quest.GENERAL_DEAD -> "return to Lady Servil"
            else -> "win the arena fight"
        }
        return when (stage) {
            0 -> supplies() && actions.talk(Quest.LADY, lady, ArenaDialogue.HELP) { Quest.stage(bot) > 0 }
            Quest.STARTED -> search()
            Quest.ARMOURED -> disguise() && actions.talk(Quest.GUARD, guard) { Quest.stage(bot) > stage }
            Quest.THIRSTY -> disguise() && brew() && actions.talk(Quest.GUARD, guard, ArenaSupplies.DRINK) {
                Quest.stage(bot) > stage
            }
            Quest.KEYS_GIVEN -> rescue()
            Quest.RESCUED, Quest.JAILED, Quest.SCORPION_DEAD -> fight(stage)
            Quest.OGRE_DEAD -> arena() && actions.talk(Quest.SON, son, additionalSpeakers = setOf(Quest.GENERAL)) {
                Quest.stage(bot) > stage
            }
            Quest.BOUNCER_DEAD -> arena() && actions.talk(Quest.GENERAL, general, ArenaDialogue.RELEASE, ArenaDialogue.LEAVE) {
                Quest.stage(bot) == Quest.FREE && !bot.overlays.hasWindow()
            }
            Quest.FREE, Quest.GENERAL_DEAD -> actions.talk(Quest.LADY, lady) { Quest.completed(bot) }
            else -> false
        }
    }

    private suspend fun supplies(): Boolean {
        if (actions.has(995, 5) || actions.has(Quest.BREW)) return true
        if (bot.bank.computeAmountForId(995) + bot.inventory.computeAmountForId(995) < 5) return false
        return BankFetch.fetch(bot, BankFetch.Route.Nearest(attempts = 1), allowed = actions::live) {
            take(995, 5)
            healing(food)
        }.fetched
    }

    private suspend fun search(): Boolean {
        val chest = ArenaSupplies.chest
        if (actions.objectAt(Quest.CHEST, chest) != null &&
            (!actions.click(Quest.CHEST, chest) || !actions.await { actions.objectAt(Quest.OPEN_CHEST, chest) != null })) return false
        return actions.click(Quest.OPEN_CHEST, chest) && actions.await {
            listOf(Quest.HELMET, Quest.ARMOUR).all { bot.equipment.contains(it) || actions.has(it) }
        }
    }

    private suspend fun disguise(): Boolean {
        for (id in listOf(Quest.HELMET, Quest.ARMOUR)) {
            if (bot.equipment.contains(id)) continue
            if (!actions.has(id) && !search()) return false
            if (!handler.equipment.equip(id) || !actions.await { bot.equipment.contains(id) }) return false
        }
        return true
    }

    private suspend fun brew(): Boolean = actions.has(Quest.BREW) || supplies() &&
        actions.talk(Quest.BARMAN, pub, ArenaSupplies.BUY) { actions.has(Quest.BREW) }

    private suspend fun rescue(): Boolean {
        if (!actions.has(Quest.KEYS) && !(disguise() && actions.talk(Quest.GUARD, guard) { actions.has(Quest.KEYS) })) return false
        val gate = actions.objectAt(Quest.CELL, ArenaSupplies.cell) ?: return false
        return handler.inventory.useItem(Quest.KEYS).onObject(gate, actions::live) &&
            actions.await { Quest.stage(bot) == Quest.RESCUED }
    }

    private suspend fun arena(): Boolean = ArenaFights.inside(bot) || actions.walk(Position(2604, 3152), 1)

    private suspend fun fight(stage: Int): Boolean {
        if (stage == Quest.JAILED && ArenaFights.current(bot) == null) {
            if (!actions.talk(Quest.HENGRAD, hengrad) { ArenaFights.inside(bot) }) return false
        } else if (!arena()) return false
        if (!actions.await(4_000L) { ArenaFights.current(bot) != null }) {
            if (!actions.talk(Quest.SON, son) { ArenaFights.current(bot) != null }) return false
        }
        val target = ArenaFights.current(bot) ?: return false
        return actions.fight(target) { Quest.stage(bot) != stage } && actions.await { Quest.stage(bot) != stage }
    }
}
