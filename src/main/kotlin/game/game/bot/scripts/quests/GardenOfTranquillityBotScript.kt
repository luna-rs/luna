package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.bank.BankFetch
import api.bot.script.QuestBotScript
import api.predef.*
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import game.content.gardenOfTranquillity.*
import game.content.gardenOfTranquillity.Garden as Quest
import game.content.gardenOfTranquillity.GardenStory as Story
import game.content.gardenOfTranquillity.Gardening.Favour
import game.content.gardenOfTranquillity.Statues.cart
import game.skill.farming.Farming

/**
 * Resumable palace gardening using ordinary dialogue, banking, farming and world interactions.
 *
 * @author lare96
 */
class GardenOfTranquillityBotScript(bot: Bot, private val data: GardenOfTranquillityData = GardenOfTranquillityData()) : QuestBotScript(bot) {
    companion object {
        private val queen = Position(3228, 3477)
        private val wise = Position(3088, 3253)
        private val farms = mapOf(7847 to Position(3054, 3307), 8554 to Position(2666, 3379), 8556 to Position(3598, 3528))
        private val bushes = mapOf(6454 to (9260 to Position(3048, 3505)), 6455 to (9261 to Position(3051, 3506)),
            6453 to (9262 to Position(3055, 3505)))
        private val supplies = mapOf(5096 to 1, 5319 to 3, 5324 to 3, 5341 to 1, 5343 to 1, 952 to 1,
            5329 to 1, 5325 to 1, 5354 to 1, 6032 to 2, 6036 to 2, 1436 to 1, 2347 to 1, 233 to 1, 307 to 1)

        private var Bot.gardenOfTranquillityRetryAt by Attr.long().persist("garden_of_tranquillity_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || !Quest.canStart(bot) || bot.state != EntityState.ACTIVE ||
                !ActionSafety.NON_COMBAT.allows(bot) || bot.controllers.primary.javaClass != PlayerController::class.java ||
                bot.overlays.hasWindow() || bot.overlays.has(DialogueInterface::class.java) ||
                System.currentTimeMillis() < bot.gardenOfTranquillityRetryAt) return false

            if (stage > 0) return true
            if (!bot.position.isWithinDistance(queen, 30)) return false
            return supplies.all { (id, count) ->
                bot.inventory.computeAmountForId(id) + bot.bank.computeAmountForId(id) >= count
            } && Farming.WATERING_CANS.any { Quest.owns(bot, it) }
        }
    }

    /**
     * Preserves the attempt deadline across bot saves.
     *
     * @author lare96
     */
    class GardenOfTranquillityData : QuestAttemptData(2.hours.inWholeMilliseconds)

    private val actions = QuestBotActions(bot)
    override val questName = "Garden of Tranquillity"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 15.minutes
    override val startObjective = "speak to Ellamaria"
    override val keepsObjective = true

    /**
     * A pass started after the deadline still runs until it first waits.
     */
    override val minimumAttemptTime = 1.milliseconds

    override fun questStage() = stage()

    override fun questComplete() = stage() >= Quest.COMPLETE

    override fun setRetryAt(timestamp: Long) {
        bot.gardenOfTranquillityRetryAt = timestamp
    }

    override fun snapshot() = data

    override suspend fun executeQuest(): Boolean {
        val reflex = bot.reflex.isDisableCombatReflex
        bot.reflex.isDisableCombatReflex = true
        try {
            var misses = 0
            while (actions.live() && stage() < Quest.COMPLETE) {
                if (step()) misses = 0 else if (++misses >= 3) break
                delay(650)
            }
            return stage() >= Quest.COMPLETE
        } finally {
            bot.reflex.isDisableCombatReflex = reflex
        }
    }


    private fun stage() = Quest.stage(bot)
    private fun flag(id: Int) = Quest.value(bot, id)
    private fun need(item: Int) = Bed.entries.any { it.seed == item && it.state(bot) < 4 && !actions.has(item, it.amount) }

    private suspend fun carry(id: Int, count: Int = 1): Boolean {
        if (actions.has(id, count)) return true
        val slot = bot.equipment.computeIndexForId(id)
        if (slot >= 0) return handler.equipment.unequip(slot)
        val missing = count - bot.inventory.computeAmountForId(id)
        if (bot.bank.computeAmountForId(id) < missing) return false
        return BankFetch.fetch(bot, allowed = actions::live) { take(id, missing) }.fetched && actions.has(id, count)
    }

    private suspend fun wearRing(): Boolean =
        Quest.RING in bot.equipment || carry(Quest.RING) && handler.equipment.equip(Quest.RING)

    /**
     * The centre of a farming patch or statue can be blocked. Let Luna's route planner choose a
     * reachable approach tile. The interaction handler handles the last steps and line of sight.
     */
    private suspend fun approachArea(tile: Position): Boolean {
        if (bot.position.isWithinDistance(tile, 7)) return true
        val nearby = buildList {
            for (dx in -3..3) for (dy in -3..3) add(tile.translate(dx, dy))
        }
        return actions.live() && handler.webWalkToAny(nearby)
    }

    private suspend fun visit(id: Int, tile: Position, vararg choices: String, done: () -> Boolean): Boolean {
        if (done()) return true
        if (!approachArea(tile)) return false
        val speakers = if (id == 648) setOf(Quest.QUEEN) else emptySet()
        return actions.talk(id, tile, *choices, additionalSpeakers = speakers, done = done)
    }

    private suspend fun use(item: Int, id: Int, tile: Position, done: () -> Boolean): Boolean {
        if (done()) return true
        if (!carry(item)) return false
        if (!approachArea(tile)) return false
        val target = actions.objectAt(id, tile) ?: return false
        return handler.inventory.useItem(item).onObject(target, actions::live) && actions.await(done = done)
    }

    private suspend fun mix(first: Int, other: Int, result: Int): Boolean =
        carry(first) && carry(other) && handler.inventory.useItem(first).onItem(other) && actions.await { actions.has(result) }

    private suspend fun step(): Boolean {
        if (bot.overlays.has(DialogueInterface::class.java)) {
            return output.sendContinueDialogue() && actions.await(3500L) { !bot.overlays.has(DialogueInterface::class.java) }
        }
        val stage = stage()
        objective = when (stage) {
            0 -> "accept the Queen's commission"
            10 -> "awaken the ring of charos"
            Quest.INVITE -> "bring King Roald to the garden"
            Quest.RETURN -> "collect the Queen's reward"
            else -> "finish the palace garden"
        }
        return when (stage) {
            0 -> visit(Quest.QUEEN, queen, Story.ACCEPT) { stage() > 0 }
            10 -> {
                if (!actions.has(Quest.LIST)) return supplies(Quest.LIST)
                if (Quest.owns(bot, 4202)) {
                    if (!carry(4202)) return false
                    val answers = Story.questions.map { it.choices[it.answer] }
                    visit(Quest.WISE, wise, *answers.toTypedArray()) { stage() >= 40 }
                } else visit(Quest.WISE, wise) { actions.has(4202) }
            }
            40 -> garden()
            Quest.INVITE -> visit(648, Position(3222, 3476), Story.INVITATION) { stage() == Quest.RETURN }
            Quest.RETURN -> {
                if (bot.inventory.computeRemainingSize() < 4 && !BankFetch.fetch(bot, allowed = actions::live) {
                        putAway(Quest.LIST, Quest.TROLLEY, 1925, 229, 6036, 5341, 5343, 952, 5325)
                    }.fetched) return false
                visit(Quest.QUEEN, queen) { questComplete() }
            }
            else -> questComplete()
        }
    }

    private suspend fun supplies(item: Int): Boolean =
        if (Quest.owns(bot, item)) carry(item) else visit(Quest.QUEEN, queen, Story.SUPPLIES) { actions.has(item) }

    private suspend fun garden(): Boolean {
        if (bot.cart != null) return moveStatue()
        // Raking three sites can fill the pack before the gardeners hand over their seeds.
        if (actions.has(Farming.WEEDS)) return handler.inventory.dropAll(Farming.WEEDS)
        if (Quest.ready(bot)) return visit(Quest.QUEEN, queen) { stage() == Quest.INVITE }
        if (!actions.has(Quest.TROLLEY)) return supplies(Quest.TROLLEY)
        // Resume with banked quest seeds before asking a gardener for replacements.
        val stored = Bed.entries.firstOrNull { it.state(bot) < 4 && it.seed in bot.bank && !actions.has(it.seed, it.amount) }
        if (stored != null) return carry(stored.seed, stored.amount)
        if (flag(966) == 1) return roses()
        if (!Quest.owns(bot, Quest.RING)) return visit(Quest.WISE, wise) { actions.has(Quest.RING) }
        if (flag(977) == 1) return roses()
        if (!wearRing()) return false
        for (job in Favour.entries) {
            if (!job.beds.any { need(it.seed) }) continue
            val state = job.state(bot)
            if (state == 0 || state >= 3 || job.grown(bot) && job.npc != 2323) {
                val at = farms.getValue(job.patches.first)
                if (state == 3 && job.npc == 2323 && !carry(6010)) return false
                return visit(job.npc, at, Gardening.CHARM) {
                    job.state(bot) != state || job.beds.none { need(it.seed) }
                }
            }
            if (state != 2 || job.grown(bot)) return farm(job)
            val patch = Farming.findPatch(job.patches.first, bot) ?: return false
            if (patch.crop == null || patch.diseased || patch.dead) return farm(job)
        }
        if (need(6464) && !Quest.owns(bot, 6463)) return tree()
        if (need(6456)) return vine()
        if ((6453..6455).any(::need)) return roses()
        for (bed in Bed.entries) {
            if (bed.state(bot) < 4 && Quest.owns(bot, bed.seed)) return plant(bed)
        }
        val route = Statues.Route.entries.firstOrNull { it.state(bot) != 2 }
        if (route != null) {
            objective = "load the statue at " + route.origin
            return use(Quest.TROLLEY, route.source, route.origin) { route.state(bot) == 1 }
        }
        if (need(6464)) return tree()
        objective = "wait for the planted crops to grow"
        delay(15_000)
        return true
    }

    private suspend fun farm(job: Favour): Boolean {
        val id = job.patches.first
        val tile = farms.getValue(id)
        val patch = Farming.findPatch(id, bot) ?: return false
        objective = job.request
        if (patch.crop != null && patch.crop?.seedId != job.cropId) return false
        if (patch.dead) return use(952, id, tile) { !patch.dead }
        if (patch.diseased) return use(Farming.PLANT_CURE, id, tile) { !patch.diseased }
        if (patch.weeds > 0) {
            val before = patch.weeds
            return use(5341, id, tile) { patch.weeds < before }
        }
        if (patch.crop == null) {
            return carry(5343) && carry(job.cropId, if (id == 7847) 1 else 3) &&
                use(job.cropId, id, tile) { patch.crop?.seedId == job.cropId }
        }
        if (!job.grown(bot)) {
            delay(15_000)
            return true
        }
        return carry(952) && approachArea(tile) && actions.click(id, tile) && actions.await { job.state(bot) == 3 }
    }

    private suspend fun tree(): Boolean {
        objective = "grow the White Tree sapling"
        return when {
            Quest.owns(bot, 6463) -> carry(6463) && actions.await(320_000) { actions.has(6464) }
            Quest.owns(bot, 6462) -> {
                val can = Farming.WATERING_CANS.firstOrNull { Quest.owns(bot, it) } ?: return false
                mix(can, 6462, 6463)
            }
            Quest.owns(bot, 6461) -> carry(5325) && mix(6461, 5354, 6462)
            flag(976) == 0 -> visit(2324, Position(2808, 3464), Gardening.CHARM) { flag(976) > 0 }
            else -> use(5329, 9263, Position(3007, 3497)) { actions.has(6461) }
        }
    }

    private suspend fun vine(): Boolean {
        objective = "cure Bernald's vines"
        val vines = Position(2914, 3534)
        return when (val state = flag(988)) {
            0, 2, 4 -> visit(2580, Position(2918, 3534)) { flag(988) != state || actions.has(6456) }
            1 -> use(6036, 9254, vines) { flag(988) == 2 }
            else -> when {
                flag(978) == 0 -> visit(2339, Position(2933, 3438), Gardening.CHARM) { flag(978) == 1 }
                actions.has(6468) -> use(6468, 9254, vines) { flag(988) == 4 }
                actions.has(6467) -> mix(6467, 6036, 6468)
                actions.has(6466) -> mix(233, 6466, 6467)
                else -> mix(2347, 1436, 6466)
            }
        }
    }

    private suspend fun roses(): Boolean {
        objective = "win Brother Althric's trust"
        val monk = Position(3049, 3507)
        val well = Position(3084, 3502)
        return when {
            flag(977) == 0 -> visit(2588, monk, Story.CHARM) { flag(977) == 1 }
            flag(966) == 0 && flag(977) == 1 -> use(Quest.RING, 884, well) { flag(966) == 1 }
            flag(977) == 1 -> visit(2588, monk, Story.WELL) { flag(977) == 2 }
            flag(966) == 1 -> use(307, 884, well) { flag(966) == 0 }
            else -> {
                val seed = (6453..6455).first(::need)
                val (id, tile) = bushes.getValue(seed)
                approachArea(tile) && actions.click(id, tile) && actions.await { actions.has(seed) }
            }
        }
    }

    private suspend fun plant(bed: Bed): Boolean {
        objective = "prepare and plant the " + bed.label
        val state = bed.state(bot)
        val item = when {
            state < bed.prepared -> if (bed.pot) 6032 else 5341
            else -> {
                if (!carry(if (bed.seed == 6464) 5325 else 5343) || !carry(bed.seed, bed.amount)) return false
                bed.seed
            }
        }
        return use(item, bed.obj, bed.tile) { bed.state(bot) != state }
    }

    private suspend fun moveStatue(): Boolean {
        val cart = bot.cart ?: return false
        val tile = cart.position
        objective = "push the trolley to the palace plinth"
        val option = if (tile == cart.route.destination) 4 else 3
        delay(1250)
        return actions.clickNpc(cart, option, InteractionPolicy.STANDARD_SIZE) &&
            actions.await { bot.cart == null || cart.position != tile }
    }
}
