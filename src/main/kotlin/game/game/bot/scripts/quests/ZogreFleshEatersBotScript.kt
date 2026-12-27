package game.bot.scripts.quests

import api.attr.Attr
import game.content.zogreFleshEaters.Tomb
import api.attr.getValue
import api.attr.setValue
import api.bot.script.QuestBotScript
import game.content.zogreFleshEaters.ZogreFleshEaters as Quest
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.minutes

/**
 * Investigates Jiggig through the same clicks, combat and item uses as a player.
 * @author lare96
 */
class ZogreFleshEatersBotScript(bot: Bot, private val data: QuestAttemptData = QuestAttemptData()) :
    QuestBotScript(bot) {
    companion object {
        private var Bot.retryAt by Attr.long().persist("zogre_flesh_eaters_bot_retry_at")

        private val camp = Position(2443, 3051)
        private val guard = Position(2454, 3047)
        private val skeleton = Position(2442, 9459, 2)
        private val stand = Position(2483, 9445)
        private val bell = Position(2598, 3085)
        private val bed = Position(2591, 3103, 1)
        private val tea = Position(2593, 3103, 1)
        private val inn = Position(2556, 3078)

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE &&
                ActionSafety.NON_COMBAT.allows(bot) && !bot.overlays.hasWindow() && !bot.preferences.isSkiller &&
                bot.controllers.primary.javaClass == PlayerController::class.java &&
                System.currentTimeMillis() >= bot.retryAt &&
                (stage > 0 || (Quest.canStart(bot) && bot.position.computeLongestDistance(camp) < 100 &&
                    bot.combatLevel >= 80 && bot.equipment[Equipment.WEAPON] != null &&
                    bot.inventory.contains(970) && bot.inventory.contains(973) &&
                    bot.inventory.computeRemainingSize() >= 17))
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse: Boolean
        get() = false
    override val ignoredLoot = setOf(4810, 4818)
    override fun snapshot() = data
    private val actions = QuestBotActions(bot)
    override val questName = "Zogre Flesh Eaters"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 30.minutes
    override val startObjective = "proceed"

    override fun questStage() = Quest.stage(bot)

    override fun questComplete() = Quest.stage(bot) == Quest.COMPLETE

    override fun setRetryAt(timestamp: Long) {
        bot.retryAt = timestamp
    }

    override fun recordsFailure() = actions.live() && !questComplete()

    override suspend fun executeQuest(): Boolean {
        var failures = 0
        while (actions.live() && Quest.stage(bot) < Quest.COMPLETE) {
            val before = Quest.stage(bot)
            bot.log("Zogre Flesh Eaters: working on saved stage $before.")
            val progressed = try {
                step(before)
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancelled
                bot.log("Zogre Flesh Eaters: native action interrupted at stage $before; retrying.")
                false
            }
            failures = if (progressed || Quest.stage(bot) != before) 0 else failures + 1
            if (failures >= 3) break
            delay(if (progressed) 600 else 2_000)
        }
        return Quest.stage(bot) == Quest.COMPLETE
    }


    private fun has(id: Int) = actions.has(id)
    private fun inTomb() = bot.x in 2432..2495 && bot.y in 9408..9471

    private suspend fun step(stage: Int): Boolean {
        val needsTomb = when (stage) {
            2 -> !has(4811) || !has(4809) || !has(4808)
            4 -> !has(4811)
            8 -> true
            9 -> !has(4818)
            else -> false
        }
        if (needsTomb && !inTomb() && bot.x < 2456 && bot.y in 3020..3065) {
            return crossPassage(true)
        }
        val hostile = bot.actionHandler.combat.opponent() as? Npc
        if (hostile != null && hostile.isAlive && hostile.id in 2044..2060 && hostile !== Tomb.active(bot)) {
            return actions.fight(hostile) { !hostile.isAlive }
        }
        if (!inTomb() && bot.x in 2457..2494 && bot.y in 3026..3050 && !needsTomb) {
            return crossPassage(false)
        }
        val next = { Quest.stage(bot) != stage }
        if (inTomb() && bot.z == 2) {
            val outsideGates = bot.x >= 2447 || bot.y >= 9433
            val belowGates = bot.x < 2447 && bot.y < 9426
            if (stage in 8..9 && needsTomb && !belowGates) return stoneDoor(true)
            if ((stage !in 8..9 || !needsTomb) && !outsideGates) return stoneDoor(false)
        }
        if (inTomb() && !needsTomb) return leaveTomb()
        val needsRoom = when (stage) {
            3, 6 -> true
            4 -> !evidenceReady() && has(4811)
            5 -> has(4836)
            else -> false
        }
        if (bot.z == 1 && bot.x in 2586..2600 && bot.y in 3100..3110 && !needsRoom) return stairs(false)
        return when (stage) {
            0, 7 -> actions.talk(2038, camp, done = next)
            9 -> if (has(4818)) actions.talk(2038, camp, done = next) else recover(2060, 6897, stand, 4818)
            1 -> actions.talk(2042, guard, done = next)
            2 -> investigate()
            3, 6 -> upstairs() && examine(6887, bed, next)
            4 -> evidence()
            5 -> if (!has(4836)) ringBell { has(4836) } else medicate()
            8 -> recover(2060, 6897, stand, 4818)
            else -> false
        }
    }

    private suspend fun investigate(): Boolean {
        return when {
            has(4810) -> openPack()
            !has(4811) -> recover(2058, 6893, skeleton, 4810)
            !has(4809) -> enterTomb() && examine(6846, Position(2443, 9459, 2)) { has(4809) }
            !has(4808) -> {
                if (!enterTomb()) return false
                if (!inTomb()) return true
                val at = Position(2438, 9458, 2)
                val coffin = actions.objectAt(6843, at) ?: return false
                bot.actionHandler.inventory.useItem(946).onObject(coffin, actions::live) && actions.await { has(4808) }
            }
            inTomb() -> leaveTomb()
            else -> ringBell { Quest.stage(bot) == 3 }
        }
    }

    private suspend fun openPack(): Boolean {
        val slot = bot.inventory.indexOfFirst { it?.id == 4810 }
        if (slot < 0) return false
        val item = bot.inventory[slot] ?: return false
        return bot.output.sendInventoryItemClick(1, slot, item.id) && actions.await { has(4811) }
    }

    private suspend fun pickUp(id: Int, at: Position, timeout: Long = 0L): Boolean {
        fun drop() = bot.world.locator.findItems(at, 12) {
            it.id == id && it.position.z == bot.z && it.state == EntityState.ACTIVE && it.view.isViewableFor(bot)
        }.firstOrNull()
        if (timeout > 0 && !actions.await(timeout) { drop() != null || has(id) }) return false
        if (has(id)) return true
        val item = drop() ?: return false
        return bot.actionHandler.interactions.interact(1, item, actions::live) && actions.await { has(id) }
    }

    private suspend fun recover(id: Int, scenery: Int, at: Position, item: Int): Boolean {
        // A native death animation can outlast the bot's last attack. Wait for the private drop before searching again.
        if (inTomb() && pickUp(item, at, if (Tomb.waitingForDrop(bot)) 10_000 else 0)) return true
        if (!enterTomb()) return false
        if (!inTomb()) return true
        if (id == 2060 && bot.z == 2) {
            return actions.click(6841, Position(2443, 9417, 2)) && actions.await { bot.z == 0 }
        }
        if (Tomb.active(bot) == null && !examine(scenery, at) { Tomb.active(bot) != null }) return false
        val opponent = Tomb.active(bot) ?: return false
        return actions.fight(opponent) { !opponent.isAlive } && pickUp(item, at, 10_000)
    }

    private suspend fun crossPassage(east: Boolean): Boolean {
        val standAt = Position(if (east) 2455 else 2457, 3049)
        if (!bot.position.isWithinDistance(standAt, 1) && !actions.walk(standAt, 1)) return false
        val target = actions.objectAt(6879, Position(2456, 3049)) ?: return false
        return bot.actionHandler.interactions.interactLocally(1, target, allowed = actions::live) &&
            actions.await { if (east) bot.x > 2456 else bot.x < 2456 }
    }

    private suspend fun enterTomb(): Boolean {
        if (inTomb()) return true
        if (bot.z == 0 && bot.y < 9000 && (bot.x !in 2430..2495 || bot.y !in 3020..3065)) {
            return actions.walk(camp, 4)
        }
        if (bot.x < 2456 && bot.y in 3020..3065) {
            return crossPassage(true)
        }
        return actions.click(6841, Position(2485, 3042)) && actions.await { inTomb() }
    }

    private suspend fun stoneDoor(entering: Boolean): Boolean {
        val upper = if (entering) bot.x >= 2447 || bot.y >= 9433 else bot.y >= 9426
        if (entering && bot.x >= 2447 && !actions.walk(Position(2442, 9436, 2), 1)) return false
        val y = if (upper) 9433 else 9426
        val x = if (upper) 2441 else 2440
        val approach = Position(x, if (entering) y else y - 1, 2)
        if (bot.position != approach && !actions.walk(approach)) return false
        val door = actions.objectAt(6871, Position(x, y, 2)) ?: return false
        return bot.actionHandler.interactions.interactLocally(1, door, allowed = actions::live) &&
            actions.await { if (entering) bot.y < y else bot.y >= y }
    }

    private suspend fun leaveTomb(): Boolean = if (bot.z == 0) {
        actions.click(6842, Position(2443, 9417)) && actions.await { bot.z == 2 }
    } else {
        actions.click(6842, Position(2478, 9437, 2)) && actions.await { !inTomb() }
    }

    private suspend fun stairs(up: Boolean): Boolean {
        val at = Position(2597, 3107, bot.z)
        return actions.click(if (up) 1747 else 1746, at) && actions.await { bot.z == if (up) 1 else 0 }
    }

    private suspend fun ringBell(done: () -> Boolean): Boolean {
        if (!actions.click(6847, bell)) return false
        fun dialogue() = bot.overlays.getOverlay(DialogueInterface::class.java)
        repeat(6) {
            if (!actions.await { done() || dialogue() != null }) return false
            if (done()) return true
            val page = dialogue()
            if (!bot.output.sendContinueDialogue() || !actions.await { done() || dialogue() !== page }) return false
        }
        return done()
    }

    private suspend fun upstairs() = bot.z == 1 || stairs(true)

    private suspend fun examine(id: Int, at: Position, done: () -> Boolean): Boolean =
        actions.click(id, at) && actions.await(done = done)

    private fun evidenceReady() = has(4837) && has(4829) && (has(4814) || has(4816))

    private suspend fun evidence(): Boolean {
        if (!has(4811)) return if (has(4810)) openPack() else recover(2058, 6893, skeleton, 4810)
        if (!evidenceReady()) {
            if (!upstairs()) return false
            return when {
                !has(4837) -> examine(6876, Position(2593, 3104, 1)) { has(4837) }
                !has(4829) -> examine(6877, Position(2590, 3103, 1)) { has(4829) }
                !has(4817) -> examine(6875, Position(2593, 3103, 1)) { has(4817) }
                else -> {
                    val target = actions.objectAt(6887, bed) ?: return false
                    bot.actionHandler.inventory.useItem(970).onObject(target, actions::live) && actions.await { has(4814) }
                }
            }
        }
        if (has(4816)) return ringBell { Quest.stage(bot) == 5 }
        if (!bot.position.isWithinDistance(inn, 6) && !actions.walk(inn, 3)) return false
        val witness = actions.npc(739, inn) ?: return false
        val inventory = bot.actionHandler.inventory
        if (!inventory.useItem(4811).onNpc(witness, actions::live)) return false
        delay(1500)
        return inventory.useItem(4814).onNpc(witness, actions::live) && actions.await { has(4816) }
    }

    private suspend fun medicate(): Boolean {
        if (bot.z != 1) return stairs(true)
        val besideTea = Position(2592, 3104, 1)
        if (!bot.position.isWithinDistance(tea, 1) && !actions.walk(besideTea, 0)) return false
        val cup = bot.world.locator.findItems(tea, 0) { it.id == 4838 && it.position == tea && it.isGlobal }.firstOrNull() ?: return false
        return bot.actionHandler.inventory.useItem(4836).onGroundItem(cup, actions::live) &&
            actions.await { Quest.stage(bot) == 6 }
    }
}
