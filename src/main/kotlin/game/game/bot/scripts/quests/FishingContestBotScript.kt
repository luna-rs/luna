package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.predef.fishing
import com.google.gson.JsonObject
import game.content.fishingContest.FishingContest as Quest
import game.content.fishingContest.FishingContestDialogue as Dialogue
import game.content.fishingContest.HemensterContest as Contest
import game.content.vampireSlayer.VampireProps
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Enters the Hemenster contest and brings back the trophy using ordinary player interactions.
 *
 * @author lare96
 */
class FishingContestBotScript(bot: Bot) : BotScript(bot) {
    companion object {
        private val vine = Position(2631, 3498)
        private val pipe = Position(2637, 3446)
        private val coins = Currency.COINS.id
        private val startChoices = listOf(Dialogue.STAIRS, Dialogue.WHY, Dialogue.FRIEND,
            Dialogue.FRIENDS, Dialogue.TRUST, Dialogue.ACCEPT)
        private var Bot.fishingContestRetryAt by Attr.long().persist("fishing_contest_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                bot.controllers.primary.javaClass != PlayerController::class.java ||
                System.currentTimeMillis() < bot.fishingContestRetryAt) return false
            if (stage == Quest.WON || Contest.caughtCarp(bot)) return true
            return bot.fishing.staticLevel >= Quest.REQUIRED_FISHING && owned(bot, Contest.ROD) > 0 &&
                (owned(bot, Contest.WORM) > 0 || owned(bot, Contest.SPADE) > 0) &&
                (Contest.inRound(bot) || owned(bot, coins) >= Contest.FEE) &&
                (stage != Quest.NOT_STARTED || Quest.dwarves.values.any { bot.position.isWithinDistance(it, 48) })
        }

        private fun owned(bot: Bot, item: Int): Long =
            bot.inventory.computeAmountForId(item).toLong() + bot.bank.computeAmountForId(item)
    }

    /**
     * Restarts from the saved quest stage, current round, and ordinary item containers.
     *
     * @author lare96
     */
    class FishingContestData : BotScriptData() {
        override fun load(data: JsonObject) {}
        override fun save(data: JsonObject) {}
    }

    /**
     * The next native action selected from saved progress and current supplies.
     *
     * @author lare96
     */
    private enum class Step(val description: String) {
        START("accept the dwarves' request"),
        TROPHY("return the trophy"),
        SUBMIT("hand in the catch"),
        PASS("replace the fishing pass"),
        SUPPLIES("prepare supplies"),
        ROOM("make inventory space"),
        WORMS("dig for a red vine worm"),
        GARLIC("get garlic"),
        PAY("pay Bonzo"),
        PIPE("put garlic in the pipe"),
        FISH("catch a giant carp")
    }

    var failure: String? = null
        private set

    override fun snapshot(): FishingContestData = FishingContestData()

    override suspend fun run(): Boolean {
        var step = Step.START
        val completed = withTimeoutOrNull(16.minutes) {
            var failures = 0
            while (Quest.stage(bot) < Quest.COMPLETE && awaitActionSafety()) {
                val stage = Quest.stage(bot)
                step = nextStep(stage)
                val progress = when (step) {
                    Step.START -> talkDwarf(startChoices) { Quest.stage(bot) > stage && dialogueClosed() }
                    Step.TROPHY -> returnTrophy()
                    Step.SUBMIT -> talkBonzo(listOf(Contest.SUBMIT)) {
                        (Quest.stage(bot) == Quest.WON || !Contest.inRound(bot)) && dialogueClosed()
                    }
                    Step.PASS -> talkDwarf(listOf(Dialogue.REPLACE_PASS)) { has(Quest.PASS) && dialogueClosed() }
                    Step.SUPPLIES -> prepare(supplies())
                    Step.ROOM -> prepare(emptyMap())
                    Step.WORMS -> dig()
                    Step.GARLIC -> getGarlic()
                    Step.PAY -> talkBonzo(listOf(Contest.ENTER)) { Contest.inRound(bot) && dialogueClosed() }
                    Step.PIPE -> garlic()
                    Step.FISH -> fish()
                }
                if (!live()) continue
                failures = if (progress) 0 else failures + 1
                if (failures >= 3) break
                if (!progress) delay(600)
            }
            Quest.stage(bot) == Quest.COMPLETE
        } == true
        if (!completed) {
            failure = "Could not ${step.description} at ${bot.position}, quest stage ${Quest.stage(bot)}."
            bot.log("Fishing Contest: $failure")
            bot.fishingContestRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun nextStep(stage: Int): Step = when {
        stage == Quest.WON && (has(Quest.TROPHY) || !bot.inventory.isFull) -> Step.TROPHY
        stage == Quest.WON -> Step.ROOM
        stage == Quest.NOT_STARTED && bot.inventory.isFull -> Step.ROOM
        stage == Quest.NOT_STARTED -> Step.START
        Contest.caughtCarp(bot) || Contest.catches(bot) == 3 ||
            stage == Quest.WILLOW && Contest.catches(bot) > 0 -> Step.SUBMIT
        bot.inventory.isFull -> Step.ROOM
        !Contest.inRound(bot) && owned(bot, Quest.PASS) == 0L -> Step.PASS
        supplies().isNotEmpty() -> Step.SUPPLIES
        !has(Contest.WORM) -> Step.WORMS
        !Contest.garlicStashed(bot) && !has(Contest.GARLIC) -> Step.GARLIC
        !Contest.inRound(bot) -> Step.PAY
        stage == Quest.WILLOW -> Step.PIPE
        else -> Step.FISH
    }

    private fun supplies(): Map<Int, Int> = buildMap {
        fun require(id: Int, amount: Int = 1) {
            val missing = amount - count(id)
            if (missing > 0) put(id, missing)
        }
        require(Contest.ROD)
        if (!Contest.inRound(bot)) {
            require(coins, Contest.FEE)
            if (owned(bot, Quest.PASS) > 0) require(Quest.PASS)
        }
        if (!has(Contest.WORM)) {
            require(if (Contest.WORM in bot.bank) Contest.WORM else Contest.SPADE)
        }
        if (!Contest.garlicStashed(bot) && Contest.GARLIC in bot.bank) require(Contest.GARLIC)
    }

    private suspend fun prepare(missing: Map<Int, Int>): Boolean {
        if (missing.any { (id, amount) -> bot.bank.computeAmountForId(id) < amount }) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = ::live)) return false
        try {
            if (bot.inventory.computeRemainingSize() < maxOf(1, missing.size)) {
                handler.banking.depositInventory(except = setOf(Quest.PASS, Quest.TROPHY, Contest.ROD, Contest.SPADE,
                    Contest.WORM, Contest.GARLIC, coins))
            }
            if (missing.isEmpty()) return !bot.inventory.isFull
            return missing.all { (id, amount) -> handler.banking.withdrawUnnoted(Item(id, amount), ::live) }
        } finally {
            if (live()) handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun returnTrophy(): Boolean = when {
        has(Quest.TROPHY) -> talkDwarf(emptyList(), setOf("I have it right here!")) {
            Quest.stage(bot) == Quest.COMPLETE
        }
        Quest.TROPHY in bot.bank -> prepare(mapOf(Quest.TROPHY to 1))
        else -> talkBonzo(listOf(Contest.REPLACE)) { has(Quest.TROPHY) && dialogueClosed() }
    }

    private suspend fun talkDwarf(choices: List<String>, speech: Set<String> = emptySet(), done: () -> Boolean): Boolean {
        val dwarf = Quest.dwarves.entries.minByOrNull { it.value.computeLongestDistance(bot.position) } ?: return false
        return talk(dwarf.key, dwarf.value, choices, speech, done)
    }

    private suspend fun talkBonzo(choices: List<String>, done: () -> Boolean): Boolean =
        talk(Contest.BONZO, Contest.bonzo, choices, emptySet(), done)

    private suspend fun talk(id: Int, at: Position, choices: List<String>, speech: Set<String>,
                             done: () -> Boolean): Boolean {
        if (!waitFor(12.seconds) { dialogueClosed() || !live() } || !live()) return false
        val npc = bot.world.locator.findNpcs(at, 9) { it.id == id && it.isAlive }.firstOrNull() ?: return false
        if (!handler.interactions.approach(npc, timeout = 150.seconds, allowOutOfView = true, canContinue = ::live))
            return false
        return BotNpcDialogues.respond(bot, npc, choices, timeout = 55.seconds, allowed = ::live,
            completed = done, playerSpeech = speech, advanceSpeech = true) {
            handler.interactions.interactLocally(1, npc, allowed = ::live)
        }
    }

    private suspend fun dig(): Boolean {
        val objectVine = objectAt(vine, 58) ?: return false
        return handler.interactions.approach(objectVine, timeout = 150.seconds, canContinue = ::live) &&
            handler.interactions.interactLocally(1, objectVine, allowed = ::live) &&
            waitFor(8.seconds) { has(Contest.WORM) || !live() } && has(Contest.WORM)
    }

    private suspend fun getGarlic(): Boolean {
        val at = VampireProps.cupboardTile
        val closed = VampireProps.CUPBOARD
        val open = VampireProps.CUPBOARD_OPEN
        val cupboard = objectAt(at, closed) ?: objectAt(at, open) ?: return false
        if (!handler.interactions.approach(cupboard, timeout = 180.seconds, canContinue = ::live)) return false
        objectAt(at, closed)?.let {
            if (!handler.interactions.interactLocally(1, it, allowed = ::live)) return false
        }
        if (!waitFor(8.seconds) { objectAt(at, open) != null || !live() }) return false
        val opened = objectAt(at, open) ?: return false
        return handler.interactions.interactLocally(1, opened, allowed = ::live) &&
            waitFor(8.seconds) { has(Contest.GARLIC) || !live() } && has(Contest.GARLIC)
    }

    private suspend fun garlic(): Boolean {
        val wall = objectAt(pipe, Contest.PIPE) ?: return false
        return handler.inventory.useItem(Contest.GARLIC).onObject(wall, Contest.pipeReach, ::live) &&
            waitFor(8.seconds) { Quest.stage(bot) == Quest.PIPES || !live() } && Quest.stage(bot) == Quest.PIPES
    }

    private suspend fun fish(): Boolean {
        val npc = bot.world.locator.findNpcs(Contest.pipesSpot, 2) { it.id == Contest.PIPE_SPOT }.firstOrNull()
            ?: return false
        val before = Contest.catches(bot)
        return handler.interactions.approach(npc, timeout = 90.seconds, allowOutOfView = true, canContinue = ::live) &&
            handler.interactions.interactLocally(1, npc, allowed = ::live) &&
            waitFor(10.seconds) { Contest.catches(bot) > before || !live() } && Contest.catches(bot) > before
    }

    private fun count(id: Int): Int = bot.inventory.computeAmountForId(id)

    private fun has(id: Int): Boolean = id in bot.inventory

    private fun dialogueClosed(): Boolean = !bot.overlays.has(DialogueInterface::class.java)

    private fun live(): Boolean = bot.state == EntityState.ACTIVE && bot.isAlive && isActionSafe()

    private fun objectAt(at: Position, id: Int): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()
}