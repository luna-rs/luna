package game.bot.scripts.quests

import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.script.QuestBotScript
import api.predef.attack
import api.attr.getValue
import api.attr.setValue
import api.predef.strength
import api.attr.Attr
import game.content.priestInPeril.PriestInPeril as Quest
import game.content.priestInPeril.PriestInPerilDialogue as Story
import game.content.priestInPeril.SalveMonument
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.overlay.StandardInterface
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Completes Priest in Peril using the native Paterdomus interactions and saved quest stages.
 *
 * @author lare96
 */
class PriestInPerilBotScript(bot: Bot, private val data: PriestInPerilData = PriestInPerilData()) :
    QuestBotScript(bot) {
    companion object {
        private val palace = Position(3222, 3476)
        private val door = Position(3408, 3489)
        private val guardian = Position(3405, 9902)
        private val monk = Position(3411, 3489)
        private val cell = Position(3415, 3489, 2)
        private val trapped = Position(3417, 3489, 2)
        private val coffin = Position(3413, 3486, 2)
        private val well = Position(3423, 9890)
        private val drezel = Position(3440, 9895)
        private val monuments = listOf(Position(3416, 9890), Position(3423, 9895), Position(3428, 9890),
            Position(3423, 9884), Position(3427, 9894), Position(3427, 9885), Position(3418, 9894))
        private var Bot.priestInPerilRetryAt by Attr.long().persist("priest_in_peril_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.WARNED || bot.state != EntityState.ACTIVE ||
                !ActionSafety.NON_COMBAT.allows(bot) || bot.controllers.primary.javaClass != PlayerController::class.java ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.priestInPerilRetryAt) return false
            return stage > 0 || bot.position.isWithinDistance(palace, 32) &&
                bot.attack.staticLevel >= 20 && bot.strength.staticLevel >= 20 &&
                Quest.owns(bot, Quest.BUCKET) && essenceOwned(bot) >= 50
        }

        private fun essenceOwned(bot: Bot): Long =
            bot.inventory.computeAmountForId(Quest.ESSENCE).toLong() + bot.bank.computeAmountForId(Quest.ESSENCE)
    }

    /**
     * Stores the attempt deadline. Native quest state determines the step on resume.
     *
     * @author lare96
     */
    class PriestInPerilData : QuestAttemptData(45 * 60_000L)

    private val actions = QuestBotActions(bot)
    override val questName = "Priest in Peril"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 15.minutes
    override val startObjective = "speak to King Roald"
    override val keepsObjective = true

    /**
     * A pass started after the deadline still runs until it first waits.
     */
    override val minimumAttemptTime = 1.milliseconds

    override fun questStage() = stage()

    override fun questComplete() = stage() >= Quest.WARNED

    override fun setRetryAt(timestamp: Long) {
        bot.priestInPerilRetryAt = timestamp
    }

    override fun snapshot() = data

    override suspend fun executeQuest(): Boolean {
        val previousReflex = bot.reflex.isDisableCombatReflex
        bot.reflex.isDisableCombatReflex = true
        try {
            var failures = 0
            while (stage() < Quest.WARNED && actions.live()) {
                if (step()) failures = 0 else if (++failures >= 3) break
                delay(600)
            }
            return stage() >= Quest.WARNED
        } finally {
            bot.reflex.isDisableCombatReflex = previousReflex
        }
    }

    private fun stage() = Quest.stage(bot)

    private suspend fun step(): Boolean {
        return when (val current = stage()) {
            0 -> {
                objective = "accept King Roald's request"
                actions.talk(Quest.ROALD, palace, Story.ACCEPT) { stage() >= Quest.STARTED }
            }
            Quest.STARTED -> {
                objective = "knock at Paterdomus and speak to the voice inside"
                actions.walk(door, 0) && BotNpcDialogues.respondToText(bot, Story.KNOCK, listOf(Story.SENT_BY_ROALD, Story.ACCEPT),
                    setOf("After some whispering, someone claims to be Drezel.", Story.DOG_REQUEST),
                    completed = { stage() >= Quest.AGREED }, allowed = actions::live) {
                    actions.click(3489, door, 2)
                }
            }
            Quest.AGREED -> {
                objective = "defeat the temple guardian"
                actions.fight(Quest.GUARDIAN, guardian) { stage() >= Quest.DOG_KILLED } &&
                    actions.await { stage() >= Quest.DOG_KILLED }
            }
            Quest.DOG_KILLED -> {
                objective = "report to King Roald"
                actions.talk(Quest.ROALD, palace, playerSpeech = setOf(Story.REPORT)) { stage() >= Quest.RETURN_TO_TEMPLE }
            }
            Quest.RETURN_TO_TEMPLE -> {
                objective = "find Drezel and offer to rescue him"
                if (!actions.walk(cell, 1)) false
                else {
                    val speaker = actions.npc(Quest.TRAPPED_DREZEL, trapped) ?: return false
                    BotNpcDialogues.respond(bot, speaker, listOf(Story.HEAR_STORY, Story.HELP_DREZEL),
                        allowed = actions::live, advanceSpeech = true, completed = { stage() >= Quest.FIND_KEY }) {
                        actions.click(Quest.CELL, cell, 2)
                    }
                }
            }
            Quest.FIND_KEY -> findKey()
            Quest.UNLOCKED -> getBlessedWater()
            Quest.COFFIN_SEALED -> {
                objective = "help Drezel leave the cell"
                actions.talk(Quest.TRAPPED_DREZEL, trapped) { stage() >= Quest.MEET_DREZEL }
            }
            Quest.MEET_DREZEL -> {
                objective = "meet Drezel in the mausoleum"
                actions.talk(Quest.DREZEL, drezel) { stage() >= Quest.ESSENCE_START }
            }
            in Quest.ESSENCE_START until Quest.COMPLETE -> {
                objective = "deliver the remaining rune essence"
                if (!actions.has(Quest.ESSENCE) && !bankEssence(Quest.COMPLETE - current)) false
                else offer(Quest.ESSENCE, Quest.DREZEL, drezel) { stage() > current }
            }
            Quest.COMPLETE -> {
                objective = "hear Drezel's warning about Morytania"
                val reward = rewardScroll()
                if (reward != null && !handler.widgets.clickCloseInterface(reward)) false
                else actions.talk(Quest.DREZEL, drezel) { stage() >= Quest.WARNED }
            }
            else -> false
        }
    }

    /**
     * This quest's reward scroll, if it is the open window. Most quests share the scroll's id, so it must also be the
     * window the Priest in Peril content built.
     */
    private fun rewardScroll() = bot.overlays.getOverlay(StandardInterface::class.java)?.takeIf {
        it.id == Quest.REWARD_INTERFACE && it.javaClass.enclosingClass == Quest::class.java
    }

    private suspend fun findKey(): Boolean {
        if (actions.has(Quest.IRON_KEY)) {
            objective = "unlock Drezel's cell"
            return use(Quest.IRON_KEY, Quest.CELL, cell) { stage() >= Quest.UNLOCKED }
        }
        if (Quest.IRON_KEY in bot.bank) return withdraw(Quest.IRON_KEY, 1)
        if (!actions.has(Quest.GOLD_KEY)) {
            objective = "obtain a golden key from a Zamorakian monk"
            if (Quest.GOLD_KEY in bot.bank) return withdraw(Quest.GOLD_KEY, 1)
            if (!actions.walk(monk, 2)) return false
            return actions.loot(Quest.GOLD_KEY, monk) ||
                actions.fight(Quest.KEY_MONK, monk) { actions.has(Quest.GOLD_KEY) } &&
                actions.loot(Quest.GOLD_KEY, monk, wait = 8_000L)
        }

        objective = "find the key monument and swap the golden key"
        for ((id, tile) in SalveMonument.ids.zip(monuments)) {
            if (!actions.click(id, tile) || !actions.await {
                    bot.overlays.getOverlay(StandardInterface::class.java) is SalveMonument.MonumentInterface
                }) return false
            val monument = bot.overlays.getOverlay(StandardInterface::class.java) as? SalveMonument.MonumentInterface
                ?: return false
            if (!handler.widgets.clickCloseInterface()) return false
            if (monument.item == Quest.IRON_KEY || monument.item == Quest.GOLD_KEY) {
                return use(Quest.GOLD_KEY, id, tile) { actions.has(Quest.IRON_KEY) }
            }
        }
        return false
    }

    private suspend fun getBlessedWater(): Boolean {
        if (actions.has(Quest.BLESSED_WATER)) {
            objective = "pour the blessed water on the coffin"
            return use(Quest.BLESSED_WATER, Quest.COFFIN, coffin) { stage() >= Quest.COFFIN_SEALED }
        }
        if (Quest.BLESSED_WATER in bot.bank) return withdraw(Quest.BLESSED_WATER, 1)
        if (actions.has(Quest.MURKY_WATER)) {
            objective = "have Drezel bless the water"
            return offer(Quest.MURKY_WATER, Quest.TRAPPED_DREZEL, trapped) { actions.has(Quest.BLESSED_WATER) }
        }
        if (Quest.MURKY_WATER in bot.bank) return withdraw(Quest.MURKY_WATER, 1)
        objective = "fill a bucket from the Salve well"
        if (!actions.has(Quest.BUCKET) && !withdraw(Quest.BUCKET, 1)) return false
        val source = actions.objectAt(Quest.WELL, well) ?: return false
        if (bot.z > 0 && !actions.walk(monk, 2)) return false
        if (!handler.interactions.approach(source, canContinue = actions::live)) return false
        return BotNpcDialogues.respondToText(bot, Quest.CHOOSE_WATER, listOf(Quest.DRAW_MURKY), emptySet(),
            completed = { actions.has(Quest.MURKY_WATER) }, allowed = actions::live) {
            handler.inventory.useItem(Quest.BUCKET).onObject(source, actions::live)
        }
    }

    private suspend fun offer(item: Int, id: Int, at: Position, done: () -> Boolean): Boolean {
        val target = actions.npc(id, at) ?: return false
        return handler.interactions.approach(target, timeout = 300.seconds, allowOutOfView = true, canContinue = actions::live) &&
            handler.inventory.useItem(item).onNpc(target, actions::live) && actions.await(done = done)
    }

    private suspend fun use(item: Int, id: Int, at: Position, done: () -> Boolean): Boolean {
        val target = actions.objectAt(id, at) ?: return false
        return handler.inventory.useItem(item).onObject(target, actions::live) && actions.await(done = done)
    }

    private suspend fun bankEssence(needed: Int): Boolean {
        val amount = minOf(needed, bot.bank.computeAmountForId(Quest.ESSENCE), bot.inventory.computeRemainingSize())
        return amount > 0 && withdraw(Quest.ESSENCE, amount)
    }

    private suspend fun withdraw(id: Int, amount: Int): Boolean {
        if (bot.bank.computeAmountForId(id) < amount) return false
        return BankFetch.fetch(bot, allowed = actions::live) { more(id, amount) }.fetched
    }
}
