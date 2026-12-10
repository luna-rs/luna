package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonObject
import game.content.gertrudesCat.GertrudeDialogue
import game.content.gertrudesCat.GertrudesCat as Quest
import game.skill.agility.LumberYardFence
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.overlay.StandardInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Completes Gertrude's Cat through normal dialogue, climbing, crate searches and item interactions.
 *
 * @author lare96
 */
class GertrudesCatBotScript(bot: Bot) : BotScript(bot) {
    companion object {
        private val leaves = Position(3154, 3400)
        private val ladderStand = Quest.ladder.translate(-1, 0)
        private const val UP_LADDER = 1747
        private const val DOWN_LADDER = 1746
        private var Bot.gertrudesCatRetryAt by Attr.long().persist("gertrudes_cat_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage == Quest.COMPLETE || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.controllers.primary.javaClass != PlayerController::class.java || bot.overlays.hasWindow() ||
                bot.overlays.has(DialogueInterface::class.java) || System.currentTimeMillis() < bot.gertrudesCatRetryAt) return false
            return stage != Quest.NOT_STARTED || bot.position.isWithinDistance(Quest.house, 32) &&
                owns(bot, Quest.COINS, Quest.PAYMENT) && owns(bot, Quest.MILK) &&
                (owns(bot, Quest.RAW_SARDINE) || owns(bot, Quest.SEASONED_SARDINE))
        }

        private fun owns(bot: Bot, id: Int, amount: Int = 1): Boolean =
            bot.inventory.computeAmountForId(id).toLong() + bot.bank.computeAmountForId(id) >= amount
    }

    /**
     * Native quest progress and inventory determine where a saved script resumes.
     *
     * @author lare96
     */
    class GertrudesCatData : BotScriptData() {
        override fun load(data: JsonObject) {}
        override fun save(data: JsonObject) {}
    }

    var failure: String? = null
        private set
    private var objective = "start the quest with Gertrude"

    override fun snapshot() = GertrudesCatData()

    override suspend fun run(): Boolean {
        val finished = withTimeoutOrNull(12.minutes) {
            var failures = 0
            while (stage() < Quest.COMPLETE && awaitActionSafety()) {
                if (step()) failures = 0 else if (++failures >= 3) break
                delay(600)
            }
            stage() == Quest.COMPLETE
        } == true
        if (finished) {
            if (bot.overlays.getOverlay(StandardInterface::class.java)?.id == Quest.REWARD_INTERFACE) {
                handler.widgets.clickCloseInterface()
            }
        } else {
            failure = "Could not $objective at ${bot.position}, quest stage ${stage()}."
            bot.log("Gertrude's Cat: $failure")
            bot.gertrudesCatRetryAt = System.currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
        return true
    }

    private fun stage() = Quest.stage(bot)
    private fun has(item: Int) = item in bot.inventory
    private fun live() = bot.state == EntityState.ACTIVE && isActionSafe(ActionSafety.NON_COMBAT)
    private fun inYard() = bot.x in 3294..3323 && bot.y in 3493..3524

    private suspend fun step(): Boolean = when (stage()) {
        Quest.NOT_STARTED -> {
            objective = "start the quest with Gertrude"
            leaveYard() && talk(Quest.house, setOf(Quest.GERTRUDE),
                listOf(GertrudeDialogue.ASK_ABOUT_FLUFFS, GertrudeDialogue.ACCEPT)) { stage() == Quest.STARTED }
        }
        Quest.STARTED -> {
            if (bot.position.isWithinDistance(leaves, 16) && has(Quest.RAW_SARDINE) &&
                !has(Quest.DOOGLE_LEAVES) && !has(Quest.SEASONED_SARDINE)) {
                collectLeaves()
            }
            objective = "pay Shilop or Wilough 100 coins"
            leaveYard() && ensure(Quest.COINS, Quest.PAYMENT) && talk(Quest.market, setOf(Quest.SHILOP),
                listOf(GertrudeDialogue.ASK_PRICE, GertrudeDialogue.PAY), setOf(Quest.SHILOP, Quest.WILOUGH)) {
                stage() == Quest.PAID
            }
        }
        Quest.PAID -> {
            objective = "bring Fluffs a bucket of milk"
            supply(Quest.MILK) && giveFluffs(Quest.MILK, Quest.FED_MILK)
        }
        Quest.FED_MILK -> {
            objective = "make a seasoned sardine for Fluffs"
            if (!prepareSardine()) false
            else {
                objective = "bring Fluffs the seasoned sardine"
                giveFluffs(Quest.SEASONED_SARDINE, Quest.FED_SARDINE)
            }
        }
        Quest.FED_SARDINE -> {
            if (!has(Quest.LOST_KITTEN)) {
                objective = "find Fluffs' kitten in the Lumber Yard crates"
                if (Quest.LOST_KITTEN in bot.bank) supply(Quest.LOST_KITTEN) else findKitten()
            } else {
                objective = "return the lost kitten to Fluffs"
                giveFluffs(Quest.LOST_KITTEN, Quest.RESCUED)
            }
        }
        Quest.RESCUED -> {
            objective = "return to Gertrude with room for the reward"
            leaveYard() && makeRoom(2) && talk(Quest.house, setOf(Quest.GERTRUDE),
                listOf(GertrudeDialogue.ASK_ABOUT_FLUFFS)) { stage() == Quest.COMPLETE }
        }
        else -> false
    }

    private suspend fun prepareSardine(): Boolean {
        if (has(Quest.SEASONED_SARDINE)) return true
        if (Quest.SEASONED_SARDINE in bot.bank) return supply(Quest.SEASONED_SARDINE)
        if (!supply(Quest.RAW_SARDINE)) return false
        if (!has(Quest.DOOGLE_LEAVES)) {
            if (!leaveYard()) return false
            if (Quest.DOOGLE_LEAVES in bot.bank) {
                if (!ensure(Quest.DOOGLE_LEAVES)) return false
            } else if (!makeRoom(1) || !collectLeaves()) return false
        }
        return handler.inventory.useItem(Quest.DOOGLE_LEAVES).onItem(Quest.RAW_SARDINE) &&
            waitFor(8.seconds) { has(Quest.SEASONED_SARDINE) }
    }

    private suspend fun collectLeaves(): Boolean {
        if (bot.inventory.isFull || !walk(leaves, 3)) return false
        val ground = bot.world.locator.findItems(leaves, 4, true) {
            it.id == Quest.DOOGLE_LEAVES && it.state == EntityState.ACTIVE && it.isVisibleTo(bot)
        }.firstOrNull() ?: return false
        return handler.loot.pickup(ground, ::live) && has(Quest.DOOGLE_LEAVES)
    }

    private suspend fun findKitten(): Boolean {
        if ((bot.inventory.isFull && (!leaveYard() || !makeRoom(1))) || !enterYard() || !changeFloor(false)) return false
        val crates = bot.world.locator.findNpcs(Quest.ladder, 18) {
            it.id == Quest.CRATE && it.basePosition in Quest.crates && it.state == EntityState.ACTIVE
        }.toMutableList()
        while (crates.isNotEmpty() && live()) {
            val crate = crates.minBy { it.position.computeLongestDistance(bot.position) }
            crates.remove(crate)
            if (!handler.interactions.interactLocally(1, crate, 10.seconds, allowed = ::live)) continue
            if (waitFor(2.seconds) { has(Quest.LOST_KITTEN) }) {
                val page = bot.overlays.getOverlay(DialogueInterface::class.java)
                if (page != null) {
                    bot.output.sendContinueDialogue()
                    waitFor(4.seconds) { bot.overlays.getOverlay(DialogueInterface::class.java) !== page }
                }
                return true
            }
        }
        return false
    }

    private suspend fun giveFluffs(item: Int, next: Int): Boolean {
        if (!enterYard() || !changeFloor(true)) return false
        val cat = findNpc(Quest.lumberyardCat, setOf(Quest.FLUFFS)) ?: return false
        if (!handler.inventory.useItem(item).onNpc(cat, ::live) || !waitFor(8.seconds) { stage() == next }) return false
        if (next == Quest.RESCUED) {
            val page = bot.overlays.getOverlay(DialogueInterface::class.java)
            if (page != null) {
                bot.output.sendContinueDialogue()
                waitFor(4.seconds) { bot.overlays.getOverlay(DialogueInterface::class.java) !== page }
            }
        }
        return true
    }

    private suspend fun enterYard(): Boolean = inYard() || crossFence(entering = true)

    private suspend fun leaveYard(): Boolean =
        !inYard() || changeFloor(false) && crossFence(entering = false)

    private suspend fun crossFence(entering: Boolean): Boolean {
        val start = if (entering) LumberYardFence.south else LumberYardFence.north
        val end = if (entering) LumberYardFence.north else LumberYardFence.south
        if (!walk(start, 0)) return false
        val fence = bot.world.locator.findNearestObject(LumberYardFence.tile, 0) { it.id == LumberYardFence.ID }
            ?: return false
        return handler.interactions.interactLocally(1, fence, allowed = ::live) &&
            waitFor(8.seconds) { bot.position == end && !bot.isLocked }
    }

    private suspend fun changeFloor(up: Boolean): Boolean {
        val to = if (up) 1 else 0
        if (bot.z == to) return true
        val tile = Quest.ladder.translate(0, 0, bot.z)
        if (!walk(ladderStand.translate(0, 0, bot.z), 0)) return false
        val ladder = bot.world.locator.findNearestObject(tile, 0) { it.id == if (up) UP_LADDER else DOWN_LADDER }
            ?: return false
        return handler.interactions.interactLocally(1, ladder, allowed = ::live) &&
            waitFor(8.seconds) { bot.z == to && !bot.isLocked }
    }

    private suspend fun walk(to: Position, radius: Int): Boolean =
        handler.webWalkTo(to, radius, attempts = 2, fallback = false)

    private fun findNpc(at: Position, ids: Set<Int>): Npc? =
        bot.world.locator.findNpcs(at, 10, true) {
            it.id in ids && it.position.z == at.z && it.state == EntityState.ACTIVE && it.isAlive
        }.firstOrNull()

    private suspend fun talk(at: Position, ids: Set<Int>, choices: List<String>, otherSpeakers: Set<Int> = emptySet(),
                             done: () -> Boolean): Boolean {
        val npc = findNpc(at, ids) ?: return false
        if (!handler.interactions.approach(npc, timeout = 2.minutes, allowOutOfView = true, canContinue = ::live)) return false
        return BotNpcDialogues.respond(bot, npc, choices, timeout = 30.seconds, allowed = ::live, completed = done,
            advanceSpeech = true, textPages = emptySet(), additionalSpeakers = otherSpeakers) {
            handler.interactions.interactLocally(1, npc, allowed = ::live)
        }
    }

    private suspend fun supply(item: Int): Boolean = has(item) || leaveYard() && ensure(item)

    private suspend fun ensure(item: Int, amount: Int = 1): Boolean {
        val missing = amount - bot.inventory.computeAmountForId(item)
        if (missing <= 0) return true
        if (!owns(bot, item, amount) || !openBank()) return false
        try {
            return handler.banking.withdraw(Item(item, missing)) &&
                waitFor(8.seconds) { bot.inventory.computeAmountForId(item) >= amount }
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun makeRoom(slots: Int): Boolean {
        if (bot.inventory.computeRemainingSize() >= slots) return true
        if (!openBank()) return false
        try {
            return handler.banking.depositInventory(setOf(Quest.COINS, Quest.MILK, Quest.RAW_SARDINE,
                Quest.SEASONED_SARDINE, Quest.DOOGLE_LEAVES, Quest.LOST_KITTEN)) &&
                bot.inventory.computeRemainingSize() >= slots
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private suspend fun openBank(): Boolean {
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        return handler.banking.open(bank, allowed = ::live)
    }
}
