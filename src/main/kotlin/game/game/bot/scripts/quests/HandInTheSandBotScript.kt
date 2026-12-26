package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotCombatActionHandler
import api.bot.bank.BankFetch
import api.bot.script.QuestBotScript
import api.predef.*
import game.content.handInTheSand.HandInTheSand as Quest
import game.content.handInTheSand.SandDialogue
import game.content.sailing.Entrana
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.minutes

/**
 * Follows Bert's leads with normal dialogue, inventory and scenery packets. Each pass resumes from the saved evidence.
 *
 * @author lare96
 */
class HandInTheSandBotScript(bot: Bot, private val data: QuestAttemptData = QuestAttemptData(50.minutes.inWholeMilliseconds)) :
    QuestBotScript(bot) {
    companion object {
        private var Bot.sandRetryAt by Attr.long().persist("hand_in_the_sand_retry_at")
        private val bert = Position(2550, 3100)
        private val pub = Position(2551, 3078)
        private val bell = Position(2598, 3085)
        private val office = Position(2788, 3176)
        private val desk = Position(2788, 3174)
        private val coffee = Position(2789, 3176)
        private val shop = Position(3012, 3259)
        private val counter = Position(3013, 3258)
        private val pit = Position(2818, 3342)
        private val supplies = listOf(Item(1917), Item(229), Item(1951), Item(239), Item(4542),
            Item(557, 5), Item(1783), Item(995, 300))

        private fun rewardsAllowed(bot: Bot) =
            BotCombatActionHandler.limitExperience(bot, bot.thieving, 1000.0) == 1000.0 &&
                BotCombatActionHandler.limitExperience(bot, bot.crafting, 9000.0) == 9000.0

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || !Quest.qualified(bot) || !rewardsAllowed(bot) ||
                bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.controllers.primary.javaClass != PlayerController::class.java ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.sandRetryAt) return false
            return stage > Quest.START || bot.position.isWithinDistance(bert, 48) && supplies.all {
                bot.inventory.computeAmountForId(it.id).toLong() + bot.bank.computeAmountForId(it.id) >= it.amount
            }
        }
    }

    private val actions = QuestBotActions(bot)
    private var trick = 0
    override val questName = Quest.TITLE
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 20.minutes
    override fun snapshot() = data
    override fun questStage() = Quest.stage(bot)
    override fun questComplete() = questStage() == Quest.COMPLETE
    override fun setRetryAt(timestamp: Long) {
        bot.sandRetryAt = timestamp
    }

    override suspend fun executeQuest(): Boolean {
        var misses = 0
        while (actions.live() && !questComplete() && misses < 6) {
            if (!rewardsAllowed(bot) || !Quest.qualified(bot)) return false
            if (bot.overlays.has(DialogueInterface::class.java) || bot.overlays.hasWindow()) {
                if (!bot.output.sendCloseInterface() || !actions.await { !bot.overlays.hasWindow() &&
                        !bot.overlays.has(DialogueInterface::class.java) }) return false
            }
            objective = "prepare the investigation"
            if (!prepare()) return false
            val before = questStage()
            val success = step(before)
            misses = if (success || before != questStage()) 0 else misses + 1
            delay(650)
        }
        return questComplete()
    }

    private suspend fun prepare(): Boolean {
        val step = questStage()
        val needed = supplies.filter { item ->
            when (item.id) {
                1917 -> step <= Quest.REPORT
                229 -> step <= Quest.POTION
                1951 -> step <= Quest.MIX && (Quest.JUICE..Quest.LENS).none { it in bot.inventory || it in bot.bank }
                239 -> step <= Quest.MIX && (Quest.DYE..Quest.LENS).none { it in bot.inventory || it in bot.bank }
                4542 -> step <= Quest.MIX && Quest.LENS !in bot.inventory && Quest.LENS !in bot.bank
                995 -> step == Quest.START
                else -> step <= Quest.SUPPLIES
            }
        }
        val banked = (Quest.HAND..Quest.SAMPLE).filter { it in bot.bank && !actions.has(it) }
        if (banked.isEmpty() && needed.all { actions.has(it.id, it.amount) } &&
            bot.inventory.computeRemainingSize() >= 3) return true
        return BankFetch.fetch(bot) {
            keep(Quest.HAND..Quest.SAMPLE)
            keep(995)
            take(needed)
            for (id in banked) take(id)
            bankRest()
        }.fetched
    }

    private suspend fun talk(id: Int, at: Position, vararg choices: String, done: () -> Boolean): Boolean {
        if (actions.npc(id, at) == null && !actions.walk(at, 5)) return false
        return actions.talk(id, at, *choices, portrait = if (id == Quest.SANDY) 3112 else id, done = done)
    }

    private suspend fun step(stage: Int): Boolean {
        fun advanced() = questStage() > stage
        objective = "follow the lead at stage $stage"
        return when (stage) {
            Quest.START -> talk(Quest.BERT, bert, SandDialogue.ACCEPT, done = ::advanced)
            Quest.REPORT -> if (!actions.has(Quest.HAND)) talk(Quest.BERT, bert) { actions.has(Quest.HAND) }
                else talk(Quest.CAPTAIN, pub, done = ::advanced)
            Quest.IDENTIFY -> if (!actions.has(Quest.WET_HAND)) talk(Quest.CAPTAIN, pub) { actions.has(Quest.WET_HAND) }
                else wizard(::advanced)
            Quest.HOURS -> talk(Quest.BERT, bert, done = ::advanced)
            Quest.SEARCH, Quest.COMPARE -> when {
                !actions.has(Quest.BERT_ROTA) -> talk(Quest.BERT, bert) { actions.has(Quest.BERT_ROTA) }
                !actions.has(Quest.SANDY_ROTA) -> actions.click(Quest.DESK, desk) &&
                    actions.await { actions.has(Quest.SANDY_ROTA) }
                !actions.has(Quest.SAMPLE) -> sample()
                else -> talk(Quest.BERT, bert, done = ::advanced)
            }
            Quest.SPELL -> if (!actions.has(Quest.SCROLL)) talk(Quest.BERT, bert) { actions.has(Quest.SCROLL) }
                else wizard(::advanced)
            Quest.POTION -> talk(Quest.BETTY, shop, done = ::advanced)
            Quest.MIX -> lens()
            Quest.SAMPLE_NEEDED -> when {
                !actions.has(Quest.SAMPLE) -> sample()
                !actions.has(Quest.SERUM) -> talk(Quest.BETTY, shop) { actions.has(Quest.SERUM) }
                else -> talk(Quest.BETTY, shop, done = ::advanced)
            }
            Quest.DISTRACT -> if (!actions.has(Quest.SERUM)) talk(Quest.BETTY, shop) { actions.has(Quest.SERUM) }
                else coffee()
            Quest.QUESTION -> interview()
            Quest.RECORDING -> if (actions.has(Quest.ACTIVE_ORB)) wizard(::advanced)
                else wizard { actions.has(Quest.ACTIVE_ORB) }
            Quest.SUPPLIES, Quest.SANDPIT -> wizard(::advanced)
            Quest.ENTRANA -> {
                val forbidden = (bot.inventory.filterNotNull() + bot.equipment.filterNotNull()).filter(Entrana::isForbidden)
                if (forbidden.isNotEmpty() && !BankFetch.store(bot, forbidden.map { it.id }).fetched) return false
                talk(Quest.MAZION, pit, done = ::advanced)
            }
            Quest.RETURN -> if (!actions.has(Quest.HEAD)) talk(Quest.MAZION, pit) { actions.has(Quest.HEAD) }
                else wizard(::advanced)
            else -> false
        }
    }

    private suspend fun wizard(done: () -> Boolean): Boolean {
        objective = "ring the Wizards' Guild bell"
        return actions.click(Quest.BELL, bell) && actions.await(done = done)
    }

    private suspend fun sample(): Boolean {
        objective = "pickpocket a sand sample"
        if (!bot.position.isWithinDistance(office, 10) && !actions.walk(office, 4)) return false
        val sandy = actions.npc(Quest.SANDY, office) ?: return false
        return actions.clickNpc(sandy, 2, InteractionPolicy.STANDARD_SIZE) && actions.await(2500) { actions.has(Quest.SAMPLE) }
    }

    private suspend fun lens(): Boolean {
        objective = "prepare Betty's serum"
        val bag = bot.actionHandler.inventory
        return when {
            actions.has(Quest.LENS) -> {
                if (!actions.walk(Quest.doorway)) return false
                val target = actions.objectAt(Quest.COUNTER, counter) ?: return false
                bot.output.useItemOnObject(bot.inventory.computeIndexForId(Quest.LENS), Quest.LENS, target) &&
                    actions.await { actions.has(Quest.SERUM) }
            }
            actions.has(Quest.DYE) -> bag.useItem(Quest.DYE).onItem(4542) && actions.await { actions.has(Quest.LENS) }
            actions.has(Quest.JUICE) -> bag.useItem(239).onItem(Quest.JUICE) && actions.await { actions.has(Quest.DYE) }
            actions.has(Quest.WATER) -> bag.useItem(1951).onItem(Quest.WATER) && actions.await { actions.has(Quest.JUICE) }
            else -> talk(Quest.BETTY, shop) { actions.has(Quest.WATER) }
        }
    }

    private suspend fun coffee(): Boolean {
        objective = "draw Sandy away from his coffee"
        if (!Quest.distracted(bot)) {
            val choice = SandDialogue.tricks[trick]
            trick = (trick + 1) % SandDialogue.tricks.size
            // A rejected distraction dismisses the choices without changing the quest stage.
            var offered = false
            talk(Quest.SANDY, office, choice) {
                if (bot.overlays.has(OptionDialogue::class.java)) offered = true
                Quest.distracted(bot) || offered && !bot.overlays.has(DialogueInterface::class.java)
            }
            if (!Quest.distracted(bot)) return false
        }
        val mug = actions.objectAt(Quest.COFFEE, coffee) ?: return false
        return bot.actionHandler.inventory.useItem(Quest.SERUM).onObject(mug) &&
            actions.await { questStage() == Quest.QUESTION }
    }

    private suspend fun interview(): Boolean {
        objective = "record Sandy's confession"
        if (!actions.has(Quest.ACTIVE_ORB) && !actions.has(Quest.ORB)) {
            return wizard { actions.has(Quest.ORB) }
        }
        if (!Quest.recording(bot)) {
            if (!actions.walk(office, 4)) return false
            val slot = bot.inventory.computeIndexForId(Quest.ORB)
            return slot >= 0 && bot.output.sendInventoryItemClick(1, slot, Quest.ORB) && actions.await { Quest.recording(bot) }
        }
        val flags = Quest.answers(bot)
        val question = SandDialogue.questions.indices.first { flags and (1 shl it) == 0 }
        return talk(Quest.SANDY, office, SandDialogue.questions[question]) { Quest.answers(bot) != flags }
    }
}