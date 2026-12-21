package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.bank.BankFetch
import api.bot.script.QuestBotScript
import game.bot.scripts.quests.QuestAttemptData
import game.content.plagueCity.PlagueCity as Quest
import game.content.plagueCity.PlagueCity.cellUnlocked
import game.content.plagueCity.PlagueCity.questPipeUsed
import game.content.plagueCity.PlagueCity.warrantShown
import game.content.plagueCity.PlagueCityDialogue as Dialogue
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Carries out the rescue using saved progress and ordinary player interactions.
 *
 * @author lare96
 */
class PlagueCityBotScript(bot: Bot, private val data: PlagueCityData = PlagueCityData()) : QuestBotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 20 * 60_000L
        private val sink = Position(2573, 3334)
        private val berryWood = Position(2646, 3483)
        private val jethick = Position(2540, 3305)
        private var Bot.retryAt by Attr.long().persist("plague_city_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return (stage < Quest.COMPLETE || Quest.shouldReadScroll(bot)) &&
                bot.state == EntityState.ACTIVE && ActionSafety.NON_COMBAT.allows(bot) &&
                !bot.overlays.hasWindow() && bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.retryAt &&
                (stage > 0 || bot.position.computeLongestDistance(Quest.garden) < 65)
        }
    }

    /**
     * Keeps the attempt deadline across a logout.
     *
     * @author lare96
     */
    class PlagueCityData : QuestAttemptData(ATTEMPT_MS)

    override val actionSafety = ActionSafety.NON_COMBAT
    override val ignoredLoot = setOf(Quest.PICTURE, Quest.BOOK, Quest.WARRANT, Quest.KEY, Quest.CURE, Quest.NOTE,
        Quest.SCROLL, Quest.MASK)
    override val questName = "Plague City"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 30.minutes
    override val startObjective = "proceed"

    /**
     * Whether a pass of this attempt has started work. A restored attempt whose deadline had already passed never does.
     */
    private var started = false

    override fun questStage() = Quest.stage(bot)

    /**
     * With quest gates on, a complete quest still has Edmond's scroll to read.
     */
    override fun questComplete() = Quest.stage(bot) >= Quest.COMPLETE && !Quest.shouldReadScroll(bot)

    override fun setRetryAt(timestamp: Long) {
        bot.retryAt = timestamp
    }

    /**
     * Records an unfinished pass only while the bot is live and work is left. Once the quest itself is complete, an
     * attempt that never started records nothing, so the unread scroll waits for a fresh attempt instead of a cooldown.
     */
    override fun recordsFailure() = live() && !questComplete() && (started || Quest.stage(bot) < Quest.COMPLETE)

    override fun snapshot() = data

    override suspend fun executeQuest(): Boolean {
        started = true
        while (live() && (Quest.stage(bot) < Quest.COMPLETE || Quest.shouldReadScroll(bot))) {
            val stage = Quest.stage(bot)
            bot.log("Plague City: working on saved stage $stage.")
            if (!step(stage)) {
                delay(1200)
                // The scroll is retried only while it is still due.
                if (!live() || (Quest.stage(bot) == stage && !questComplete() && !step(stage) &&
                        Quest.stage(bot) == stage)) return false
            }
        }
        return Quest.stage(bot) >= Quest.COMPLETE && !Quest.shouldReadScroll(bot)
    }

    private suspend fun step(stage: Int): Boolean = when (stage) {
        0 -> edmond(listOf(Dialogue.ASK_ELENA, Dialogue.ACCEPT)) { advanced(stage) }
        Quest.STARTED -> supply(Quest.BERRIES) && talk(Quest.ALRENA, Quest.cupboard, done = { advanced(stage) })
        Quest.MASK_MADE -> edmond { advanced(stage) }
        in Quest.SOFTENING until Quest.SOFTENED -> soften(stage)
        Quest.SOFTENED -> supply(Quest.SPADE) && picture() &&
            use(Quest.SPADE, Quest.PATCH, Quest.patch) { advanced(stage) }
        Quest.DUG -> tieRope()
        Quest.TIED -> sewer() && edmond(sewer = true) { advanced(stage) }
        Quest.PIPE_OPEN -> investigate()
        Quest.PICTURE_SHOWN -> returnBook()
        Quest.BOOK_RETURNED -> talk(Quest.TED, Quest.rehnisonDoor.translate(0, 3), done = { advanced(stage) })
        Quest.FAMILY_TOLD -> talk(Quest.MILLI, Quest.rehnisonStairs.setZ(1), done = { advanced(stage) })
        Quest.MILLI_TOLD -> leaveRehnisons() && talk(Quest.MOURNER, Quest.plagueDoor, listOf(Dialogue.ASK_MOURNER),
            done = { advanced(stage) })
        Quest.MOURNER_TOLD -> talk(Quest.CLERK, Position(2528, 3317), listOf(Dialogue.ASK_CLERK, Dialogue.URGENT),
            done = { advanced(stage) })
        Quest.CLERK_TOLD -> talk(Quest.BRAVEK, Position(2536, 3314), listOf(Dialogue.INSIST, Dialogue.ASK_RECIPE),
            done = { advanced(stage) })
        Quest.RECIPE_GIVEN -> makeCure() &&
            talk(Quest.BRAVEK, Position(2536, 3314), playerSpeech = setOf("Try this hangover cure."),
                item = Quest.CURE, done = { advanced(stage) })
        Quest.BRAVEK_CURED -> rescue()
        Quest.RESCUED -> surface() && edmond { advanced(stage) }
        Quest.COMPLETE -> studyScroll()
        else -> false
    }

    private suspend fun soften(stage: Int): Boolean {
        if (!has(Quest.WATER) && (!supply(Quest.BUCKET) ||
                !use(Quest.BUCKET, 874, sink) { has(Quest.WATER) })) return false
        return use(Quest.WATER, Quest.PATCH, Quest.patch) { advanced(stage) }
    }

    private suspend fun tieRope(): Boolean {
        if (!has(Quest.ROPE) && (!surface() || !supply(Quest.ROPE))) return false
        return sewer() && use(Quest.ROPE, Quest.GRILL, Quest.grill) { advanced(Quest.DUG) }
    }

    private suspend fun investigate(): Boolean {
        if (!bot.questPipeUsed) {
            if (!wearMask() || !sewer() || !click(Quest.PIPE, Quest.pipe) { bot.questPipeUsed }) return false
        }
        if (!picture()) return false
        return talk(Quest.JETHICK, jethick, listOf(Dialogue.ASK_JETHICK), done = { advanced(Quest.PIPE_OPEN) })
    }

    private suspend fun picture(): Boolean =
        has(Quest.PICTURE) || withdraw(Quest.PICTURE) || collect(Quest.PICTURE, Quest.picture, 0)

    private suspend fun studyScroll(): Boolean {
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        if (!has(Quest.SCROLL) && !withdraw(Quest.SCROLL) &&
            !edmond(listOf(Dialogue.REPLACE_SCROLL)) { has(Quest.SCROLL) }) return false
        return handler.inventory.clickItem(1, Quest.SCROLL) && await { advanced(Quest.COMPLETE) }
    }

    private suspend fun wearMask(): Boolean {
        if (bot.equipment[Equipment.HEAD]?.id == Quest.MASK) return true
        if (!has(Quest.MASK) && !withdraw(Quest.MASK)) {
            if (!surface()) return false
            if (objectAt(Quest.CUPBOARD_OPEN, Quest.cupboard) == null &&
                !click(Quest.CUPBOARD, Quest.cupboard) { objectAt(Quest.CUPBOARD_OPEN, Quest.cupboard) != null }) return false
            if (!click(Quest.CUPBOARD_OPEN, Quest.cupboard) { has(Quest.MASK) }) return false
        }
        return handler.equipment.equip(Quest.MASK)
    }

    private suspend fun returnBook(): Boolean {
        if (!has(Quest.BOOK) && !withdraw(Quest.BOOK) &&
            !talk(Quest.JETHICK, jethick, listOf(Dialogue.ASK_JETHICK), done = { has(Quest.BOOK) })) return false
        return click(Quest.REHNISON_DOOR, Quest.rehnisonDoor) { advanced(Quest.PICTURE_SHOWN) }
    }

    private suspend fun makeCure(): Boolean {
        if (has(Quest.CURE) || withdraw(Quest.CURE)) return true
        if (!has(Quest.CHOCOLATE_MILK)) {
            if (!supply(Quest.MILK)) return false
            if (!supply(Quest.CHOCOLATE_DUST) &&
                (!supply(233) || !supply(1973) || !mix(233, 1973, Quest.CHOCOLATE_DUST))) return false
            if (!mix(Quest.CHOCOLATE_DUST, Quest.MILK, Quest.CHOCOLATE_MILK)) return false
        }
        return supply(Quest.SNAPE_GRASS) && mix(Quest.SNAPE_GRASS, Quest.CHOCOLATE_MILK, Quest.CURE)
    }

    private suspend fun rescue(): Boolean {
        if (!bot.warrantShown) {
            if (!has(Quest.WARRANT) && !withdraw(Quest.WARRANT) &&
                !talk(Quest.BRAVEK, Position(2536, 3314), listOf(Dialogue.ASK_WARRANT), done = { has(Quest.WARRANT) })) {
                return false
            }
            if (!use(Quest.WARRANT, 2535, Quest.plagueDoor) { bot.warrantShown }) return false
        }
        if (!bot.cellUnlocked) {
            if (!has(Quest.KEY) && !withdraw(Quest.KEY) &&
                !click(Quest.BARREL, Quest.barrel) { has(Quest.KEY) }) return false
            if (!inCellar() && !click(2522, Quest.plagueStairs, done = ::inCellar)) return false
            if (!use(Quest.KEY, Quest.CELL_DOOR, Quest.cellDoor) { bot.cellUnlocked }) return false
        }
        return talk(Quest.ELENA_CELL, Quest.cellDoor, speaker = Quest.ELENA_CELL_PORTRAIT,
            playerSpeech = setOf("You're free to go. Use the manhole to get out of the city."),
            done = { advanced(Quest.BRAVEK_CURED) })
    }

    private suspend fun sewer(): Boolean =
        inSewer() || click(Quest.HOLE, Position(2566, 3332), done = ::inSewer)

    private suspend fun leaveRehnisons(): Boolean {
        if (bot.z == 1 && bot.position.isWithinDistance(Quest.rehnisonStairs.setZ(1), 8) &&
            !click(2540, Quest.rehnisonStairs.setZ(1)) { bot.z == 0 }) return false
        if (bot.z != 0 || bot.x !in 2527..2532 || bot.y !in 3329..3334) return true
        return click(Quest.REHNISON_DOOR, Quest.rehnisonDoor) { bot.y <= Quest.rehnisonDoor.y }
    }

    private suspend fun surface(): Boolean = when {
        inSewer() -> click(Quest.MUD_PILE, Quest.mudPile) { !inSewer() }
        inCellar() -> click(2523, Quest.cellStairs) { !inCellar() }
        else -> true
    }

    private suspend fun edmond(options: List<String> = emptyList(), sewer: Boolean = false, done: () -> Boolean) =
        talk(if (sewer) Quest.EDMOND_SEWER else Quest.EDMOND_GARDEN,
            if (sewer) Quest.mudPile else Quest.garden, options, speaker = Quest.EDMOND,
            text = setOf("You both pull. The grill comes away with a clunk."), done = done)

    private suspend fun talk(id: Int, at: Position, options: List<String> = emptyList(), speaker: Int = id,
                             text: Set<String> = emptySet(), playerSpeech: Set<String> = emptySet(), item: Int? = null,
                             done: () -> Boolean): Boolean {
        if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
        val npc = bot.world.locator.findNpcs(at, 12) { it.id == id && it.state == EntityState.ACTIVE }
            .minByOrNull { it.position.computeLongestDistance(at) } ?: return false
        if (!handler.interactions.approach(npc, timeout = 125.seconds, allowOutOfView = true, canContinue = ::live)) {
            return false
        }
        val responded = BotNpcDialogues.respond(bot, npc, options, allowed = ::live, completed = done,
            playerSpeech = playerSpeech, advanceSpeech = options.isNotEmpty(), speakerId = speaker, textPages = text) {
            if (item == null) handler.interactions.interactLocally(1, npc, allowed = ::live)
            else handler.inventory.useItem(item).onNpc(npc, ::live)
        }
        return responded || await(5_000, done)
    }

    private suspend fun supply(id: Int): Boolean {
        if (has(id) || withdraw(id)) return true
        if (id == Quest.BERRIES && collect(id, berryWood, 25)) return true
        if (id == Quest.BUCKET && collect(id, Position(2564, 3332), 0)) return true
        if (id == Quest.SPADE && collect(id, Position(2566, 3330), 0)) return true
        return handler.shop.obtainWantedItem(id)
    }

    private suspend fun withdraw(id: Int): Boolean {
        if (!bot.bank.contains(id)) return false
        return BankFetch.fetch(bot, allowed = ::live) { more(id) }.fetched
    }

    private suspend fun collect(id: Int, at: Position, radius: Int): Boolean {
        val items = bot.world.locator.findItems(at, radius) {
            it.id == id && it.state == EntityState.ACTIVE && (it.isGlobal || it.view.isViewableFor(bot))
        }
        for (item in items.sortedBy { it.position.computeLongestDistance(bot.position) }) {
            if (handler.interactions.interact(1, item, ::live) && await { has(id) }) return true
        }
        return false
    }

    private suspend fun click(id: Int, at: Position, done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        return handler.interactions.interact(1, obj, ::live) && await { done() && !bot.isLocked }
    }

    private suspend fun use(item: Int, id: Int, at: Position, done: () -> Boolean): Boolean {
        val obj = objectAt(id, at) ?: return false
        return handler.inventory.useItem(item).onObject(obj, ::live) && await(done = done)
    }

    private suspend fun mix(used: Int, target: Int, output: Int) =
        handler.inventory.useItem(used).onItem(target) && await { has(output) }

    private fun objectAt(id: Int, at: Position): GameObject? =
        bot.world.locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private suspend fun await(timeout: Long = 12_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !done()) delay(120)
        live() && done()
    } == true

    private fun advanced(stage: Int) = Quest.stage(bot) > stage
    private fun has(id: Int) = bot.inventory.contains(id)
    private fun live() = bot.state == EntityState.ACTIVE && bot.isAlive
    private fun inSewer() = bot.x in 2506..2525 && bot.y in 9735..9766
    private fun inCellar() = bot.x in 2532..2544 && bot.y in 9668..9675
}
